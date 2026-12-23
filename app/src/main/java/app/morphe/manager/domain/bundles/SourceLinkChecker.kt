/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.bundles

import androidx.annotation.StringRes
import app.morphe.manager.R
import app.morphe.manager.data.room.bundles.Source
import app.morphe.manager.domain.repository.BlocklistRepository
import app.morphe.manager.util.SOURCE_REPO_URL
import app.morphe.manager.util.SourceUrl
import java.util.Locale

/** Tells whether a link can be added as a remote source. */
class SourceLinkChecker(private val blocklist: BlocklistRepository) {
    /** Checks [url] as one to add beside [sources]. */
    fun check(url: String, sources: Collection<RemotePatchBundle>): RemoteUrlCheck = check(url, keysOf(sources))

    /** Checks [url] as one to add beside the sources that go by [takenKeys], see [keysOf]. */
    fun check(url: String, takenKeys: Set<String>): RemoteUrlCheck {
        val endpoint = try {
            SourceUrl.normalizeBundleUrl(url)
        } catch (_: IllegalArgumentException) {
            return RemoteUrlCheck.Rejected(RemoteSourceRejection.Invalid)
        }

        // Website gate is UX-only, so enforce the blocklist here for every code path
        if (blocklist.isBlocked(endpoint)) return RemoteUrlCheck.Rejected(RemoteSourceRejection.Blocked)

        // A pull request is a source of its own, though it shares its repository with one
        val repositoryKey = BlocklistRepository.keyOf(endpoint)
            .takeUnless { Source.from(endpoint) is Source.GitHubPullRequest }
        if (endpoint.lowercase(Locale.US) in takenKeys || repositoryKey in takenKeys) {
            return RemoteUrlCheck.Rejected(RemoteSourceRejection.Duplicate)
        }
        return RemoteUrlCheck.Accepted(endpoint)
    }

    /** The one of [sources] that [url] would duplicate, null when it is of none or is refused anyway. */
    fun duplicateOf(url: String, sources: Collection<RemotePatchBundle>): RemotePatchBundle? {
        val duplicate = RemoteUrlCheck.Rejected(RemoteSourceRejection.Duplicate)
        return sources.firstOrNull { check(url, listOf(it)) == duplicate }
    }

    /**
     * What [sources] are recognized by when a new one is checked against them: each endpoint,
     * lowercased. The built-in source's endpoint is an API identifier no link reads as, so it is
     * also known by the repository it publishes, in the form [BlocklistRepository.keyOf] gives.
     */
    fun keysOf(sources: Collection<RemotePatchBundle>): Set<String> = buildSet {
        sources.forEach { source ->
            add(source.endpoint.lowercase(Locale.US))
            if (source is APIPatchBundle) {
                BlocklistRepository.keyOf(SourceUrl.normalizeBundleUrl(SOURCE_REPO_URL))?.let(::add)
            }
        }
    }
}

/** A URL checked against what [SourceLinkChecker] accepts. */
sealed interface RemoteUrlCheck {
    /** Would be added, as a source reading [endpoint]. */
    data class Accepted(val endpoint: String) : RemoteUrlCheck {
        /** Whether the source could start on prerelease. */
        val supportsPrerelease get() = JsonPatchBundle.supportsPrerelease(endpoint)
    }

    data class Rejected(val reason: RemoteSourceRejection) : RemoteUrlCheck
}

/** Why a link is not added as a source. */
enum class RemoteSourceRejection(@StringRes val messageRes: Int) {
    Invalid(R.string.sources_management_invalid_url),
    Blocked(R.string.sources_management_blocked),
    Duplicate(R.string.sources_management_already_exists),
}
