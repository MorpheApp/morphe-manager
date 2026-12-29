/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/domain/bundles/RemotePatchBundle.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.domain.bundles

import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.network.api.ReleaseAPI
import app.morphe.manager.network.dto.ReleaseAsset
import app.morphe.manager.network.service.AssetDownloader
import app.morphe.manager.network.service.HttpService
import app.morphe.manager.network.utils.getOrThrow
import app.morphe.manager.patcher.patch.PatchBundleIncompleteException
import app.morphe.manager.util.*
import app.morphe.patcher.patch.compareVersions
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.request.url
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.contentLength
import io.ktor.http.contentType
import io.ktor.utils.io.jvm.javaio.toInputStream
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.*
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream

data class PatchBundleDownloadResult(
    val versionSignature: String,
    val assetCreatedAtMillis: Long?
)

typealias PatchBundleDownloadProgress = (bytesRead: Long, bytesTotal: Long?) -> Unit

/** A source's changelog as its dialog shows it, see [RemotePatchBundle.fetchChangelog]. */
data class BundleChangelog(
    /** Newest first. */
    val entries: List<ChangelogEntry>,
    /** The release page of the newest of [entries]. */
    val latestPageUrl: String?
)

private val doubleBracketLinkRegex = Regex("""\[\[([^]]+)]\(([^)]+)\)]""")

private fun String.sanitizePatchChangelogMarkdown(): String =
    doubleBracketLinkRegex.replace(this) { match ->
        val label = match.groupValues[1]
        val link = match.groupValues[2]
        "[\\[$label\\]]($link)"
    }

/** What a remote bundle reaches its source with, handed to it by whoever builds the bundle. */
class RemoteBundleServices(
    val http: HttpService,
    val api: ReleaseAPI,
    val assetDownloader: AssetDownloader,
    val prefs: PreferencesManager
)

sealed class RemotePatchBundle(
    name: String,
    uid: Int,
    displayName: String?,
    createdAt: Long?,
    updatedAt: Long?,
    private val installedVersionSignatureInternal: String?,
    error: Throwable?,
    directory: File,
    val endpoint: String,
    enabled: Boolean,
    protected val services: RemoteBundleServices,
) : PatchBundleSource(name, uid, displayName, createdAt, updatedAt, error, directory, enabled) {
    protected val http = services.http
    protected val api = services.api
    private val refusedReleaseFile = directory.resolve("refused-release")

    override val patchSourceEntry: String get() = patchSourceEntryForEndpoint(endpoint)

    protected abstract suspend fun getLatestInfo(): ReleaseAsset
    abstract override fun copy(
        error: Throwable?,
        name: String,
        displayName: String?,
        createdAt: Long?,
        updatedAt: Long?,
        enabled: Boolean
    ): RemotePatchBundle

    protected open suspend fun download(info: ReleaseAsset, onProgress: PatchBundleDownloadProgress? = null) =
        withContext(Dispatchers.IO) {
            installPatchBundle("Downloading patch bundle", publishedKey = info.publicKey) { staging ->
                services.assetDownloader.downloadToFile(
                    downloadUrl = info.downloadUrl,
                    saveLocation = staging,
                    onProgress = onProgress
                )
            }

            PatchBundleDownloadResult(
                versionSignature = info.version,
                assetCreatedAtMillis = info.createdAtMillis
            )
        }

    /**
     * The latest release there is right now, as an update has to know it. It is remembered for
     * [fetchLatestReleaseInfo], and its page URL for [browsePageUrl], so neither asks again.
     */
    suspend fun checkLatestReleaseInfo(): ReleaseAsset = getLatestInfo().also { asset ->
        val key = "$uid|$endpoint"
        // A changelog read before a release came out does not list it
        val known = releaseInfoCache[key]?.version ?: installedVersionSignatureInternal
        if (asset.version != known) forgetChangelogs()
        releaseInfoCache[key] = asset
        asset.pageUrl?.let { pageUrls[uid] = it }
    }

    /**
     * Downloads the latest version regardless if there is a new update available.
     */
    suspend fun downloadLatest(onProgress: PatchBundleDownloadProgress? = null): PatchBundleDownloadResult =
        download(checkLatestReleaseInfo(), onProgress)

    suspend fun update(onProgress: PatchBundleDownloadProgress? = null): PatchBundleDownloadResult? =
        withContext(Dispatchers.IO) {
            val info = checkLatestReleaseInfo()

            if (hasInstalled()
                && info.version == installedVersionSignatureInternal
                && info.createdAtMillis == createdAt
            ) return@withContext null

            downloadUnlessRefused(info, onProgress)
        }

    /**
     * [download], unless an earlier download refused the same release, for its signer or for
     * being incomplete, while the source trusted the same key as now, which would only download
     * it to refuse it again.
     */
    private suspend fun downloadUnlessRefused(
        info: ReleaseAsset,
        onProgress: PatchBundleDownloadProgress?
    ): PatchBundleDownloadResult {
        val release = listOf(info.version, info.createdAt, readSigningKey().orEmpty()).joinToString("|")
        val refused = refusedReleaseFile.takeIf { it.exists() }?.readLines()
        if (refused?.firstOrNull() == release) refusalOf(refused)?.let { throw it }

        return try {
            download(info, onProgress).also { refusedReleaseFile.delete() }
        } catch (e: PatchBundleSignerChangedException) {
            refuse(release, REFUSED_FOR_SIGNER, e.signer.orEmpty())
            throw e
        } catch (e: PatchBundleIncompleteException) {
            refuse(release, REFUSED_AS_INCOMPLETE, e.message.orEmpty())
            throw e
        }
    }

    private fun refuse(release: String, reason: String, detail: String) =
        refusedReleaseFile.writeText(listOf(release, reason, detail).joinToString("\n"))

    /** The error a release was refused with, as [refuse] wrote it, null for a reason not known here. */
    private fun refusalOf(lines: List<String>): Exception? {
        val detail = lines.getOrNull(2).orEmpty()
        return when (lines.getOrNull(1)) {
            REFUSED_FOR_SIGNER -> PatchBundleSignerChangedException(detail.ifEmpty { null })
            REFUSED_AS_INCOMPLETE -> PatchBundleIncompleteException(detail)
            else -> null
        }
    }

    /** The latest release as a changelog names it, up to [CHANGELOG_CACHE_TTL] old. */
    private suspend fun fetchLatestReleaseInfo(): ReleaseAsset =
        releaseInfoCache["$uid|$endpoint"] ?: checkLatestReleaseInfo()

    /**
     * Page URL declared by the manifest of the most recently fetched release, if any.
     */
    private val manifestPageUrl: String? get() = pageUrls[uid]

    /**
     * Where the "open in browser" action takes the user: the source itself, not a single release.
     *
     * Hosts other than a [CodeHost] have no known repository layout, so those fall back to the
     * page URL the manifest declares and finally to the endpoint, keeping self-hosted sources on
     * their own server instead of an unrelated repository.
     */
    open val browsePageUrl: String
        get() = repositoryUrl ?: manifestPageUrl ?: endpoint

    /** The repository of a source on a [CodeHost], which its release pages are found under. */
    open val repositoryUrl: String?
        get() = inferPageUrlFromEndpoint(endpoint)

    /**
     * Where the "report an issue" action takes the user: the repository's issues page.
     *
     * Follows the same order as [browsePageUrl] and appends the host's [CodeHost.issuesPath].
     * Other hosts have no known issues layout, so those land on the browse page instead of a
     * guessed path.
     */
    open val issuesPageUrl: String
        get() = inferIssuesUrlFromEndpoint(endpoint)
            ?: manifestPageUrl?.let(::inferIssuesUrlFromEndpoint)
            ?: browsePageUrl

    /**
     * The link this source reads as where it is typed: its repository when that expands to the same
     * bundle, as a link typed in short does, and its endpoint otherwise, such as for another branch.
     */
    val typedLink: String
        get() = inferPageUrlFromEndpoint(endpoint)
            ?.takeIf { runCatching { SourceUrl.normalizeBundleUrl(it) }.getOrNull() == endpoint }
            ?: endpoint

    /** Add-source link for this source, see [addSourceLinkForEndpoint]. */
    open val addSourceLink: String?
        get() = addSourceLinkForEndpoint(endpoint, name)

    /**
     * Shared cache logic for [fetchChangelogEntries] and its overrides.
     */
    protected suspend fun fetchAndCacheEntries(
        cacheKey: String,
        fetch: suspend () -> List<ChangelogEntry>
    ): List<ChangelogEntry> = entriesCache[cacheKey] ?: fetch().also { entriesCache[cacheKey] = it }

    /**
     * Fetches entries from CHANGELOG.md next to the bundle endpoint.
     * Results cached for [CHANGELOG_CACHE_TTL]; invalidate via [clearChangelogCache].
     */
    open suspend fun fetchChangelogEntries(): List<ChangelogEntry> {
        val changelogUrl = api.changelogUrlFromBundleEndpoint(endpoint) ?: return emptyList()
        return fetchAndCacheEntries("$uid|$changelogUrl") {
            api.fetchChangelogFromUrl(changelogUrl)
        }
    }

    /**
     * [fetchChangelogEntries] as the source's channel reads it. The stable changelog also keeps
     * the dev builds merged into each release, which the release itself already sums up.
     */
    suspend fun fetchChannelChangelogEntries(): List<ChangelogEntry> {
        val entries = fetchChangelogEntries()
        return if (usesPrerelease) entries else entries.filterNot { it.isPrerelease }
    }

    /**
     * Releases on the source's channel that an app patched with [version] has yet to get, see
     * [ChangelogParser.entriesSince]. The stable history a dev changelog stops short of is read
     * only when needed, and the dev entries alone stand in for it when it cannot be.
     */
    suspend fun fetchChangelogSince(version: String?): List<ChangelogEntry> {
        val entries = fetchChannelChangelogEntries()
        val stableHistory = if (usesPrerelease && ChangelogParser.stopsAbove(entries, version)) {
            try {
                fetchFullChangelogEntries()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        } else emptyList()
        return ChangelogParser.entriesSince(entries, version, stableHistory)
    }

    /**
     * Full stable history from `main`, ignoring `stopAfterFirstStable`. Older history
     * consists of stable releases by definition, so we always fetch from `main`.
     * Cached separately from [fetchChangelogEntries] with the `|full` suffix.
     */
    open suspend fun fetchFullChangelogEntries(): List<ChangelogEntry> = emptyList()

    /**
     * What the changelog of this source shows, narrowed to [subject] with [generalChangesHeading]
     * over the bullets that name no app.
     *
     * Prerelease channel: entries from the last stable release onwards.
     * Stable: entries newer than the installed version, plus the installed version itself, with
     * no prerelease builds, as each release already sums up the builds that led to it.
     * A [sinceVersion] replaces both baselines with the caller's own, see [fetchChangelogSince].
     * Falls back to the latest release's own notes if CHANGELOG.md is unavailable.
     */
    suspend fun fetchChangelog(
        sinceVersion: String?,
        subject: ChangelogSubject?,
        generalChangesHeading: String
    ): BundleChangelog = withContext(Dispatchers.Default) {
        val shownEntries = if (sinceVersion != null) {
            // A caller's baseline asks what changed since it, not including it
            fetchChangelogSince(sinceVersion)
        } else {
            val allEntries = fetchChannelChangelogEntries()
            if (usesPrerelease) {
                // Prerelease: from the last stable release onwards
                val lastStable = allEntries.firstOrNull { !it.isPrerelease }
                if (lastStable != null)
                    ChangelogParser.entriesNewerThan(allEntries, lastStable.version) + lastStable
                else allEntries.take(30)
            } else {
                // Stable: from the installed version onwards
                val installed = installedVersionSignature
                ChangelogParser.entriesNewerThan(allEntries, installed) +
                        listOfNotNull(installed?.let { ChangelogParser.findVersion(allEntries, it) })
            }
        }
        val entries = ChangelogParser.entriesFor(shownEntries, subject, generalChangesHeading)
        if (entries.isNotEmpty() || subject != null) {
            BundleChangelog(
                entries = entries,
                latestPageUrl = entries.firstOrNull()?.version?.let { version ->
                    repositoryUrl?.let { releasePageUrl(it, version) }
                }
            )
        } else {
            val asset = fetchLatestReleaseInfo()
            BundleChangelog(
                entries = listOf(
                    ChangelogEntry(
                        version = asset.version,
                        date = null,
                        content = asset.description.sanitizePatchChangelogMarkdown()
                    )
                ),
                latestPageUrl = asset.pageUrl
            )
        }
    }

    /**
     * The releases before those [fetchChangelog] gave as [shown], narrowed as it narrows them.
     * History is the stable timeline, led on the prerelease channel by the dev builds of the
     * cycle under way, which only its own changelog lists. The stable one keeps every merged dev
     * build too, and those are left out.
     */
    suspend fun fetchOlderChangelog(
        shown: List<ChangelogEntry>,
        subject: ChangelogSubject?,
        generalChangesHeading: String
    ): List<ChangelogEntry> = withContext(Dispatchers.Default) {
        val shownVersions = shown.mapTo(HashSet()) { it.version.normalizeVersion() }
        val oldestShown = shown.lastOrNull()?.version
        val history = fetchChannelChangelogEntries().filter { it.isPrerelease } +
                fetchFullChangelogEntries().filterNot { it.isPrerelease }
        val older = history.filter {
            // Skip versions already shown above
            it.version.normalizeVersion() !in shownVersions
                    // A dev changelog lagging behind the stable one must not put newer
                    // releases under the earlier ones
                    && (oldestShown == null || !isNewerVersion(oldestShown, it.version))
        }
        ChangelogParser.entriesFor(older, subject, generalChangesHeading)
    }

    /** Drops every cached read for this source, so the next one goes to the network. */
    fun clearChangelogCache() {
        pageUrls.remove(uid)
        releaseInfoCache.remove("$uid|$endpoint")
        forgetChangelogs()
    }

    private fun forgetChangelogs() = entriesCache.removeKeys { it.startsWith("$uid|") }

    companion object {
        private const val REFUSED_FOR_SIGNER = "signer"
        private const val REFUSED_AS_INCOMPLETE = "incomplete"

        internal const val CHANGELOG_CACHE_TTL = 10 * 60 * 1000L
        private val releaseInfoCache = TimedCache<String, ReleaseAsset>(CHANGELOG_CACHE_TTL)
        private val entriesCache = TimedCache<String, List<ChangelogEntry>>(CHANGELOG_CACHE_TTL)

        // Manifest page URLs by source uid, kept here because bundle instances are recreated on every reload
        private val pageUrls = ConcurrentHashMap<Int, String>()

        /**
         * Infer the repository page URL from various endpoint formats.
         * Returns null for hosts other than a [CodeHost], whose repository layout is unknown.
         */
        fun inferPageUrlFromEndpoint(endpoint: String): String? =
            SourceUrl.parse(endpoint)?.repositoryUrl

        /**
         * Add-source link for [endpoint], or null when it would add a different source. The link
         * carries only owner/repo, which expands to the root bundle file, so only that layout on
         * the stable or dev branch qualifies.
         */
        fun addSourceLinkForEndpoint(endpoint: String, name: String?): String? {
            val source = SourceUrl.parse(endpoint) ?: return null
            val branch = source.branch?.takeIf { it == BRANCH_STABLE || it == BRANCH_DEV } ?: return null
            val rootBundle = source.rawFileUrl(branch, DEFAULT_BUNDLE_FILE) ?: return null
            if ("https://${source.host}/${source.segments.joinToString("/")}" != rootBundle) return null

            return buildString {
                append("$MORPHE_WEBSITE_URL$ADD_SOURCE_PATH?${source.repositoryKey}")
                name?.takeIf { it.isNotBlank() }?.let {
                    append("&name=").append(URLEncoder.encode(it, "UTF-8").replace("+", "%20"))
                }
            }
        }

        /**
         * [PatchBundleSource.patchSourceEntry] of a remote source: the repository on a [CodeHost]
         * whatever the branch, file or pull request, otherwise the host and path. The
         * query and user info are left out, as they can hold a token.
         */
        fun patchSourceEntryForEndpoint(endpoint: String): String {
            val source = SourceUrl.parse(endpoint) ?: return "url=unknown"
            val entry = source.repositoryKey
                ?: ("url=" + (listOf(source.host) + source.segments).joinToString("/"))
            // Commas separate entries, and the API takes printable ASCII only
            return entry.replace(",", "%2C").filter { it in '!'..'~' }
                .take(MAX_PATCH_SOURCE_ENTRY_LENGTH)
        }

        /**
         * Issues page of the repository [url] points at, be it the repository page, a release or a
         * raw file. Returns null for hosts other than a [CodeHost], whose issues layout is unknown.
         */
        fun inferIssuesUrlFromEndpoint(url: String): String? = SourceUrl.parse(url)?.issuesUrl
    }

    val installedVersionSignature: String? get() = installedVersionSignatureInternal
}

class JsonPatchBundle(
    name: String,
    uid: Int,
    displayName: String?,
    createdAt: Long?,
    updatedAt: Long?,
    installedVersionSignature: String?,
    error: Throwable?,
    directory: File,
    endpoint: String,
    enabled: Boolean,
    services: RemoteBundleServices,
    val usePrerelease: Boolean = false,
) : RemotePatchBundle(name, uid, displayName, createdAt, updatedAt, installedVersionSignature, error, directory, endpoint, enabled, services) {

    /**
     * The branch the endpoint URL currently points to.
     * Returns null if the URL uses refs/heads/... or is not a recognized format.
     */
    val endpointBranch: String? get() = SourceUrl.parse(endpoint)?.branch

    /**
     * Returns the raw file [url] points at on [targetBranch], or [url] unchanged when it names no
     * branch of a [CodeHost] repository, such as a `refs/heads/...` link, or no file.
     */
    private fun switchBranchInUrl(url: String, targetBranch: String): String =
        SourceUrl.parse(url)?.takeIf { it.branch != null }?.rawFileUrl(targetBranch) ?: url

    /**
     * The endpoint on [branch], see [switchBranchInUrl]. Only an endpoint on `BRANCH_STABLE` or
     * `BRANCH_DEV` follows the channel, one on any other branch was picked on purpose and stays.
     */
    private fun endpointOn(branch: String) =
        if (supportsPrerelease) switchBranchInUrl(endpoint, branch) else endpoint

    /** The endpoint for the current [usePrerelease] state, see [endpointOn]. */
    private val activeEndpoint get() = endpointOn(if (usePrerelease) BRANCH_DEV else BRANCH_STABLE)

    /** Returns true if this bundle supports prerelease toggling, see [Companion.supportsPrerelease]. */
    val supportsPrerelease: Boolean get() = supportsPrerelease(endpoint)

    /**
     * Fetches the latest release metadata for this bundle.
     *
     * When [usePrerelease] is enabled and [supportsPrerelease] is true, both the `BRANCH_DEV` and
     * `BRANCH_STABLE` JSON endpoints are fetched in parallel and the one with the
     * higher version is returned. This prevents missing a stable release when a third-party
     * source hasn't updated its `BRANCH_DEV` JSON after shipping a new stable build.
     *
     * When [usePrerelease] is disabled (or the endpoint does not support branch switching),
     * only the [activeEndpoint] is fetched.
     *
     * @throws IllegalStateException if both channels are unreachable.
     */
    override suspend fun getLatestInfo() = withContext(Dispatchers.IO) {
        val asset = if (usePrerelease && supportsPrerelease) {
            // Fetch both BRANCH_DEV and BRANCH_STABLE in parallel; return whichever has the newer version.
            // Needed because third-party devs sometimes don't update the BRANCH_DEV JSON when a new
            // stable release is tagged, so the dev channel would otherwise stay on an older
            // pre-release and the stable update would go unnoticed
            coroutineScope {
                val devDeferred = async {
                    runCatching { fetchManifest(endpointOn(BRANCH_DEV)) }.getOrNull()
                }
                val stableDeferred = async {
                    runCatching { fetchManifest(endpointOn(BRANCH_STABLE)) }.getOrNull()
                }
                val devAsset = devDeferred.await()
                val stableAsset = stableDeferred.await()
                when {
                    devAsset == null && stableAsset == null -> error("No release found for $name")
                    devAsset == null -> stableAsset!!
                    stableAsset == null -> devAsset
                    compareVersions(devAsset.version, stableAsset.version) >= 0 -> devAsset
                    else -> stableAsset
                }
            }
        } else {
            fetchManifest(activeEndpoint)
        }

        // If pageUrl is not set, try to infer it from the endpoint and add version tag
        if (asset.pageUrl == null) {
            val repoUrl = inferPageUrlFromEndpoint(endpoint)
            val inferredPageUrl = if (repoUrl != null && asset.version.isNotBlank()) {
                releasePageUrl(repoUrl, asset.version)
            } else {
                // Fallback to repository URL if version is missing
                repoUrl
            }
            asset.copy(pageUrl = inferredPageUrl)
        } else {
            asset
        }
    }

    private suspend fun fetchManifest(url: String) = api.rawFileRequest<ReleaseAsset>(url).getOrThrow()

    override suspend fun fetchChangelogEntries(): List<ChangelogEntry> {
        val changelogUrl = api.changelogUrlFromBundleEndpoint(activeEndpoint) ?: return emptyList()
        return fetchAndCacheEntries("$uid|$changelogUrl") {
            api.fetchChangelogFromUrl(changelogUrl, stopAfterFirstStable = usePrerelease)
        }
    }

    override suspend fun fetchFullChangelogEntries(): List<ChangelogEntry> {
        val changelogUrl = api.changelogUrlFromBundleEndpoint(endpointOn(BRANCH_STABLE)) ?: return emptyList()
        return fetchAndCacheEntries("$uid|$changelogUrl|full") {
            api.fetchChangelogFromUrl(changelogUrl, stopAfterFirstStable = false)
        }
    }

    override fun copy(
        error: Throwable?,
        name: String,
        displayName: String?,
        createdAt: Long?,
        updatedAt: Long?,
        enabled: Boolean
    ) = JsonPatchBundle(
        name, uid, displayName, createdAt, updatedAt,
        installedVersionSignature, error, directory, endpoint, enabled, services, usePrerelease,
    )

    fun copy(usePrerelease: Boolean) = JsonPatchBundle(
        name, uid, displayName, createdAt, updatedAt,
        installedVersionSignature, error, directory, endpoint, enabled, services, usePrerelease,
    )

    companion object {
        /**
         * Whether a source reading [endpoint] can switch to prerelease. Only an endpoint that
         * explicitly points to the `BRANCH_STABLE` or `BRANCH_DEV` branch can.
         */
        fun supportsPrerelease(endpoint: String): Boolean =
            SourceUrl.parse(endpoint)?.branch.let { it == BRANCH_STABLE || it == BRANCH_DEV }
    }
}

class APIPatchBundle(
    name: String,
    uid: Int,
    displayName: String?,
    createdAt: Long?,
    updatedAt: Long?,
    installedVersionSignature: String?,
    error: Throwable?,
    directory: File,
    endpoint: String,
    enabled: Boolean,
    services: RemoteBundleServices,
    val usePrerelease: Boolean = false,
) : RemotePatchBundle(name, uid, displayName, createdAt, updatedAt, installedVersionSignature, error, directory, endpoint, enabled, services) {
    // Releases declare their key, but the API fallback and older releases do not
    override suspend fun getLatestInfo() = api.getPatchesUpdate(usePrerelease).getOrThrow()
        .let { it.copy(publicKey = it.publicKey ?: SOURCE_SIGNING_KEY) }

    // The endpoint is the API identifier rather than a browsable URL
    override val repositoryUrl: String get() = SOURCE_REPO_URL

    override val issuesPageUrl: String get() = "$SOURCE_REPO_URL/issues"

    // Every install already has the default source
    override val addSourceLink: String? get() = null

    override val patchSourceEntry: String get() = patchSourceEntryForEndpoint(SOURCE_REPO_URL)

    override suspend fun fetchChangelogEntries(): List<ChangelogEntry> {
        val branch = if (usePrerelease) BRANCH_DEV else BRANCH_STABLE
        return fetchAndCacheEntries("$uid|$branch") {
            api.fetchPatchesChangelog(branch, stopAfterFirstStable = usePrerelease)
        }
    }

    override suspend fun fetchFullChangelogEntries(): List<ChangelogEntry> =
        fetchAndCacheEntries("$uid|$BRANCH_STABLE|full") {
            api.fetchPatchesChangelog(BRANCH_STABLE, stopAfterFirstStable = false)
        }

    override fun copy(
        error: Throwable?,
        name: String,
        displayName: String?,
        createdAt: Long?,
        updatedAt: Long?,
        enabled: Boolean
    ) = APIPatchBundle(
        name, uid, displayName, createdAt, updatedAt,
        installedVersionSignature, error, directory, endpoint, enabled, services, usePrerelease,
    )

    fun copy(usePrerelease: Boolean) = APIPatchBundle(
        name, uid, displayName, createdAt, updatedAt,
        installedVersionSignature, error, directory, endpoint, enabled, services, usePrerelease,
    )
}

class GitHubPullRequestBundle(
    name: String,
    uid: Int,
    displayName: String?,
    createdAt: Long?,
    updatedAt: Long?,
    installedVersionSignature: String?,
    error: Throwable?,
    directory: File,
    endpoint: String,
    enabled: Boolean,
    services: RemoteBundleServices
) : RemotePatchBundle(name, uid, displayName, createdAt, updatedAt, installedVersionSignature, error, directory, endpoint, enabled, services) {

    override suspend fun getLatestInfo() = withContext(Dispatchers.IO) {
        val [owner, repo, prNumber] = endpoint.split("/").let { parts ->
            Triple(parts[3], parts[4], parts[6])
        }

        api.getAssetFromPullRequest(owner, repo, prNumber)
    }

    override suspend fun download(info: ReleaseAsset, onProgress: PatchBundleDownloadProgress?) = withContext(Dispatchers.IO) {
        val gitHubPat = services.prefs.gitHubPat.get().also {
            if (it.isBlank()) throw RuntimeException("PAT is required")
        }

        installPatchBundle("Downloading patch bundle") { staging ->
            with(http.http) {
                prepareGet {
                    url(info.downloadUrl)
                    header("Authorization", "Bearer $gitHubPat")
                    // The client's request timeout covers the whole body, which a large bundle on a
                    // slow link outlasts while bytes are still arriving. The socket timeout still
                    // ends a stalled connection.
                    timeout { requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS }
                }.execute { httpResponse ->
                    val contentType = httpResponse.contentType()?.toString() ?: ""
                    val contentLength = httpResponse.contentLength()
                    val archiveSize = contentLength?.takeIf { it > 0 }

                    // GitHub Actions artifacts can be either:
                    //  - a zip archive (default): Content-Type application/zip or octet-stream with zip magic bytes
                    //  - a raw .mpp file (when compression is disabled in the workflow)
                    val isZip = contentType.contains("zip", ignoreCase = true)
                            || info.downloadUrl.endsWith(".zip", ignoreCase = true)

                    staging.outputStream().use { patchOutput ->
                        if (isZip) {
                            ZipInputStream(httpResponse.bodyAsChannel().toInputStream()).use { zis ->
                                // Use larger buffer for faster I/O (512 KB)
                                val buffer = ByteArray(512 * 1024)
                                val progress = ThrottledDownloadProgress(onProgress)
                                var extractedTotal: Long? = null

                                var entry = zis.nextEntry
                                while (entry != null) {
                                    if (!entry.isDirectory && entry.name.endsWith(".$MPP_EXTENSION")) {
                                        extractedTotal = entry.size.takeIf { it > 0 }

                                        while (true) {
                                            val read = zis.read(buffer)
                                            if (read == -1) break
                                            patchOutput.write(buffer, 0, read)
                                            // The extracted size, once known, is the real total
                                            progress.copied(read, extractedTotal ?: archiveSize)
                                        }
                                        break
                                    }
                                    zis.closeEntry()
                                    entry = zis.nextEntry
                                }

                                if (progress.bytes <= 0L) {
                                    throw IOException("No .mpp file found in the PR artifact")
                                }
                                progress.finished(extractedTotal ?: archiveSize)
                            }
                        } else {
                            // Raw .mpp artifact - stream directly without unzipping
                            val buffer = ByteArray(512 * 1024)
                            val channel = httpResponse.bodyAsChannel()
                            val progress = ThrottledDownloadProgress(onProgress)

                            while (!channel.isClosedForRead) {
                                val read = channel.readAvailable(buffer)
                                if (read <= 0) continue
                                patchOutput.write(buffer, 0, read)
                                progress.copied(read, archiveSize)
                            }

                            if (progress.bytes <= 0L) {
                                throw IOException("Empty .mpp artifact received from PR")
                            }
                            progress.finished(archiveSize)
                        }
                    }
                }
            }
        }

        PatchBundleDownloadResult(
            versionSignature = info.version,
            assetCreatedAtMillis = info.createdAtMillis
        )
    }

    override fun copy(
        error: Throwable?,
        name: String,
        displayName: String?,
        createdAt: Long?,
        updatedAt: Long?,
        enabled: Boolean
    ) = GitHubPullRequestBundle(
        name,
        uid,
        displayName,
        createdAt,
        updatedAt,
        installedVersionSignature,
        error,
        directory,
        endpoint,
        enabled,
        services
    )
}

/**
 * Bytes copied by a download, reported at most every 256 KB or 500 ms so a fast link does not
 * flood the UI, and once more when the copy ends.
 */
private class ThrottledDownloadProgress(private val onProgress: PatchBundleDownloadProgress?) {
    var bytes = 0L
        private set
    private var reportedBytes = 0L
    private var reportedAt = 0L

    fun copied(read: Int, total: Long?) {
        bytes += read
        val now = System.currentTimeMillis()
        if (bytes - reportedBytes >= 256 * 1024 || now - reportedAt >= 500) {
            reportedBytes = bytes
            reportedAt = now
            onProgress?.invoke(bytes, total)
        }
    }

    /** The final report, which falls back to the bytes copied when the size was never known. */
    fun finished(total: Long?) {
        onProgress?.invoke(bytes, total ?: bytes)
    }
}
