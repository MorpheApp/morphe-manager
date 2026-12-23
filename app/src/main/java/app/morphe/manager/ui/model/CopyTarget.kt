/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

/** Destination (package + bundle) for a copy-from-another-bundle operation. */
data class CopyTarget(
    val packageName: String,
    val bundleUid: Int,
    val appDisplayName: String
)
