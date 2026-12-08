/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.repository

import app.morphe.manager.domain.repository.PeopleRepository.Companion.summaryLocale
import app.morphe.manager.domain.repository.PeopleRepository.Contribution
import app.morphe.manager.domain.repository.PeopleRepository.People
import kotlinx.serialization.json.Json
import java.time.Instant
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The contributor details come from the Morphe API in English, with translations of their
 * summaries served one file per language next to them.
 */
class PeopleSummariesTest {
    private val json = Json {
        encodeDefaults = true
        isLenient = true
        ignoreUnknownKeys = true
    }

    private fun locale(tag: String) = Locale.forLanguageTag(tag)

    @Test
    fun `English has no translation to fetch`() {
        assertNull(summaryLocale(locale("en")))
        assertNull(summaryLocale(locale("en-GB")))
    }

    @Test
    fun `a language goes to the file of its country, or to its default one`() {
        assertEquals("de-DE", summaryLocale(locale("de-AT")))
        assertEquals("pt-BR", summaryLocale(locale("pt-BR")))
        assertEquals("pt-PT", summaryLocale(locale("pt-PT")))
        assertEquals("pt-BR", summaryLocale(locale("pt")))
        assertEquals("ne-NP", summaryLocale(locale("ne")))
        assertEquals("ne-NP", summaryLocale(locale("ne-IN")))
        // Not translated, as the model too often wrote another language.
        assertNull(summaryLocale(locale("pa-IN")))
        assertNull(summaryLocale(locale("xx-YY")))
    }

    @Test
    fun `current and obsolete codes go to the same file`() {
        assertEquals("iw-IL", summaryLocale(locale("he-IL")))
        assertEquals("iw-IL", summaryLocale(locale("iw-IL")))
        assertEquals("in-ID", summaryLocale(locale("id-ID")))
        assertEquals("in-ID", summaryLocale(locale("in-ID")))
        assertEquals("fil-PH", summaryLocale(locale("tl-PH")))
        assertEquals("fil-PH", summaryLocale(locale("fil")))
    }

    @Test
    fun `Chinese and Serbian go by their script`() {
        assertEquals("zh-CN", summaryLocale(locale("zh")))
        assertEquals("zh-CN", summaryLocale(locale("zh-Hans-HK")))
        assertEquals("zh-TW", summaryLocale(locale("zh-Hant")))
        assertEquals("zh-TW", summaryLocale(locale("zh-HK")))
        assertEquals("zh-TW", summaryLocale(locale("zh-MO")))
        assertEquals("sr-SP", summaryLocale(locale("sr")))
        assertEquals("sr-CS", summaryLocale(locale("sr-Latn-RS")))
    }

    private val people = json.decodeFromString<People>(
        """
        {
          "contributors": [{"name": "alice", "url": "https://github.com/alice"}],
          "supporters": [],
          "contributor_details": {
            "contributors": {
              "alice": {
                "summary": [" Fixed the player ", ""],
                "commits": 12,
                "additions": null,
                "deletions": 40,
                "repos": ["morphe-patches", "morphe-manager"],
                "first": "2026-03-02T10:00:00Z",
                "latest": "2026-11-20T18:30:00Z"
              },
              "bob": {"commits": 1, "first": null, "latest": null}
            }
          }
        }
        """
    )

    @Test
    fun `contributor details are read with their dates`() {
        val alice = people.contributorDetails.getValue("contributors").getValue("alice")
        assertEquals(12, alice.commits)
        assertEquals(Instant.parse("2026-03-02T10:00:00Z"), alice.first)
        assertEquals(Instant.parse("2026-11-20T18:30:00Z"), alice.latest)

        val bob = people.contributorDetails.getValue("contributors").getValue("bob")
        assertEquals(emptyList(), bob.summary)
        assertNull(bob.first)
        assertNull(bob.latest)
    }

    @Test
    fun `lists without contributor details still read`() {
        val older = json.decodeFromString<People>("""{"contributors": [], "supporters": []}""")
        assertEquals(emptyMap(), older.contributorDetails)
    }

    @Test
    fun `a translated summary replaces the English one, which stays for anyone untranslated`() {
        val translated = people.withSummaries(
            mapOf("contributors" to mapOf("alice" to listOf("Hat den Player repariert", "  "), "carol" to listOf("x")))
        ).contributorDetails.getValue("contributors")
        assertEquals(listOf("Hat den Player repariert"), translated.getValue("alice").summary)
        assertEquals(12, translated.getValue("alice").commits)

        val english = people.withSummaries(emptyMap()).contributorDetails.getValue("contributors")
        assertEquals(listOf("Fixed the player"), english.getValue("alice").summary)
    }

    @Test
    fun `the commit search covers the repositories committed to from the day before the first commit`() {
        val alice = people.contributorDetails.getValue("contributors").getValue("alice")
        assertEquals(listOf("morphe-patches", "morphe-manager"), alice.repos)
        assertEquals(
            "https://github.com/search?q=author%3Aalice+author-date%3A%3E%3D2026-03-01" +
                "+repo%3AMorpheApp%2Fmorphe-patches+repo%3AMorpheApp%2Fmorphe-manager" +
                "&type=commits&s=author-date&o=desc",
            alice.commitSearchUrl("alice")
        )
    }

    @Test
    fun `the commit search goes by UTC days`() {
        // Already the next day in UTC, so the search starts on the day before that
        val late = Contribution(first = Instant.parse("2026-01-01T00:30:00Z"), repos = listOf("morphe-patches"))
        assertEquals(
            "https://github.com/search?q=author%3Abob+author-date%3A%3E%3D2025-12-31" +
                "+repo%3AMorpheApp%2Fmorphe-patches&type=commits&s=author-date&o=desc",
            late.commitSearchUrl("bob")
        )
    }

    @Test
    fun `the commit search covers the organization where the repositories are unknown`() {
        assertEquals(
            "https://github.com/search?q=author%3Abob+org%3AMorpheApp&type=commits&s=author-date&o=desc",
            Contribution(commits = 1).commitSearchUrl("bob")
        )
    }
}
