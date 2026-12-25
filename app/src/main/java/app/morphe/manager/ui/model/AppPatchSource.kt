/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import androidx.compose.runtime.Immutable
import app.morphe.manager.patcher.patch.PatchInfo

/** One source with patches for an app, as the app's patches dialog has a tab for it. */
@Immutable
data class AppPatchSource(
    val uid: Int,
    val name: String,
    val patches: List<PatchInfo>
) {
    /** Patches written for the app rather than for any app. */
    val specificCount: Int = patches.count { !it.isUniversal }
}

/**
 * These sources in the order of their tabs, near the one expert mode lists them in: those the app
 * is [patchedFrom] first, then by how many patches each has for the app. Patches go by name.
 */
fun List<AppPatchSource>.inTabOrder(patchedFrom: Set<Int>): List<AppPatchSource> =
    map { source -> source.copy(patches = source.patches.sortedBy { it.name }) }
        .sortedWith(
            compareByDescending<AppPatchSource> { it.uid in patchedFrom }
                .thenByDescending { it.specificCount }
                .thenBy { it.name }
        )
