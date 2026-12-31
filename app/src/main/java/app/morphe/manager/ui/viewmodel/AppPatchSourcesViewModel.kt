/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.morphe.manager.R
import app.morphe.manager.domain.bundles.PatchBundleSource
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.domain.repository.SourceMuteRepository
import app.morphe.manager.domain.repository.appsToKeepFrom
import app.morphe.manager.notification.UserMessages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale

/** One source in the list of what patches the selected apps. */
data class AppSource(
    val source: PatchBundleSource,
    /** How many of the selected apps the source is kept from. */
    val heldFrom: Int,
    /** How many of the selected apps the source has patches for. */
    val reaches: Int,
    /** How many patches the source has for the selected apps, one for several of them counted once. */
    val patchCount: Int,
    /** Whether universal patches are all the source has for the selected apps. */
    val universalOnly: Boolean
)

/** The sources that patch a set of apps, as the list asking which of them each app is offered shows them. */
class AppSourcesState internal constructor(
    /** Sources with patches of the apps' own first, then those of universal patches alone, each by name. */
    val rows: List<AppSource>,
    private val apps: Set<String>,
    private val coveredBy: Map<String, Set<Int>>,
    private val keptFrom: Map<String, Set<Int>>
) {
    /** The apps keeping [uid] from would change, see [appsToKeepFrom]. */
    fun appsToKeepFrom(uid: Int): Set<String> = appsToKeepFrom(uid, apps, coveredBy, keptFrom)
}

/** The sources [apps] are patched from, as the page listing them changes it. */
class AppPatchSourcesViewModel(
    private val apps: Set<String>,
    private val sourceMuteRepository: SourceMuteRepository,
    private val messages: UserMessages,
    patchBundleRepository: PatchBundleRepository
) : ViewModel() {
    /** The enabled sources with anything for [apps], and how far each is offered to them. Null until read. */
    val state: StateFlow<AppSourcesState?> = combine(
        patchBundleRepository.snapshot.filterNotNull(),
        sourceMuteRepository.mutedSources
    ) { sources, keptFrom ->
        // A universal patch names no app, so the source carrying it reaches every one of them
        val coveredBy = apps.associateWith { packageName ->
            sources.enabledInfo.entries.mapNotNullTo(mutableSetOf()) { [uid, info] ->
                uid.takeIf { info.patches.any { it.compatibleWith(packageName) } }
            }
        }
        val rows = sources.enabledSources
            .mapNotNull { source ->
                val patches = sources.enabledInfo.getValue(source.uid).patches
                    .filter { patch -> apps.any(patch::compatibleWith) }
                if (patches.isEmpty()) return@mapNotNull null
                val reached = apps.filter { source.uid in coveredBy[it].orEmpty() }
                AppSource(
                    source = source,
                    heldFrom = reached.count { source.uid in keptFrom[it].orEmpty() },
                    reaches = reached.size,
                    patchCount = patches.size,
                    universalOnly = patches.all { it.isUniversal }
                )
            }
            .sortedWith(compareBy({ it.universalOnly }, { it.source.displayTitle.lowercase(Locale.ROOT) }))
        AppSourcesState(rows, apps, coveredBy, keptFrom)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * Keeps [row]'s source from the apps once every one of them is offered it, and offers it to
     * them all until then, so one tap always has a result the row can show.
     */
    fun toggle(row: AppSource) {
        val uid = row.source.uid
        val isOffered = row.heldFrom == 0
        val changed = if (isOffered) state.value?.appsToKeepFrom(uid).orEmpty() else apps
        // Refusing to leave an app with nothing to patch from would otherwise read as a checkbox
        // that does nothing
        if (changed.isEmpty()) return messages.show(R.string.home_app_patch_sources_last)
        viewModelScope.launch { sourceMuteRepository.setOffered(uid, changed, offered = !isOffered) }
    }
}
