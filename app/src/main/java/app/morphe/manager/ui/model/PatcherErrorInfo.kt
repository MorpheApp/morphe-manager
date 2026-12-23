/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import app.morphe.manager.patcher.patch.PatchSourceRef

/**
 * Snapshot of patched-app metadata shown in the error dialog.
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
