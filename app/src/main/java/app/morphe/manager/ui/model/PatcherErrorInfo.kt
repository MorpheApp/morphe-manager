/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import app.morphe.manager.domain.batch.BatchPatchItem
import app.morphe.manager.patcher.patch.PatchSourceRef

/**
 * What a run was made of, listed beside the error it or the install of its app failed with.
 */
data class PatcherErrorInfo(
    val appName: String,
    val packageName: String,
    val appVersion: String,
    val patchCount: Int,
    /** The patch the run failed on, null when it failed outside of one. */
    val failedPatch: String?,
    val bundles: List<PatchSourceRef>,
    /** Null where the setting the run used is no longer known, as in a batch run. */
    val stripsNativeLibs: Boolean?
)

/** What of patching an app has failed: the run, or the install of what it built. */
enum class PatcherFailure {
    PATCHING,
    INSTALL
}

/** What the run of a queued app was made of. */
fun BatchPatchItem.errorInfo() = PatcherErrorInfo(
    appName = appName,
    packageName = packageName,
    appVersion = version.orEmpty(),
    patchCount = patchCount,
    failedPatch = failedPatch,
    bundles = patchSources,
    stripsNativeLibs = null
)
