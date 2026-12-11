/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.morphe.manager.domain.bundles.PatchBundleSource
import app.morphe.manager.domain.repository.InstalledAppRepository
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.domain.repository.SourceMuteRepository
import app.morphe.manager.domain.repository.appsBrought
import app.morphe.manager.domain.repository.appsToKeepFrom
import app.morphe.manager.patcher.patch.BundleAppMetadata
import app.morphe.manager.patcher.patch.CompatiblePackage
import app.morphe.manager.patcher.patch.PatchInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import java.util.Locale

/** One app in the list of a source's apps. */
data class SourceApp(
    val packageName: String,
    val metadata: BundleAppMetadata?,
    /** How many of the source's patches the app gets, so the choice is not made on a name alone. */
    val patchCount: Int,
    /** Left out on arrival and not looked at yet. */
    val isNew: Boolean,
    /** Patched already, which keeps its home card whichever sources bring it. */
    val isPatched: Boolean
) {
    val label: String get() = metadata?.displayName ?: packageName
}

/**
 * A source's apps, as the list choosing which of them it brings shows them. Only there once what is
 * kept from the source is read, so nothing is ever counted as if nothing were left out.
 */
class SourceAppsState internal constructor(
    /** Whether the source itself is read, before which it has no apps to show. */
    val isSourceRead: Boolean,
    /** New apps first, then the ones brought when the list opened, then by name. */
    val apps: List<SourceApp>,
    /** The apps the source brings to the home screen, by the rule the home screen applies. */
    val brought: Set<String>,
    /** Whether the apps the source adds later come in on their own. */
    val bringsNewApps: Boolean
) {
    val hasNewApps: Boolean get() = apps.any { it.isNew }
    val listedApps: Set<String> get() = apps.mapTo(mutableSetOf()) { it.packageName }
}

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

/** One source in the list of what patches the selected apps. */
data class AppSource(
    val uid: Int,
    val source: PatchBundleSource?,
    /** How many of the selected apps the source is kept from. */
    val heldFrom: Int,
    /** How many of the selected apps the source has patches for. */
    val reaches: Int,
    /** How many patches the source has for the selected apps, one for several of them counted once. */
    val patchCount: Int,
    /** Whether universal patches are all the source has for the selected apps. */
    val universalOnly: Boolean
) {
    val title: String get() = source?.displayTitle ?: uid.toString()
}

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

/**
 * The apps and patches of each source, and which apps each source is offered to, as the dialogs
 * listing them read and change it.
 *
 * The dialogs often close the moment the answer is given, so the writes run here rather than in
 * them, where closing one would cut a list off half applied.
 */
class SourceAppsViewModel(
    private val sourceMuteRepository: SourceMuteRepository,
    private val patchBundleRepository: PatchBundleRepository,
    private val installedAppRepository: InstalledAppRepository
) : ViewModel() {
    /**
     * The apps of the source [uid], every source counted so a disabled one still lists what it
     * would bring once switched back on.
     */
    fun sourceApps(uid: Int): Flow<SourceAppsState> {
        // Taken once both the source and what is kept from it are read, and held for as long as the
        // list is, so an app ticked or unticked there keeps its place instead of jumping away
        var broughtAtOpen: Set<String>? = null
        val patchedApps = installedAppRepository.getAll()
            .map { apps -> apps.mapTo(mutableSetOf()) { it.originalPackageName } }
        return combine(
            patchBundleRepository.allBundlesInfoFlow.map { it[uid] },
            patchBundleRepository.allAppMetadata,
            sourceMuteRepository.mutedSources,
            sourceMuteRepository.unseenNewApps,
            patchedApps
        ) { info, appMetadata, keptFrom, unseenNewApps, patched ->
            val brought = info?.appsBrought(keptFrom).orEmpty()
            val atOpen = broughtAtOpen ?: brought.takeIf { info != null }?.also { broughtAtOpen = it }
            val newApps = unseenNewApps[uid].orEmpty()
            val patchCounts = info?.patchCountsByApp().orEmpty()
            val apps = info?.listedApps.orEmpty()
                .map { packageName ->
                    SourceApp(
                        packageName = packageName,
                        metadata = appMetadata[packageName],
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
                        { it.packageName !in atOpen.orEmpty() },
                        { it.label.lowercase(Locale.ROOT) }
                    )
                )
            SourceAppsState(
                isSourceRead = info != null,
                apps = apps,
                brought = brought,
                bringsNewApps = uid !in unseenNewApps
            )
        }.flowOn(Dispatchers.Default)
    }

    /**
     * The patches of the source [uid], read across every source rather than the enabled ones alone:
     * a disabled source is one the user is still deciding about, and what it holds is what that
     * decision is made on.
     */
    fun sourcePatches(uid: Int): Flow<SourcePatches> = patchBundleRepository.allBundlesInfoFlow
        .mapNotNull { it[uid]?.patches }
        .distinctUntilChanged()
        .map { patches ->
            val (universal, specific) = patches.sortedBy { it.displayName }.partition { it.isUniversal }
            val apps = specific
                .flatMap { it.compatiblePackages.orEmpty() }
                .filter { it.packageName != null }
                .distinctBy { it.packageName }
                .sortedBy { (it.displayName ?: it.packageName)?.lowercase(Locale.ROOT) }
            SourcePatches(
                count = patches.size,
                byApp = apps.map { app ->
                    AppPatches(app, specific.filter { patch -> patch.names(app.packageName.orEmpty()) })
                },
                universal = universal
            )
        }
        .flowOn(Dispatchers.Default)

    /** The enabled sources with anything for [apps], and how far each is offered to them. */
    fun appSources(apps: Set<String>): Flow<AppSourcesState> = combine(
        patchBundleRepository.enabledBundlesInfoFlow,
        patchBundleRepository.sources,
        sourceMuteRepository.mutedSources
    ) { bundleInfo, sources, keptFrom ->
        // A universal patch names no app, so the source carrying it reaches every one of them
        val coveredBy = apps.associateWith { packageName ->
            bundleInfo.entries.mapNotNullTo(mutableSetOf()) { (uid, info) ->
                uid.takeIf { info.patches.any { it.compatibleWith(packageName) } }
            }
        }
        val sourcesByUid = sources.associateBy { it.uid }
        // Read the other way round for the list, and named the way the source list names them
        val rows = bundleInfo.entries
            .mapNotNull { (uid, info) ->
                val patches = info.patches.filter { patch -> apps.any(patch::compatibleWith) }
                if (patches.isEmpty()) return@mapNotNull null
                val reached = apps.filter { uid in coveredBy[it].orEmpty() }
                AppSource(
                    uid = uid,
                    source = sourcesByUid[uid],
                    heldFrom = reached.count { uid in keptFrom[it].orEmpty() },
                    reaches = reached.size,
                    patchCount = patches.size,
                    universalOnly = patches.all { it.isUniversal }
                )
            }
            .sortedWith(compareBy({ it.universalOnly }, { it.title.lowercase(Locale.ROOT) }))
        AppSourcesState(rows, apps, coveredBy, keptFrom)
    }.flowOn(Dispatchers.Default)

    /** Offers [bundleUid] to every one of [packageNames] again, or keeps it from all of them. */
    fun setOffered(bundleUid: Int, packageNames: Collection<String>, offered: Boolean) {
        viewModelScope.launch {
            if (offered) sourceMuteRepository.unmuteApps(bundleUid, packageNames)
            else sourceMuteRepository.muteApps(bundleUid, packageNames)
        }
    }

    /** Whether the apps [bundleUid] adds later come in on their own, [listedApps] being those it has now. */
    fun setBringsNewApps(bundleUid: Int, bringsNewApps: Boolean, listedApps: Set<String>) {
        viewModelScope.launch { sourceMuteRepository.setBringsNewApps(bundleUid, bringsNewApps, listedApps) }
    }

    fun markNewAppsSeen(bundleUid: Int) {
        viewModelScope.launch { sourceMuteRepository.markNewAppsSeen(bundleUid) }
    }
}
