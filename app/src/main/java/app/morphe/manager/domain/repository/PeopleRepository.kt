/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.repository

import android.util.Log
import app.morphe.manager.data.platform.Filesystem
import app.morphe.manager.util.GITHUB_HOST
import app.morphe.manager.util.LOG_TAG
import app.morphe.manager.util.MORPHE_GITHUB_ORG
import app.morphe.manager.util.PEOPLE_SUMMARIES_URL
import app.morphe.manager.util.PEOPLE_URL
import app.morphe.manager.util.TRADITIONAL_CHINESE_REGIONS
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.nullable
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import java.io.File
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeParseException
import java.util.Locale

/**
 * The people behind Morphe: who committed to it and who backs it, both put
 * together by the Morphe API. The last answer is kept on disk, so the lists show at once, are
 * fetched again only once it has aged, and still show while the network has none. The summaries
 * of what the contributors did are in English, and are swapped for the ones of the app language
 * where the API serves a translation, kept on disk the same way.
 */
class PeopleRepository(
    private val http: HttpClient,
    private val fs: Filesystem,
    private val json: Json
) {
    private val _people = MutableStateFlow<People?>(null)

    // The lists as the API gives them, before the summaries are translated
    private var fetched: People? = null

    // Translated summaries for the language last asked for, null until read or fetched
    private var summaries: Summaries? = null

    /** Null until the cache or the network has answered. */
    val people: StateFlow<People?> = _people.asStateFlow()

    // Both lists open off the same answer, so two dialogs opened in a row share one request
    private val refreshMutex = Mutex()

    /**
     * Brings [people] up to date, showing the cached lists first where nothing is loaded yet.
     *
     * @param locale Language of the app, which the summaries are shown in where translated.
     * @return Whether there is anything to show, fresh or cached.
     */
    suspend fun refresh(locale: Locale): Boolean = refreshMutex.withLock {
        withContext(Dispatchers.IO) {
            val summaryLocale = summaryLocale(locale)
            if (fetched == null) fetched = readCache()
            // The language may have changed since, which the cache of the other one is no use for
            if (summaries?.locale != summaryLocale) summaries = readSummariesCache(summaryLocale)
            publish()
            // Aged by the cache file, so restarting the app does not fetch a fresh answer again
            val aged = System.currentTimeMillis() - fs.peopleCacheFile.lastModified() >= FETCH_INTERVAL_MILLIS
            // Fetched with the lists, so the two stay in step, or on their own for a new language
            if ((aged && fetch()) || summaries == null) fetchSummaries(summaryLocale)
            publish()
            _people.value != null
        }
    }

    private fun publish() {
        _people.value = fetched?.withSummaries(summaries?.lines.orEmpty())
    }

    /** @return Whether fresh lists came in. */
    private suspend fun fetch(): Boolean {
        val body = fetchText(PEOPLE_URL, "people") ?: return false
        fetched = decode(body) ?: return false
        writeCache(fs.peopleCacheFile, body, "people")
        return true
    }

    /**
     * Fetches the summaries in the language of [locale], a name from [summaryLocale]. Nothing is
     * fetched for English, the language they are written in.
     */
    private suspend fun fetchSummaries(locale: String?) {
        if (locale == null) {
            summaries = Summaries(null, emptyMap())
            return
        }
        val body = fetchText("$PEOPLE_SUMMARIES_URL/$locale.json", "summaries") ?: return
        val lines = try {
            json.decodeFromString<Map<String, Map<String, List<String>>>>(body)
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Failed to decode summaries for $locale", e)
            return
        }
        val fresh = Summaries(locale, lines)
        summaries = fresh
        writeCache(fs.peopleSummariesCacheFile, json.encodeToString(fresh), "summaries")
    }

    /** @param what What is fetched, for the log. */
    private suspend fun fetchText(url: String, what: String): String? = try {
        val response = http.get(url)
        if (response.status.isSuccess()) {
            response.bodyAsText()
        } else {
            Log.w(LOG_TAG, "Failed to fetch $what: ${response.status}")
            null
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(LOG_TAG, "Failed to fetch $what", e)
        null
    }

    private fun writeCache(file: File, text: String, what: String) {
        runCatching { file.writeText(text) }
            .onFailure { Log.w(LOG_TAG, "Failed to cache $what", it) }
    }

    private fun readCache(): People? = readText(fs.peopleCacheFile, "people")?.let(::decode)

    /**
     * The cached summaries, if they are in the language of [locale]. English has nothing to
     * read, and stands as it is.
     */
    private fun readSummariesCache(locale: String?): Summaries? {
        if (locale == null) return Summaries(null, emptyMap())
        val text = readText(fs.peopleSummariesCacheFile, "summaries") ?: return null
        val cached = try {
            json.decodeFromString<Summaries>(text)
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Failed to decode cached summaries", e)
            return null
        }
        return cached.takeIf { it.locale == locale }
    }

    private fun readText(file: File, what: String): String? {
        if (!file.exists()) return null
        return runCatching { file.readText() }
            .onFailure { Log.w(LOG_TAG, "Failed to read cached $what", it) }
            .getOrNull()
    }

    private fun decode(body: String): People? = try {
        json.decodeFromString<People>(body)
    } catch (e: Exception) {
        Log.w(LOG_TAG, "Failed to decode people", e)
        null
    }

    /**
     * @param contributors Everyone who committed, most first by what their commits count for.
     * @param contributors6Months Who committed over the last 6 months, the same way.
     * @param contributors3Months Who committed over the last 3 months, the same way.
     */
    @Serializable
    data class People(
        val contributors: List<Person> = emptyList(),
        @SerialName("contributors_6_months")
        val contributors6Months: List<Person> = emptyList(),
        @SerialName("contributors_3_months")
        val contributors3Months: List<Person> = emptyList(),
        val supporters: List<Person> = emptyList(),
        /** Every backer, the ones too many or too anonymous to list included. */
        @SerialName("supporters_total")
        val supportersTotal: Int = 0,
        /**
         * What each contributor committed, by the key of the period, such as [PERIOD_ALL_TIME],
         * and then by name. Empty for a period the API gives no details of.
         */
        @SerialName("contributor_details")
        val contributorDetails: Map<String, Map<String, Contribution>> = emptyMap(),
    ) {
        /**
         * The lists with the summaries of [translations], by period and then by name, in place of
         * the English ones they translate. Someone with no translation keeps the English summary.
         */
        fun withSummaries(translations: Map<String, Map<String, List<String>>>): People = copy(
            contributorDetails = contributorDetails.mapValues { (period, byName) ->
                val translated = translations[period].orEmpty()
                byName.mapValues { (name, contribution) ->
                    val summary = translated[name]?.let(::summaryLines)?.takeIf { it.isNotEmpty() }
                        ?: summaryLines(contribution.summary)
                    contribution.copy(summary = summary)
                }
            }
        )
    }

    /**
     * What someone committed in a period.
     *
     * @param summary Lines summing up the work. Empty if there is no summary yet.
     * @param first When the first commit of the period was made, or null if unknown.
     * @param latest When the latest commit of the period was made, or null if unknown.
     * @param repos Names of the repositories of [MORPHE_GITHUB_ORG] committed to in the period.
     */
    @Serializable
    data class Contribution(
        val summary: List<String> = emptyList(),
        val commits: Int = 0,
        @Serializable(with = LenientInstantSerializer::class)
        val first: Instant? = null,
        @Serializable(with = LenientInstantSerializer::class)
        val latest: Instant? = null,
        val repos: List<String> = emptyList(),
    ) {
        /**
         * GitHub's search for the commits of [login] in the period, newest first: in the
         * repositories committed to, or anywhere in the organization where the API does not say
         * which. The search starts the day before the first commit, so a commit made late in the
         * day in a time zone behind UTC is not left out.
         */
        fun commitSearchUrl(login: String): String {
            val terms = buildList {
                add("author:$login")
                first?.let { add("author-date:>=${it.atZone(ZoneOffset.UTC).toLocalDate().minusDays(1)}") }
                if (repos.isEmpty()) {
                    add("org:$MORPHE_GITHUB_ORG")
                } else {
                    repos.forEach { add("repo:$MORPHE_GITHUB_ORG/$it") }
                }
            }
            val query = URLEncoder.encode(terms.joinToString(" "), Charsets.UTF_8.name())
            return "https://$GITHUB_HOST/search?q=$query&type=commits&s=author-date&o=desc"
        }
    }

    /**
     * Summaries of the contributors in one language, by period and then by name.
     *
     * @param locale Name of the file they were fetched from, see [summaryLocale]. Null for English.
     */
    @Serializable
    private data class Summaries(
        val locale: String?,
        val lines: Map<String, Map<String, List<String>>>,
    )

    /**
     * @param avatar Null for someone without a picture of their own, who goes by an initial.
     * @param mega Whether a supporter is a Mega Supporter. Always false for a contributor.
     */
    @Serializable
    data class Person(
        val name: String,
        val url: String,
        val avatar: String? = null,
        val mega: Boolean = false,
    )

    companion object {
        // The lists change a few times a day at most, far less often than the dialogs are opened
        private const val FETCH_INTERVAL_MILLIS = 60 * 60 * 1000L

        // Keys of the periods in the API, which key the contributor details and their translations
        const val PERIOD_ALL_TIME = "contributors"
        const val PERIOD_6_MONTHS = "contributors_6_months"
        const val PERIOD_3_MONTHS = "contributors_3_months"

        /**
         * The languages the API serves summaries in, named as the folders of the app strings without
         * their 'r'. Kept by hand, as the API answers a missing file with a page rather than an error.
         * A language with more than one file has its default first.
         */
        private val SUMMARY_LOCALES = listOf(
            "af-ZA", "ar-SA", "az-AZ", "be-BY", "bg-BG", "bn-BD", "bs-BA", "ca-ES", "ckb-IR", "cs-CZ",
            "da-DK", "de-DE", "el-GR", "es-ES", "et-EE", "eu-ES", "fa-IR", "fi-FI", "fil-PH", "fr-FR",
            "ga-IE", "gl-ES", "hr-HR", "hu-HU", "in-ID", "is-IS", "it-IT", "iw-IL", "ja-JP", "kk-KZ",
            "kmr-TR", "ko-KR", "ky-KG", "lo-LA", "lt-LT", "lv-LV", "mk-MK", "mn-MN", "mr-IN", "ms-MY",
            "nb-NO", "nl-NL", "pl-PL", "pt-BR", "pt-PT", "ro-RO", "ru-RU", "sk-SK", "sl-SI", "sq-AL",
            "sr-SP", "sr-CS", "sv-SE", "sw-KE", "th-TH", "tr-TR", "uk-UA", "ur-IN", "uz-UZ", "vi-VN",
            "zh-CN", "zh-TW", "zu-ZA"
        )

        /**
         * @return The name of the file of summaries in the language of [locale], or null for
         *   English, which the people themselves are summed up in, and for a language with no
         *   translation.
         */
        fun summaryLocale(locale: Locale): String? {
            val language = when (locale.language) {
                // Java has given both the current and the obsolete codes of these over the years
                "he" -> "iw"
                "id" -> "in"
                "tl" -> "fil"
                else -> locale.language
            }
            if (language == "en") return null

            val country = locale.country
            val script = locale.script
            if (language == "zh") {
                val traditional = script == "Hant" || (script.isEmpty() && country in TRADITIONAL_CHINESE_REGIONS)
                return if (traditional) "zh-TW" else "zh-CN"
            }
            if (language == "sr") {
                return if (script == "Latn") "sr-CS" else "sr-SP"
            }

            var fallback: String? = null
            for (summaryLocale in SUMMARY_LOCALES) {
                if (!summaryLocale.startsWith("$language-")) continue
                if (summaryLocale.endsWith("-$country")) return summaryLocale
                if (fallback == null) fallback = summaryLocale
            }
            return fallback
        }

        /** [lines] without the blank ones, and without the space around the others. */
        private fun summaryLines(lines: List<String>): List<String> = lines.map(String::trim).filter(String::isNotEmpty)
    }
}

/**
 * An ISO-8601 instant, or null for one that is missing or cannot be read, which leaves the rest of
 * the lists standing.
 */
@OptIn(ExperimentalSerializationApi::class)
private object LenientInstantSerializer : KSerializer<Instant?> {
    override val descriptor = PrimitiveSerialDescriptor("java.time.Instant", PrimitiveKind.STRING).nullable

    override fun serialize(encoder: Encoder, value: Instant?) {
        if (value == null) encoder.encodeNull() else encoder.encodeString(value.toString())
    }

    override fun deserialize(decoder: Decoder): Instant? {
        if (!decoder.decodeNotNullMark()) return decoder.decodeNull()
        val text = decoder.decodeString()
        return try {
            Instant.parse(text)
        } catch (e: DateTimeParseException) {
            Log.w(LOG_TAG, "Failed to parse the date $text", e)
            null
        }
    }
}
