/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/domain/bundles/PatchBundleSource.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.domain.bundles

import android.util.Log
import androidx.compose.runtime.Stable
import app.morphe.manager.domain.repository.PatchBundleHeldBackException
import app.morphe.manager.patcher.patch.PatchBundle
import app.morphe.manager.util.CodeHost
import app.morphe.manager.util.FilenameUtils
import app.morphe.manager.util.JSON_EXTENSION
import app.morphe.manager.util.LOG_TAG
import app.morphe.manager.util.MORPHE_GITHUB_ORG
import app.morphe.manager.util.MPP_EXTENSION
import app.morphe.manager.util.SourceUrl
import app.morphe.manager.util.moveOver
import app.morphe.manager.util.requireCompleteZip
import app.morphe.manager.util.writeTextAtomically
import app.morphe.patcher.patch.PatchBundleSignature
import java.io.File
import java.io.IOException
import java.net.URLEncoder

/**
 * Values of [PatchBundleSource.PATCH_SOURCE_HEADER] and
 * [PatchBundleSource.PATCH_SOURCE_VERSION_HEADER], see [PatchBundleSource.patchSourceHeaders].
 */
data class PatchSourceHeaders(val sources: String, val versions: String)

/**
 * A [PatchBundle] source.
 */
@Stable
sealed class PatchBundleSource(
    val name: String,
    val uid: Int,
    val displayName: String?,
    val createdAt: Long?,
    val updatedAt: Long?,
    error: Throwable?,
    protected val directory: File,
    val enabled: Boolean
) {
    protected val patchesFile = directory.resolve("patches.jar")
    internal val patchesJarFile: File get() = patchesFile
    private val signingKeyFile = directory.resolve(SIGNING_KEY_FILE_NAME)

    /**
     * Key every bundle of this source has to be signed with, the key of the first signed bundle it
     * installed. Null while it installed none, and then any bundle is accepted.
     */
    val signingKey: String? by lazy { readSigningKey() }

    /** [signingKey] in the short form people compare, see [PatchBundleSignature.fingerprint]. */
    val signingKeyFingerprint: String? by lazy { signingKey?.let(PatchBundleSignature::fingerprint) }

    val state = runCatching {
        when {
            error != null -> State.Failed(error)
            !hasInstalled() -> State.Missing
            else -> State.Available(PatchBundle(patchesFile.absolutePath))
        }
    }.getOrElse { throwable ->
        State.Failed(throwable)
    }

    val patchBundle get() = (state as? State.Available)?.bundle

    /**
     * Manifest of the installed patches.jar. Read straight from the file instead of going through
     * [patchBundle] so name, version and patcher requirements stay visible when the patches
     * themselves cannot be loaded, which is exactly the case a patcher mismatch produces.
     */
    private val manifest by lazy {
        (patchBundle ?: patchesFile.takeIf { it.exists() }?.let { PatchBundle(it.absolutePath) })?.manifest
    }

    val version get() = manifest?.version
    val isNameOutOfDate get() = manifest?.name?.let { it != name } == true
    val error get() = (state as? State.Failed)?.throwable
    val displayTitle get() = displayName?.takeUnless { it.isBlank() } ?: name

    /**
     * The installed patches.jar, null while none is. It is also there for a source whose patches
     * fail to load, so those can still be saved before the repository behind them is gone.
     */
    val installedPatchesFile: File? by lazy { patchesFile.takeIf(File::exists) }

    /** Name [installedPatchesFile] is offered under when saved, the title and version as a .mpp. */
    val exportFileName: String
        get() = listOfNotNull(
            FilenameUtils.sanitize(displayTitle, keepScripts = true).ifEmpty { "patches" },
            version?.let(FilenameUtils::sanitize)?.takeIf { it.isNotEmpty() }
        ).joinToString("-") + ".$MPP_EXTENSION"

    /**
     * When the installed release came out, kept in [createdAt] by each update. A source whose
     * releases carry no date, as a local file, holds the time it was added there instead.
     */
    val releasedAt get() = createdAt ?: updatedAt

    /**
     * How the API is told an app is patched from this source, in the add-source format such as
     * `github=crimera/piko`. See [Extensions.patchSourceHeaders].
     */
    abstract val patchSourceEntry: String

    /** Patcher version this bundle was built for, null for bundles built before the attribute existed. */
    val requiredPatcherVersion get() = manifest?.patcherVersion

    /**
     * True when the bundle was built for a newer patcher than the one shipped in this manager.
     * Such bundles either fail to load outright or break during patching, so the manager has to
     * be updated first.
     */
    val requiresManagerUpdate get() = manifest?.requiresNewerPatcher() == true

    abstract fun copy(
        error: Throwable? = this.error,
        name: String = this.name,
        displayName: String? = this.displayName,
        createdAt: Long? = this.createdAt,
        updatedAt: Long? = this.updatedAt,
        enabled: Boolean = this.enabled
    ): PatchBundleSource

    protected fun hasInstalled() = patchesFile.exists()

    /**
     * Installs a new patches.jar by writing it to a staging file that replaces the installed one
     * only once it is complete, see [moveIntoPlace].
     *
     * [write] receives the staging file and is responsible for filling it. [publishedKey] is the
     * key the source declares, see [requireTrustedSigner].
     */
    protected suspend fun installPatchBundle(
        context: String,
        publishedKey: String? = null,
        write: suspend (staging: File) -> Unit
    ) {
        val staging = directory.resolve(STAGING_FILE_NAME)
        try {
            directory.mkdirs()
            runCatching { staging.setWritable(true, true) }
            runCatching { staging.delete() }
            write(staging)
            if (!moveIntoPlace(staging, context, publishedKey)) {
                throw IOException("$context could not replace the installed patch bundle")
            }
        } catch (t: Throwable) {
            runCatching { staging.setWritable(true, true) }
            runCatching { staging.delete() }
            throw t
        }
    }

    /**
     * Makes [file] the installed patches.jar once it passes every check, so a broken or untrusted
     * file never takes the place of a working bundle. Metadata is reloaded while downloads are
     * still running, and a reader must never observe the container half-written or writable -
     * Android 14+ rejects a writable dex container outright.
     *
     * @return False if [file] could not be moved, which leaves it where it was and writable again.
     */
    protected fun moveIntoPlace(file: File, context: String, publishedKey: String? = null): Boolean {
        directory.mkdirs()
        val signer = requireTrustedSigner(file, context, publishedKey)
        PatchBundle.requireDex(file)
        file.setReadOnly()
        // Replaces the installed bundle in a single step, so readers see either the old file or
        // the new one
        try {
            file.moveOver(patchesFile)
        } catch (e: IOException) {
            Log.w(LOG_TAG, "$context could not be moved into place", e)
            runCatching { file.setWritable(true, true) }
            return false
        }
        pinSigningKey(signer)
        return true
    }

    /**
     * Checks that [file] is a whole bundle signed by [signingKey], or by [publishedKey] while the
     * source has no key yet. A source with neither takes any bundle, signed nor not.
     *
     * @return The key [file] is signed with, to pin with [pinSigningKey] once it is installed.
     * @throws IOException If [file] is not a whole zip archive, which [context] names the source of.
     * @throws SecurityException If the signature does not match the content of [file].
     * @throws PatchBundleSignerChangedException If [file] is not signed by the expected key.
     */
    private fun requireTrustedSigner(file: File, context: String, publishedKey: String? = null): String? {
        // Also catches a page served in place of the bundle, and deletes what is not one
        file.requireCompleteZip(context)
        val signer = PatchBundleSignature.verify(file)
        // Read again rather than from signingKey, which a key trusted since then does not change
        val expected = readSigningKey() ?: publishedKey
        if (expected != null && signer != expected) throw PatchBundleSignerChangedException(signer)
        return signer
    }

    /** Pins [signer] as [signingKey], so later bundles must be signed by it too. */
    private fun pinSigningKey(signer: String?) {
        if (signer != null && signer != readSigningKey()) writeSigningKey(signer)
    }

    // A file left empty by a write cut short would read as no key, and any bundle would be taken
    private fun writeSigningKey(signer: String) = signingKeyFile.writeTextAtomically(signer)

    /** [signingKey] as it is now, which a key trusted since this source was loaded changes. */
    protected fun readSigningKey() =
        signingKeyFile.takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * Trusts [signer] from now on in place of [signingKey], after the user accepted it.
     * A null [signer] lets the source take unsigned bundles again.
     */
    fun trustSigningKey(signer: String?) {
        if (signer == null) signingKeyFile.delete() else writeSigningKey(signer)
    }

    sealed interface State {
        data object Missing : State
        data class Failed(val throwable: Throwable) : State
        data class Available(val bundle: PatchBundle) : State
    }

    companion object Extensions {
        private const val STAGING_FILE_NAME = "patches.jar.tmp"
        private const val SIGNING_KEY_FILE_NAME = "signing.key"
        val PatchBundleSource.isDefault inline get() = uid == 0

        /** Header the API counts web search requests by, per source the app is patched from. */
        const val PATCH_SOURCE_HEADER = "X-Morphe-Patch-Source"

        /** Installed version of each source of [PATCH_SOURCE_HEADER], in the same order. */
        const val PATCH_SOURCE_VERSION_HEADER = "X-Morphe-Patch-Source-Version"

        // The API reads no more entries than this, and refuses longer ones
        private const val MAX_PATCH_SOURCES = 3
        internal const val MAX_PATCH_SOURCE_ENTRY_LENGTH = 100
        private const val MAX_PATCH_SOURCE_VERSION_LENGTH = 40

        /** Headers naming [sources] and their versions, or null when there are none. */
        fun patchSourceHeaders(sources: List<PatchBundleSource>): PatchSourceHeaders? {
            val named = sources.distinctBy { it.patchSourceEntry }.take(MAX_PATCH_SOURCES)
            if (named.isEmpty()) return null
            return PatchSourceHeaders(
                sources = named.joinToString(",") { it.patchSourceEntry },
                versions = named.joinToString(",") { patchSourceVersion(it.version) }
            )
        }

        /** [version] as the API accepts it, "unknown" when there is none. */
        internal fun patchSourceVersion(version: String?): String =
            version.orEmpty().filter { (it.isLetterOrDigit() && it.code < 128) || it in ".+-" }
                .take(MAX_PATCH_SOURCE_VERSION_LENGTH).ifEmpty { "unknown" }

        /**
         * Entry of a source known only by its [name], as a bundle file is. Encoded the way the
         * add-source link encodes a name, and shortened to what the API accepts.
         */
        fun localPatchSourceEntry(name: String): String {
            val encoded = name.takeIf { it.isNotBlank() }
                ?.let { URLEncoder.encode(it.trim(), "UTF-8").replace("+", "%20") }
                ?: "unknown"
            return "local=$encoded".take(MAX_PATCH_SOURCE_ENTRY_LENGTH)
        }
        val PatchBundleSource.asRemoteOrNull inline get() = this as? RemotePatchBundle

        /**
         * True while the source is set to fetch pre-release builds. Only the two remote kinds
         * carry the flag, so anything else can never be on a pre-release branch.
         */
        val PatchBundleSource.usesPrerelease: Boolean
            get() = (this as? JsonPatchBundle)?.usePrerelease == true ||
                    (this as? APIPatchBundle)?.usePrerelease == true

        /** True for a source with a pre-release branch to switch to, see [usesPrerelease]. */
        val PatchBundleSource.hasPrereleaseChannel: Boolean
            get() = (this as? JsonPatchBundle)?.supportsPrerelease == true || this is APIPatchBundle

        /**
         * True while the source is skipped because reading it took the process down with it.
         * Distinct from every other failure in that nothing about the source itself is wrong
         * yet: it is held back until the file changes.
         */
        val PatchBundleSource.isHeldBack: Boolean get() = error is PatchBundleHeldBackException

        /** Classifies a [PatchBundleSource] into its user-visible type. */
        val PatchBundleSource.sourceType: BundleSourceType get() = when {
            isDefault -> BundleSourceType.PreInstalled
            this is RemotePatchBundle -> BundleSourceType.Remote
            else -> BundleSourceType.Local
        }

        /**
         * Resolved avatar URLs for a source in preference order. [primary] is the URL to try
         * first; [fallback] is what to load if the primary fails (or null when no second
         * candidate exists).
         */
        data class AvatarUrls(
            val primary: String?,
            val fallback: String?
        )

        /**
         * Pick the best avatar URLs for a source: the custom bundle avatar, then the picture of
         * the repository owner, which backs the bundle avatar up when there is one.
         */
        val PatchBundleSource.avatarUrls: AvatarUrls get() {
            val endpoint = (this as? RemotePatchBundle)?.endpoint
            val bundle = endpoint?.let(::bundleAvatarUrl)
            val owner = endpoint?.let(::ownerAvatarUrl)
            return AvatarUrls(primary = bundle ?: owner, fallback = owner.takeIf { bundle != null })
        }

        /**
         * Whether the source comes from Morphe itself, the preinstalled one or another repository
         * or pull request of the project, which all wear the logo rather than the owner's avatar.
         */
        val PatchBundleSource.isMorpheSource: Boolean get() =
            isDefault || (this as? RemotePatchBundle)
                ?.let { SourceUrl.parse(it.endpoint) }
                ?.takeIf { it.codeHost == CodeHost.GITHUB }
                ?.owner.equals(MORPHE_GITHUB_ORG, ignoreCase = true)

        /**
         * Whether the source only waits for its first download, as one added offline or imported on
         * mobile data the updates spare. With a [fetchError] the download was tried and failed.
         */
        fun PatchBundleSource.awaitsDownload(fetchError: Throwable?): Boolean =
            this is RemotePatchBundle && state is State.Missing && fetchError == null

        /**
         * The PNG named after the bundle JSON at [endpoint], next to it.
         * Returns null if the endpoint does not point to a JSON file.
         */
        fun bundleAvatarUrl(endpoint: String): String? {
            val path = endpoint.substringBefore('?').substringBefore('#')
            val extension = ".$JSON_EXTENSION"
            if (!path.endsWith(extension, ignoreCase = true)) return null
            // Keep the query and fragment, they can carry the credentials of a private host
            return path.dropLast(extension.length) + ".png" + endpoint.substring(path.length)
        }

        /**
         * Avatar of whoever owns the [CodeHost] repository [url] points at, also for a source
         * that is not added yet. Null for any other host.
         */
        fun ownerAvatarUrl(url: String): String? = SourceUrl.parse(url)?.ownerAvatarUrl
    }
}

/** User-visible classification of a [PatchBundleSource]. */
enum class BundleSourceType {
    PreInstalled,
    Remote,
    Local
}

/**
 * A bundle that is not signed by the key its source trusts. [signer] is the key it is signed
 * with, or null if it is not signed at all.
 */
class PatchBundleSignerChangedException(val signer: String?) :
    Exception("The patch bundle is not signed by the key its source trusts") {
    /** [signer] in the short form people compare, see [PatchBundleSignature.fingerprint]. */
    val signerFingerprint get() = signer?.let(PatchBundleSignature::fingerprint)
}
