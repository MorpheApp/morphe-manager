/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.batch

import app.morphe.manager.domain.bundles.BundledAppTarget
import app.morphe.patcher.patch.compareVersions

/** What the automatic pass does with a queued app, and why it leaves behind one that cannot run. */
internal enum class AutoDownload {
    /** Fetches the recommended version. */
    FETCH,

    /** Nothing to fetch, or a choice the user made by hand, neither of which needs explaining. */
    SKIP,

    /** A downloaded APK could not be checked against the app's signature. */
    UNVERIFIABLE,

    /** The version to fetch is one the user turned down. */
    IGNORED_VERSION,

    /** A mount needs the stock app at the patched version, and the installed one is newer. */
    STOCK_NEWER,

    /** The patched app on the device is newer, and Android refuses an older build over it. */
    INSTALL_NEWER
}

/**
 * What the automatic pass does with [newest] for this app: fetches it where the app has no APK, one
 * behind it, or one past it that no patch accepts. Choices the user made by hand are left alone,
 * since a new APK resolves the app from scratch.
 *
 * @param patchedVersion The newest version among the installs the run rebuilds, see [replacedBy].
 * @param allowUnverifiable Whether the user opted into downloading APKs whose signature cannot be
 *   checked, see [app.morphe.manager.domain.manager.PreferencesManager.autoDownloadUnverifiableApkHelpers].
 */
internal fun BatchPatchItem.autoDownload(
    newest: BundledAppTarget?,
    canVerifySignature: Boolean,
    ignoredVersion: String? = null,
    patchedVersion: String? = null,
    allowUnverifiable: Boolean = false
): AutoDownload {
    if (selectionEdited || forceVersionMismatch) return AutoDownload.SKIP
    when (state) {
        BatchItemState.NEEDS_APK,
        BatchItemState.READY,
        BatchItemState.VERSION_MISMATCH,
        BatchItemState.UNVERIFIED_SIGNATURE -> Unit
        else -> return AutoDownload.SKIP
    }
    if (!canVerifySignature && !allowUnverifiable) return AutoDownload.UNVERIFIABLE
    if (ignoredVersion != null && newest?.target?.version == ignoredVersion) return AutoDownload.IGNORED_VERSION

    // Nothing names a version, so only an app without an APK has something to download
    val target = newest?.target
        ?: return if (state == BatchItemState.NEEDS_APK) AutoDownload.FETCH else AutoDownload.SKIP

    val source = source ?: return AutoDownload.FETCH
    val comparison = compareVersions(source.version, target.version)
    if (comparison < 0) return AutoDownload.FETCH
    // Going back a version is safe only where nothing installed has to follow
    if (comparison > 0) return when {
        state != BatchItemState.VERSION_MISMATCH -> AutoDownload.SKIP
        useMount -> AutoDownload.STOCK_NEWER
        compareVersions(patchedVersion, target.version) > 0 -> AutoDownload.INSTALL_NEWER
        else -> AutoDownload.FETCH
    }

    // READY already means some patch accepts the build code, so only a mismatch can be refused
    // over it while the version itself is the newest one
    if (state != BatchItemState.VERSION_MISMATCH) return AutoDownload.SKIP

    val versionCode = source.versionCode ?: return AutoDownload.SKIP
    return if (target.supports(target.version, versionCode)) AutoDownload.SKIP else AutoDownload.FETCH
}
