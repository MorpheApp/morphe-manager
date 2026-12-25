/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.selection

import androidx.compose.runtime.Immutable

/**
 * A (bundle + package) pair the user can copy from: its saved selection, or set [setUid] when one
 * is given. [applicableCount] is the count of source patches that survive intersection with the
 * target bundle's patch names.
 */
@Immutable
data class CopySelectionCandidate(
    val bundleUid: Int,
    val bundleName: String,
    val packageName: String,
    val packageDisplayName: String,
    val sourceCount: Int,
    val applicableCount: Int,
    val isSameSource: Boolean,
    val isSamePackage: Boolean,
    val setUid: Int? = null,
    val setName: String? = null
)
