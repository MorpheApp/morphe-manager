/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.patcher.patch.CompatiblePackage
import app.morphe.manager.patcher.patch.PatchInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.util.Locale

/** The patches a source has for one app, which a patch for several apps joins in the block of each. */
data class AppPatches(
    val app: CompatiblePackage,
    val patches: List<PatchInfo>
)

/** A source's patches, as the list of them shows them. */
class SourcePatches internal constructor(
    val count: Int,
    /** By app name, each block by patch name. */
    val byApp: List<AppPatches>,
    /** Those for every app, by name. */
    val universal: List<PatchInfo>
)

/** The patches of the source [uid], as the page listing them shows them. */
class SourcePatchesViewModel(uid: Int, patchBundleRepository: PatchBundleRepository) : ViewModel() {
    /**
     * Null until the source is read. It is read across every source rather than the enabled ones
     * alone: a disabled source is one the user is still deciding about, and what it holds is what
     * that decision is made on.
     */
    val patches: StateFlow<SourcePatches?> = patchBundleRepository.snapshot
        .filterNotNull()
        .map { it.info[uid]?.patches.orEmpty() }
        .distinctUntilChanged()
        .map(::sourcePatches)
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

/** [patches] by the app they patch, the universal ones apart. */
internal fun sourcePatches(patches: List<PatchInfo>): SourcePatches {
    val [universal, specific] = patches.sortedBy { it.displayName }.partition { it.isUniversal }
    val apps = specific
        .flatMap { it.compatiblePackages.orEmpty() }
        .filter { it.packageName != null }
        .distinctBy { it.packageName }
        .sortedBy { (it.displayName ?: it.packageName)?.lowercase(Locale.ROOT) }
    return SourcePatches(
        count = patches.size,
        byApp = apps.map { app ->
            AppPatches(app, specific.filter { patch -> patch.names(app.packageName.orEmpty()) })
        },
        universal = universal
    )
}
