/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.morphe.manager.domain.repository.InstalledAppRepository
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.domain.repository.SourceMuteRepository
import app.morphe.manager.domain.repository.appsBrought
import app.morphe.manager.patcher.patch.BundleAppMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.runningReduce
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale

/** One app in the list of a source's apps. */
data class SourceApp(
    val packageName: String,
    val metadata: BundleAppMetadata?,
    /** How many of the source's patches the app gets, so the choice is not made on a name alone. */
    val patchCount: Int,
    /** Left out on arrival and not looked at before the list opened. */
    val isNew: Boolean,
    /** Patched already, which keeps its home card whichever sources bring it. */
    val isPatched: Boolean
) {
    val label: String get() = metadata?.displayName ?: packageName
}

/** A source's apps, as the list choosing which of them it brings shows them. */
class SourceAppsState internal constructor(
    /** New apps first, then the ones brought when the list opened, then by name. */
    val apps: List<SourceApp>,
    /** The apps the source brings to the home screen, by the rule the home screen applies. */
    val brought: Set<String>,
    /** Whether the apps the source adds later come in on their own. */
    val bringsNewApps: Boolean
)

/** The apps of the source [uid] and which of them it brings, as the page listing them changes it. */
class SourceAppsViewModel(
    private val uid: Int,
    private val sourceMuteRepository: SourceMuteRepository,
    patchBundleRepository: PatchBundleRepository,
    installedAppRepository: InstalledAppRepository
) : ViewModel() {
    // An app counts as seen once it is listed, and stays marked for as long as the page is open
    private val newApps = sourceMuteRepository.unseenNewApps
        .map { it[uid].orEmpty() }
        .onEach { unseen -> if (unseen.isNotEmpty()) sourceMuteRepository.markNewAppsSeen(uid) }
        .runningReduce { seen, unseen -> seen + unseen }

    private val patchedApps = installedAppRepository.getAll()
        .map { apps -> apps.mapTo(mutableSetOf()) { it.originalPackageName } }

    // The apps brought as the page opened, so one ticked or unticked there keeps its place
    private var broughtAtOpen: Set<String>? = null

    /**
     * Null until both the source and what is kept from it are read, so nothing is ever counted as
     * if nothing were left out. Every source counts, so a disabled one still lists what it would
     * bring once switched back on.
     */
    val state: StateFlow<SourceAppsState?> = combine(
        patchBundleRepository.snapshot.filterNotNull(),
        sourceMuteRepository.mutedSources,
        sourceMuteRepository.unseenNewApps.map { uid !in it },
        newApps,
        patchedApps
    ) { sources, keptFrom, bringsNewApps, newApps, patched ->
        val info = sources.info[uid]
        val brought = info?.appsBrought(keptFrom).orEmpty()
        val atOpen = broughtAtOpen ?: brought.also { if (info != null) broughtAtOpen = it }
        val patchCounts = info?.patchCountsByApp().orEmpty()
        val apps = info?.listedApps.orEmpty()
            .map { packageName ->
                SourceApp(
                    packageName = packageName,
                    metadata = sources.allAppMetadata[packageName],
                    patchCount = patchCounts[packageName] ?: 0,
                    isNew = packageName in newApps,
                    isPatched = packageName in patched
                )
            }
            // New apps lead, as they are what the user came back for, then the brought ones,
            // which a source of hundreds of apps is usually opened again to change
            .sortedWith(
                compareBy(
                    { !it.isNew },
                    { it.packageName !in atOpen },
                    { it.label.lowercase(Locale.ROOT) }
                )
            )
        SourceAppsState(apps, brought, bringsNewApps)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Lazily, null)

    /** Brings [packageNames] to the home screen from the source, or leaves them out of it. */
    fun bring(packageNames: Collection<String>, brought: Boolean) {
        viewModelScope.launch { sourceMuteRepository.setOffered(uid, packageNames, offered = brought) }
    }

    /** Whether the apps the source adds later come in on their own. */
    fun setBringsNewApps(bringsNewApps: Boolean) {
        val listed = state.value?.apps?.mapTo(mutableSetOf()) { it.packageName } ?: return
        viewModelScope.launch { sourceMuteRepository.setBringsNewApps(uid, bringsNewApps, listed) }
    }
}
