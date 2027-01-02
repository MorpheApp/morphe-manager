/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.content.pm.PackageInfo
import android.util.Log
import app.morphe.manager.data.platform.Filesystem
import app.morphe.manager.data.room.apps.installed.InstallType
import app.morphe.manager.data.room.apps.installed.InstalledApp
import app.morphe.manager.domain.apk.*
import app.morphe.manager.domain.bundles.*
import app.morphe.manager.domain.bundles.PatchBundleSource.Extensions.avatarUrls
import app.morphe.manager.domain.installer.HiddenMountCause
import app.morphe.manager.domain.installer.HiddenMountChecker
import app.morphe.manager.domain.installer.RootInstaller
import app.morphe.manager.domain.installer.updatedWith
import app.morphe.manager.domain.links.AppLinksManager
import app.morphe.manager.domain.links.AppLinksStatus
import app.morphe.manager.domain.manager.*
import app.morphe.manager.domain.repository.*
import app.morphe.manager.domain.repository.PatchBundleRepository.Companion.DEFAULT_SOURCE_UID
import app.morphe.manager.patcher.patch.BundleAppMetadata
import app.morphe.manager.patcher.patch.PatchBundleInfo
import app.morphe.manager.ui.model.*
import app.morphe.manager.ui.theme.AppCardColorDefaults
import app.morphe.manager.ui.theme.gradientColors
import app.morphe.manager.util.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.milliseconds

/** Keys whose evidence was added, removed, or replaced between two snapshots. */
internal fun <K, V> changedMapKeys(previous: Map<K, V>, current: Map<K, V>): Set<K> =
    (previous.keys + current.keys).filterTo(mutableSetOf()) { previous[it] != current[it] }

/**
 * The notes "What's new" reads for an install: the remote sources it was patched from, and the
 * [updates] they carry for it, if any.
 *
 * @param bundleUids The sources of the [updates] first, each group as the user keeps the sources.
 */
data class AppChangelog(
    val app: InstalledApp,
    val bundleUids: List<Int>,
    val updates: List<AppPatchUpdate>
) {
    /**
     * The notes as their page opens on them. A source with a pending update is read from the version
     * the app was patched with, any other from its current release.
     */
    val request: ChangelogRequest
        get() {
            val patchedWith = updates.associate { it.bundleUid to it.patchedWithVersion }
            return ChangelogRequest(
                sources = bundleUids.map { SourceNotes(it, sinceVersion = patchedWith[it]) },
                packageName = app.currentPackageName
            )
        }
}

/**
 * Combined home screen app state - emitted atomically so visible and hidden lists
 * are always in sync and never cause a transient empty-state flash.
 */
data class HomeAppState(
    val visible: List<HomeAppItem>,
    val hidden: List<HomeAppItem>,
    val categoryState: CategoryState,
    val categoryViewMode: HomeAppCategoryViewMode,
    val sourceGroups: List<HomeAppSourceGroup>
) {
    /** The card of that [id], a hidden one as well. */
    fun card(id: String): HomeAppItem? = find { it.id == id }

    /** The card of the app patched here as [packageName], which is not its id where patching renamed it. */
    fun installedCard(packageName: String): HomeAppItem? =
        find { it.installedApp?.currentPackageName == packageName }

    private fun find(matches: (HomeAppItem) -> Boolean) = visible.find(matches) ?: hidden.find(matches)
}

/**
 * Apps grouped by the enabled patch source that declares them. A package can appear in
 * multiple source groups when multiple sources declare compatible patches for it.
 *
 * The default (Morphe) source is treated specially: it can never be collapsed by the user
 * ([collapsible] is false and [isDefault] is true), so its group always stays open.
 *
 * @param cardOrder Ids of its cards as the user arranged them, empty where they did not. A card it
 *   does not name comes after those it does, and an id left of a card that is gone changes nothing.
 */
data class HomeAppSourceGroup(
    val uid: Int,
    val name: String,
    val packageNames: Set<String>,
    val cardOrder: List<String>,
    val collapsed: Boolean,
    val avatarUrl: String?,
    val fallbackAvatarUrl: String?
) {
    val isDefault: Boolean get() = uid == DEFAULT_SOURCE_UID
    val collapsible: Boolean get() = !isDefault
}

/** The preferences the cards themselves are built from: which are shown and in what order. */
internal data class HomePrefs(
    val hiddenPackages: Set<String>,
    val customOrder: List<String>,
    val sourceOrders: Map<Int, List<String>>,
    val sortMode: HomeAppSortMode
)

/**
 * The cards of one build, before the view preferences arrange them into a [HomeAppState].
 * Source groups come out expanded and are folded by what the user collapsed afterward.
 */
internal data class HomeCards(
    val visible: List<HomeAppItem>,
    val hidden: List<HomeAppItem>,
    val sourceGroups: List<HomeAppSourceGroup>
)

private data class HomeCategoryPrefs(
    val categoryState: CategoryState,
    val categoryViewMode: HomeAppCategoryViewMode,
    val expandedSourceGroups: Set<Int>
)

/**
 * The groups the home list sorts its cards into by source, in the order the user keeps the sources.
 * The sort mode arranges the cards within a group and never moves the group itself.
 *
 * @param enabledInfo The sources that are on.
 * @param appsBySource The apps each source brings, without those it is kept from.
 */
internal fun homeAppSourceGroups(
    enabledInfo: Map<Int, PatchBundleInfo.Global>,
    appsBySource: Map<Int, Set<String>>,
    sources: Map<Int, PatchBundleSource>,
    sortMode: HomeAppSortMode,
    sourceOrders: Map<Int, List<String>>
): List<HomeAppSourceGroup> {
    val sourceOrder = sources.keys.mapIndexed { index, uid -> uid to index }.toMap()
    return enabledInfo.values
        .sortedWith(
            compareBy(
                { sourceOrder[it.uid] ?: Int.MAX_VALUE },
                { it.uid }
            )
        )
        .mapNotNull { info ->
            // A source kept from an app does not list it, even while another source does
            val packageNames = appsBySource[info.uid].orEmpty()
            if (packageNames.isEmpty()) return@mapNotNull null

            val source = sources[info.uid]
            val avatarUrls = source?.avatarUrls
            HomeAppSourceGroup(
                uid = info.uid,
                name = source?.displayTitle?.takeUnless { it.isBlank() }
                    ?: info.name.takeUnless { it.isBlank() }
                    ?: "#${info.uid}",
                packageNames = packageNames,
                cardOrder = if (sortMode == HomeAppSortMode.MANUAL) sourceOrders[info.uid].orEmpty() else emptyList(),
                collapsed = false,
                avatarUrl = avatarUrls?.primary,
                fallbackAvatarUrl = avatarUrls?.fallback
            )
        }
}

/**
 * The home screen's app list: the cards built from the bundles, the records and the device,
 * the verdicts on tracked installs behind them, and the preferences arranging them.
 *
 * Owned by [HomeViewModel], which runs it in its own scope.
 */
class HomeApps(
    private val scope: CoroutineScope,
    private val patchBundleRepository: PatchBundleRepository,
    private val installedAppRepository: InstalledAppRepository,
    private val originalApkRepository: OriginalApkRepository,
    private val sourceMuteRepository: SourceMuteRepository,
    private val prefs: PreferencesManager,
    private val pm: PM,
    filesystem: Filesystem,
    private val homeAppButtonPrefs: HomeAppButtonPreferences,
    private val appDataResolver: AppDataResolver,
    versionCatalog: AppVersionCatalog,
    private val localApkSources: LocalApkSources,
    private val appLinksManager: AppLinksManager,
    private val rootInstaller: RootInstaller,
    private val hiddenMountChecker: HiddenMountChecker,
    private val appPatchUpdates: AppPatchUpdateChecker
) {
    /** Changes the user's own categories, whose items are the ids of the cards. */
    val categories = CategoryActions<String>(homeAppButtonPrefs.categories) { it }

    // Updates available for installed apps, one for each source that moved on since the app was
    // patched, null until the first check lands
    private val _appUpdatesAvailable = MutableStateFlow<Map<String, List<AppPatchUpdate>>?>(null)

    // Split in one pass, so the offered and the ignored updates always come from the same check
    private val patchUpdates: StateFlow<PatchUpdates?> = combine(
        _appUpdatesAvailable,
        homeAppButtonPrefs.ignoredPatchReleases
    ) { updates, ignoredReleases ->
        updates?.let { splitPatchUpdates(it, ignoredReleases) }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    /** Updates still offered for installed apps, null until the first check lands. */
    val appUpdatesAvailable: StateFlow<Map<String, List<AppPatchUpdate>>?> = patchUpdates
        .map { it?.offered }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** Updates the user turned down, each kept until its source brings a newer release. */
    val ignoredAppUpdates: StateFlow<Map<String, List<AppPatchUpdate>>> = patchUpdates
        .map { it?.ignored.orEmpty() }
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /**
     * What "What's new" reads for each install, keyed by its current package name. Only a remote
     * source has a changelog, and the ones carrying the app's pending updates lead the rest, both
     * in the order the user keeps the sources in.
     */
    val appChangelogs: StateFlow<Map<String, AppChangelog>> = combine(
        installedAppRepository.getAll(),
        installedAppRepository.patchedFromBundles,
        patchBundleRepository.sources,
        appUpdatesAvailable
    ) { apps, patchedFrom, sources, updates ->
        val remoteUids = sources.filterIsInstance<RemotePatchBundle>().map { it.uid }
        apps.mapNotNull { app ->
            val appUids = patchedFrom[app.currentPackageName].orEmpty()
            val uids = remoteUids.filter { it in appUids }.ifEmpty { return@mapNotNull null }
            val appUpdates = updates?.get(app.currentPackageName).orEmpty().filter { it.bundleUid in uids }
            val updatedUids = appUpdates.mapTo(HashSet()) { it.bundleUid }
            // The sort is stable, so each group stays as the user keeps the sources
            app.currentPackageName to AppChangelog(app, uids.sortedBy { it !in updatedUids }, appUpdates)
        }.toMap()
    }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /**
     * Apps the enabled sources have patches for that none of them brings to the home screen. Read
     * by the search, which offers to bring one back where it would otherwise find nothing.
     */
    val leftOutApps: StateFlow<List<LeftOutApp>> = combine(
        patchBundleRepository.enabledBundlesInfoFlow,
        patchBundleRepository.sources,
        sourceMuteRepository.mutedSources,
        installedAppRepository.getAll(),
        patchBundleRepository.appMetadata
    ) { enabledInfo, sources, keptFrom, installedApps, metadata ->
        val titles = sources.associate { it.uid to it.displayTitle }
        leftOutApps(
            enabledInfo = enabledInfo,
            keptFrom = keptFrom,
            // A tracked install keeps its card whatever the sources bring
            onHome = installedApps.mapTo(HashSet()) { it.originalPackageName }
        ) { packageName, sourceUids ->
            val appMetadata = metadata[packageName]
            LeftOutApp(
                packageName = packageName,
                displayName = appMetadata?.displayName ?: KnownApps.getAppName(packageName),
                gradientColors = appMetadata?.gradientColors ?: AppCardColorDefaults.defaultGradientColors,
                sourceUids = sourceUids,
                sourceTitles = sourceUids.mapNotNull(titles::get)
            )
        }
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Brings [app] to the home screen from every source that lists it, undoing what left it out. */
    fun bringLeftOutApp(app: LeftOutApp) {
        scope.launch {
            app.sourceUids.forEach { sourceMuteRepository.unmuteApps(it, listOf(app.packageName)) }
        }
    }

    // Ticker to force homeAppState recomputation after install/uninstall without changing DB state
    private val _appStateTicker = MutableStateFlow(0L)
    private val trackedAppInspectionSemaphore = Semaphore(4)

    /** What is known of a tracked app once its install has been looked into. */
    data class InspectedApp(
        val app: InstalledApp,
        val snapshot: TrackedAppSnapshot,
        val hasOriginalApk: Boolean,
        val appLinksStatus: AppLinksStatus?
    )

    private data class TrackedInspectionInputs(
        val apps: List<InstalledApp>,
        val originalEvidence: Map<String, String>,
        val bundleSignatures: Map<String, Set<String>>
    )

    // Verified tracked installs, keyed by the package the record currently occupies.
    // Resolved away from the home state so inspecting archives never holds the cards back.
    private val _trackedSnapshots = MutableStateFlow<Map<String, InspectedApp>>(emptyMap())

    /** What was found out about [app], null while that is still being read. */
    fun inspected(app: InstalledApp): InspectedApp? =
        _trackedSnapshots.value[app.currentPackageName]?.takeIf { it.app == app }

    // Counted per package, so invalidating one app never discards results already produced for
    // the others in the same pass
    private val trackedInspectionGenerations = ConcurrentHashMap<String, Long>()

    @Volatile
    private var activeTrackedApps: Map<String, InstalledApp> = emptyMap()

    /** What keeps the mounted patch from an app, by package name, only for the apps it is known of. */
    val hiddenMountCauses: StateFlow<Map<String, HiddenMountCause>>
        field = MutableStateFlow<Map<String, HiddenMountCause>>(emptyMap())

    private val hiddenMountTicker = MutableStateFlow(0L)

    // These signals rebuild the same cards, so they reach the home state as one source
    private val appStateSignal =
        combine(_appStateTicker, _trackedSnapshots, hiddenMountCauses) { _, snapshots, hiddenMounts ->
            snapshots to hiddenMounts.keys
        }

    // Package names worth reacting to, refreshed from the same flow that feeds the home cards
    @Volatile
    private var trackedPackageNames: Set<String> = emptySet()
    private val pendingPackageChanges = MutableStateFlow<Set<String>>(emptySet())

    private fun trackedCurrentPackages(observedPackages: Set<String>): Set<String> {
        val matches = activeTrackedApps.values.asSequence()
            .filter {
                it.currentPackageName in observedPackages ||
                        it.originalPackageName in observedPackages
            }
            .mapTo(mutableSetOf()) { it.currentPackageName }
        // The records may not be loaded yet, so an unmatched package is treated as its own key
        if (matches.isEmpty()) matches += observedPackages
        return matches
    }

    private fun markTrackedPackagesPending(
        observedPackages: Set<String>,
        invalidateCache: Boolean
    ) {
        if (observedPackages.isEmpty()) return
        val currentPackages = trackedCurrentPackages(observedPackages)
        currentPackages.forEach(::bumpTrackedInspection)
        if (invalidateCache) currentPackages.forEach(localApkSources::invalidate)
        _trackedSnapshots.update { snapshots -> snapshots - currentPackages }
    }

    /** Claims the next inspection for [packageName], so any result in flight for it is dropped. */
    private fun bumpTrackedInspection(packageName: String): Long =
        trackedInspectionGenerations.merge(packageName, 1L, Long::plus)!!

    private fun observePackageChanges() = scope.launch {
        pm.packageChanges.filter { it in trackedPackageNames }.collect { packageName ->
            // Stop presenting the previous verdict immediately, but keep the expensive refresh
            // debounced until the package manager finishes its add/remove/replace broadcast burst.
            markTrackedPackagesPending(setOf(packageName), invalidateCache = false)
            pendingPackageChanges.update { it + packageName }
        }
    }

    /**
     * Coalesces package broadcasts before rebuilding the home state.
     * A store updating apps in the background emits add, remove and replace in bursts, and every
     * one of them would otherwise re-inspect every tracked app.
     */
    private fun refreshPendingPackages() = scope.launch {
        pendingPackageChanges
            .filter { it.isNotEmpty() }
            .collectLatest { pending ->
                delay(PACKAGE_CHANGE_DEBOUNCE_MS.milliseconds)
                refreshPackages(pending)
                pendingPackageChanges.value = emptySet()
            }
    }

    /** Rechecks only tracked evidence when storage management removes a retained patched APK. */
    private fun observeSavedPatchedApkChanges() = scope.launch {
        installedAppRepository.savedPatchedApkChanges.collect(::refreshPackages)
    }

    private fun observeAppStateChanges() = scope.launch {
        installedAppRepository.appStateChanges.collect(::notifyAppStateChanged)
    }

    /** A mount swaps the APK behind a package without a broadcast, so it joins the package changes. */
    private fun observeMountChanges() = scope.launch {
        rootInstaller.mountChanges.collect { packageName ->
            // A cause found for the previous mount says nothing about the new one
            hiddenMountCauses.update { it - packageName }
            pendingPackageChanges.update { it + packageName }
        }
    }

    private fun observeHiddenMounts() = scope.launch {
        combine(installedAppRepository.getAll(), _appStateTicker, hiddenMountTicker) { apps, _, _ ->
            apps.filter { it.installType == InstallType.MOUNT }.map { it.currentPackageName }
        }.collectLatest { mountedApps ->
            val checked = try {
                hiddenMountChecker.check(mountedApps)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(LOG_TAG, "Failed to check for hidden mounts", e)
                return@collectLatest
            }
            hiddenMountCauses.update { it.updatedWith(checked, mountedApps) }
        }
    }

    /** Checks the mounted apps again, as what hides a mount changes outside Morphe and without a signal. */
    fun refreshHiddenMounts() = hiddenMountTicker.update { it + 1 }

    /** Drops what is known about [packageNames] and rebuilds the home state around them. */
    private fun refreshPackages(packageNames: Set<String>) {
        packageNames.forEach(appDataResolver::invalidate)
        markTrackedPackagesPending(packageNames, invalidateCache = true)
        _appStateTicker.update { it + 1 }
    }

    /**
     * Keeps [_trackedSnapshots] in step with the records and with anything that changed a package.
     *
     * Inspecting a record reads its archives, so it happens here rather than inside the home
     * state. Cards appear as soon as the bundles are known and adopt the verdict as it lands.
     */
    private fun observeTrackedApps() = scope.launch {
        val originalEvidence = originalApkRepository.getAll()
            .map { originals ->
                originals.associate { original ->
                    val file = File(original.filePath)
                    original.packageName to buildString {
                        append(original.version).append('|')
                        append(original.filePath).append('|')
                        append(file.length()).append(':').append(file.lastModified())
                    }
                }
            }
            .distinctUntilChanged()
        val bundleSignatures = patchBundleRepository.appMetadata
            .map { metadata ->
                metadata.mapValues { [_, appMetadata] -> appMetadata.signatures.orEmpty().toSet() }
            }
            .distinctUntilChanged()

        var previousOriginalEvidence: Map<String, String>? = null
        var previousBundleSignatures: Map<String, Set<String>>? = null

        combine(
            installedAppRepository.getAll(),
            _appStateTicker,
            originalEvidence,
            bundleSignatures
        ) { apps, _, originals, signatures ->
            TrackedInspectionInputs(apps, originals, signatures)
        }.collectLatest { inputs ->
            val appsByPackage = inputs.apps.associateBy { it.currentPackageName }
            activeTrackedApps = appsByPackage

            val changedEvidence = buildSet {
                previousOriginalEvidence?.let {
                    addAll(changedMapKeys(it, inputs.originalEvidence))
                }
                // A first bundle load refines the verdict, so the old one stays until the new lands
                previousBundleSignatures?.takeIf { it.isNotEmpty() }?.let {
                    addAll(changedMapKeys(it, inputs.bundleSignatures))
                }
            }
            previousOriginalEvidence = inputs.originalEvidence
            previousBundleSignatures = inputs.bundleSignatures
            markTrackedPackagesPending(changedEvidence, invalidateCache = true)

            // A changed or removed database record is pending until its matching result arrives;
            // never keep presenting a snapshot produced for the previous record.
            _trackedSnapshots.update { snapshots ->
                snapshots.filter { [packageName, entry] ->
                    appsByPackage[packageName] == entry.app
                }
            }

            trackedInspectionGenerations.keys.retainAll(appsByPackage.keys)

            withContext(Dispatchers.IO) {
                coroutineScope {
                    inputs.apps.map { installed ->
                        val generation = bumpTrackedInspection(installed.currentPackageName)
                        launch {
                            val [snapshot, appLinksStatus] = trackedAppInspectionSemaphore.withPermit {
                                val snapshot = localApkSources.trackedAppSnapshot(installed)
                                snapshot to snapshot.installedPackageInfo?.let { appLinksManager.getStatus(it.packageName) }
                            }
                            if (trackedInspectionGenerations[installed.currentPackageName] != generation ||
                                activeTrackedApps[installed.currentPackageName] != installed
                            ) return@launch

                            _trackedSnapshots.update { snapshots ->
                                snapshots + (installed.currentPackageName to InspectedApp(
                                    app = installed,
                                    snapshot = snapshot,
                                    hasOriginalApk = installed.originalPackageName in inputs.originalEvidence,
                                    appLinksStatus = appLinksStatus
                                ))
                            }
                        }
                    }.joinAll()
                }
            }
        }
    }

    // Track when at least one third-party source is enabled
    private val _homeCategoryPrefsFlow = combine(
        homeAppButtonPrefs.categories.state,
        homeAppButtonPrefs.categoryViewMode,
        homeAppButtonPrefs.expandedSourceGroups,
    ) { categoryState, categoryViewMode, expandedSourceGroups ->
        HomeCategoryPrefs(
            categoryState = categoryState,
            categoryViewMode = categoryViewMode,
            expandedSourceGroups = expandedSourceGroups
        )
    }

    private val _homePrefsFlow = combine(
        homeAppButtonPrefs.hiddenPackages,
        homeAppButtonPrefs.customOrder,
        homeAppButtonPrefs.sourceOrders,
        homeAppButtonPrefs.sortMode,
        ::HomePrefs
    )

    /**
     * The bundle state, the versions derived from it, the ones the user turned down and the
     * sources each app is kept from. A card is built against one reading of them, not against
     * several arriving a frame apart.
     */
    private data class HomeBundleState(
        val bundleState: PatchBundleRepository.BundleState,
        val compatibleVersions: Map<String, List<BundledAppTarget>>,
        val ignoredVersions: Map<String, String>,
        val keptFrom: Map<String, Set<Int>>,
        val patchedFrom: Map<String, Set<Int>>
    )

    private val _homeBundleStateFlow = combine(
        patchBundleRepository.bundleState,
        versionCatalog.compatibleVersions,
        homeAppButtonPrefs.ignoredVersions,
        sourceMuteRepository.mutedSources,
        installedAppRepository.patchedFromBundles,
        ::HomeBundleState
    )

    /** The supported version each app was told to stop offering, keyed by its original package. */
    val ignoredAppVersions: StateFlow<Map<String, String>> = homeAppButtonPrefs.ignoredVersions

    /** Answers the offer to move [packageName] up to [version], leaving later ones to be offered. */
    fun ignoreSupportedVersion(packageName: String, version: String) =
        homeAppButtonPrefs.ignoreVersion(packageName, version)

    /** Undoes [ignoreSupportedVersion], so whatever the sources support is offered again. */
    fun stopIgnoringSupportedVersion(packageName: String) =
        homeAppButtonPrefs.stopIgnoringVersion(packageName)

    /**
     * Stops offering [updates] for [packageName] on top of the ones turned down for it already,
     * leaving the next release of each source to be offered as usual.
     */
    fun ignorePatchUpdates(packageName: String, updates: List<AppPatchUpdate>) =
        appPatchUpdates.ignore(packageName, updates, ignored = ignoredAppUpdates.value[packageName].orEmpty())

    /** Undoes [ignorePatchUpdates], so every update waiting for [packageName] is offered again. */
    fun stopIgnoringPatchUpdate(packageName: String) = appPatchUpdates.stopIgnoring(packageName)

    private val homeCardCache = HomeCardCache(filesystem.homeCardCacheDir.resolve("cards.json"))

    // Read once, shown until the bundles load
    private val cachedHomeCards by lazy { homeCardCache.read() }
    private val cachedUpdateIds by lazy { cachedHomeCards?.idsWithUpdate().orEmpty() }

    // Serial writes, off the path to the screen
    private val homeCardCacheWrites = Dispatchers.IO.limitedParallelism(1)

    /** Everything the home cards are built from, read together. */
    private data class HomeInputs(
        val bundle: HomeBundleState,
        val prefs: HomePrefs,
        val installedApps: List<InstalledApp>,
        val updates: Map<String, List<AppPatchUpdate>>?,
        val trackedSnapshots: Map<String, InspectedApp>,
        val hiddenMounts: Set<String>
    )

    /**
    * Sorted list of visible and hidden home app items.
    *
    * Sort mode is persisted with the home app button preferences. Custom mode applies
    * the user's saved manual order and falls back to Morphe ordering when no saved order exists.
    * Hidden apps are excluded from [HomeCards.visible].
    */
    private val homeCards: Flow<HomeCards?> = combine(
        _homeBundleStateFlow,
        _homePrefsFlow,
        installedAppRepository.getAll().onEach { apps ->
            trackedPackageNames = apps.flatMapTo(mutableSetOf()) {
                listOf(it.currentPackageName, it.originalPackageName)
            }
            apps.forEach { app ->
                appDataResolver.invalidate(app.currentPackageName)
                if (app.originalPackageName != app.currentPackageName) {
                    appDataResolver.invalidate(app.originalPackageName)
                }
            }
        },
        appUpdatesAvailable,
        appStateSignal,
    ) { bundle, prefs, installedApps, updates, [trackedSnapshots, hiddenMounts] ->
        HomeInputs(bundle, prefs, installedApps, updates, trackedSnapshots, hiddenMounts)
    }
        // Inputs arriving mid-build are coalesced, only the newest one is built
        .conflate()
        .map(::buildHomeCards)
        .flowOn(Dispatchers.IO)

    /**
     * The cards arranged by the view preferences. Collapsing a group or switching the grouping
     * only runs this step, so the cards are not built again for it.
     */
    val homeAppState: StateFlow<HomeAppState?> = combine(
        homeCards,
        _homeCategoryPrefsFlow
    ) { cards, categoryPrefs -> cards?.arrangedBy(categoryPrefs) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    private fun HomeCards.arrangedBy(categoryPrefs: HomeCategoryPrefs) = HomeAppState(
        visible = visible,
        hidden = hidden,
        categoryState = categoryPrefs.categoryState,
        categoryViewMode = categoryPrefs.categoryViewMode,
        sourceGroups = sourceGroups.map { group ->
            group.copy(collapsed = group.collapsible && group.uid !in categoryPrefs.expandedSourceGroups)
        }
    )

    /**
     * What the enabled bundles say about each app, and what every bundle does. The cards are
     * rebuilt for every change to the apps and the preferences, while the bundles change far less
     * often, so this is only walked again when they do. Read by [buildHomeCards] alone, which
     * runs one build at a time.
     */
    private var homeMetadata: Pair<Map<Int, PatchBundleInfo.Global>, HomeMetadata>? = null

    /**
     * The cards of the last build by id. Read and replaced by [buildHomeCards] alone, like
     * [homeMetadata].
     */
    private var lastBuiltItems: Map<String, HomeAppItem> = emptyMap()

    private data class HomeMetadata(
        val enabled: Map<String, BundleAppMetadata>,
        /** See [BundleAppMetadata.displayNames], so records whose bundle is disabled keep a name. */
        val names: Map<String, String>
    )

    private fun homeMetadataFor(
        info: Map<Int, PatchBundleInfo.Global>,
        enabledInfo: Map<Int, PatchBundleInfo.Global>
    ): HomeMetadata {
        homeMetadata?.takeIf { it.first === info }?.let { return it.second }
        val enabled = BundleAppMetadata.buildFrom(enabledInfo)
        return HomeMetadata(
            enabled = enabled,
            names = BundleAppMetadata.displayNames(enabled, BundleAppMetadata.buildFrom(info))
        ).also { homeMetadata = info to it }
    }

    /** The home cards for [inputs], or the cached ones while the bundles load. */
    private suspend fun buildHomeCards(inputs: HomeInputs): HomeCards? {
        val [homeBundle, homePrefs, installedApps, updatesMap, trackedSnapshots, hiddenMounts] = inputs
        val [bundleState, compatibleVersions, ignoredVersions, keptFrom, patchedFrom] = homeBundle
        val ready = bundleState as? PatchBundleRepository.BundleState.Ready
            ?: return cachedHomeCards?.toCards(installedApps, homePrefs)

        val enabledInfo = ready.info.filter { [_, info] -> info.enabled }
        val [metadata, bundleNames] = homeMetadataFor(ready.info, enabledInfo)
        val appsBySource = enabledInfo.mapValues { [_, info] -> info.appsBrought(keptFrom) }
        val packages = appsBySource.values.flatMapTo(mutableSetOf()) { it }
        val sourceGroups = homeAppSourceGroups(
            enabledInfo = enabledInfo,
            appsBySource = appsBySource,
            sources = ready.sources,
            sortMode = homePrefs.sortMode,
            sourceOrders = homePrefs.sourceOrders
        )

        // One query for installed packages instead of one per card
        val installedPackages = pm.getInstalledPackages().mapTo(HashSet()) { it.packageName }

        suspend fun buildItem(slot: HomeAppSlot): HomeAppItem {
            val packageName = slot.packageName
            val installedApp = slot.installedApp
            val bundleMeta = metadata[packageName]
            val knownApp = KnownApps.fromPackage(packageName)
            val gradientColors = bundleMeta?.gradientColors ?: AppCardColorDefaults.defaultGradientColors
            // Package manager data only, saved APKs are left to inspection and on-screen icons
            val installedData = (installedApp?.currentPackageName ?: slot.id)
                .takeIf { it in installedPackages }
                ?.let { appDataResolver.resolveInstalled(it) }
            // The record's patch-time label first, it outlives the artifacts and the bundle
            val displayName = installedApp?.appLabel
                ?: installedData?.displayName
                ?: bundleNames[packageName]
                ?: KnownApps.getAppName(packageName)
            val trackedEntry = installedApp?.let { tracked ->
                trackedSnapshots[tracked.currentPackageName]?.takeIf { it.app == tracked }
            }
            val trackedSnapshot = trackedEntry?.snapshot
            val savedPatchedApk = trackedSnapshot?.savedPatchedApk
            val savedPackageInfo = trackedSnapshot?.savedPatchedApkInfo
            // Inspection resolves on its own, so a record without a snapshot has not been judged
            // yet and must not be presented as any of the resolved states
            val trackedPresentation = if (installedApp != null && trackedSnapshot != null) {
                trackedInstallPresentation(installedApp.installType, trackedSnapshot.patchState)
            } else {
                null
            }
            // An unjudged record is described the way the package manager sees it
            val isUninspectedInstall = installedApp != null &&
                    trackedSnapshot == null &&
                    installedApp.currentPackageName in installedPackages
            val isInstallStatePending = installedApp != null && trackedSnapshot == null
            val isInstalledOnDevice = trackedPresentation?.isPatched == true
            // Measured against its own build only, as the versions of another build of the
            // package say nothing about whether this one is behind
            val installedBuild = bundleMeta?.formFactors?.let { declared ->
                val apk = trackedSnapshot?.installedPackageInfo?.applicationInfo?.sourceDir?.let(::File)
                    ?: savedPatchedApk
                apk?.let { ApkFormFactorResolver.installedBuild(declared, it) }
            }
            // Until the first check lands, a card keeps the badge it was cached with
            val hasUpdate = installedApp != null && if (updatesMap != null) {
                installedApp.currentPackageName in updatesMap
            } else {
                slot.id in cachedUpdateIds
            }

            if (installedApp != null && trackedSnapshot != null && isInstalledOnDevice) {
                reconcileInstalledVersion(installedApp, trackedSnapshot.installedPackageInfo)
            }

            // Confirmed installs and replacements use the package actually on the device.
            // Unknown packages keep showing what Morphe retained rather than attributing the
            // record to whichever package currently owns the name.
            val packageInfo = displayedHomePackageInfo(
                trackedPresentation = trackedPresentation,
                installedPackageInfo = trackedSnapshot?.installedPackageInfo,
                savedPackageInfo = savedPackageInfo,
                // A record not judged yet shows its own version rather than the device's
                untrackedPackageInfo = installedData?.packageInfo.takeIf { installedApp == null }
            )

            return HomeAppItem(
                id = slot.id,
                packageName = packageName,
                displayName = displayName,
                gradientColors = gradientColors,
                installedApp = installedApp,
                packageInfo = packageInfo,
                version = packageInfo?.versionName ?: installedApp?.version.orEmpty(),
                isPinnedByDefault = knownApp != null,
                isInstalledOnDevice = (trackedPresentation?.showsInstalledPackage == true) ||
                        isUninspectedInstall ||
                        (installedApp == null && installedData != null),
                isDeleted = trackedPresentation?.isDeleted == true,
                isInstallStateNotPatched = trackedPresentation?.isNotPatched == true,
                isInstallStateUnknown = trackedPresentation?.isUnknown == true,
                isInstallStatePending = isInstallStatePending,
                isMountHidden = installedApp?.currentPackageName in hiddenMounts,
                savedApkFile = savedPatchedApk,
                hasUpdate = hasUpdate,
                // Keyed by the package the sources know: a clone shares that package with the
                // app it was copied from rather than carrying one of its own. Measured against
                // the sources the install was patched from, which a rebuild goes back to
                versionStatus = versionStatus(
                    installedVersion = packageInfo?.versionName ?: installedApp?.version,
                    supported = compatibleVersions[packageName].orEmpty().supportedFor(
                        build = installedBuild,
                        patchedFrom = installedApp?.let { patchedFrom[it.currentPackageName] }.orEmpty()
                    ),
                    ignoredVersion = ignoredVersions[packageName]
                ),
                patchCount = 0,
                isClone = slot.isClone,
                formFactors = bundleMeta?.formFactors.orEmpty(),
                installedFormFactor = installedBuild
            )
        }

        // Apps patched through "Other apps" and apps no source brings anymore are not in the
        // list, but still need cards so users can reinstall/uninstall/see updates
        val allSlots = homeAppSlots(packages, installedApps)

        val visibleSlots = allSlots.filter { it.id !in homePrefs.hiddenPackages }
        val hiddenSlots = allSlots.filter { it.id in homePrefs.hiddenPackages }

        // Fan out per-card resolution: buildItem is IO-bound and stalls at 400+ apps sequentially.
        val builtItems = coroutineScope {
            (visibleSlots + hiddenSlots)
                .map { slot -> async { buildItem(slot) } }
                .awaitAll()
        }.withNameSuffixes().reusingUnchanged()
        val visibleItems = builtItems.subList(0, visibleSlots.size)
        val hiddenItems = builtItems.subList(visibleSlots.size, builtItems.size)

        val visible = sortHomeAppItems(
            items = visibleItems,
            sortMode = homePrefs.sortMode,
            customOrder = homePrefs.customOrder
        )

        val hidden = sortHomeAppItems(
            items = hiddenItems,
            sortMode = homePrefs.sortMode,
            customOrder = homePrefs.customOrder
        )

        val cards = HomeCards(
            visible = visible,
            hidden = hidden,
            sourceGroups = sourceGroups
        )
        scope.launch(homeCardCacheWrites) { homeCardCache.write(cards) }
        return cards
    }

    /**
     * Hands back the previous instance of every card the build left unchanged. A card holds a
     * PackageInfo, so Compose tells cards apart by instance, and a fresh copy of an unchanged card
     * would draw it again.
     */
    private fun List<HomeAppItem>.reusingUnchanged(): List<HomeAppItem> {
        val previous = lastBuiltItems
        return map { item -> previous[item.id]?.takeIf { it == item } ?: item }
            .also { items -> lastBuiltItems = items.associateBy { it.id } }
    }

    /**
     * Aligns the recorded version with the running one after an in-place update.
     *
     * Only a confirmed tracked install may do this: reconciling against a package that merely
     * shares the name would rewrite the record to describe a build Morphe never produced.
     * Skipped for MOUNT (the package manager reports the stock APK) and SAVED (no live install).
     */
    private suspend fun reconcileInstalledVersion(app: InstalledApp, installedPackageInfo: PackageInfo?) {
        if (app.installType == InstallType.MOUNT || app.installType == InstallType.SAVED) return

        val liveVersion = installedPackageInfo?.versionName
        if (liveVersion.isNullOrBlank() || liveVersion == app.version) return

        installedAppRepository.updateInstalledVersion(app, liveVersion)
    }

    private fun sortHomeAppItems(
        items: List<HomeAppItem>,
        sortMode: HomeAppSortMode,
        customOrder: List<String>
    ): List<HomeAppItem> {
        // Cards of the same app share a name and a package, so the card id decides between them
        val morpheComparator = compareByDescending<HomeAppItem> { it.installedApp != null }
            .thenByDescending { it.isPinnedByDefault }
            .thenByDescending { it.hasBuild }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.displayName }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.id }

        return when (sortMode) {
            HomeAppSortMode.MANUAL -> {
                val defaultSorted = items.sortedWith(morpheComparator)
                if (customOrder.isEmpty()) {
                    defaultSorted
                } else {
                    val indexMap = customOrder.mapIndexed { index, id -> id to index }.toMap()
                    defaultSorted.sortedBy { indexMap[it.id] ?: Int.MAX_VALUE }
                }
            }
            HomeAppSortMode.RECOMMENDED -> items.sortedWith(morpheComparator)
            HomeAppSortMode.NAME_ASC -> items.sortedWith(
                compareBy<HomeAppItem, String>(String.CASE_INSENSITIVE_ORDER) { it.displayName }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.id }
            )
            HomeAppSortMode.NAME_DESC -> items.sortedWith(
                compareBy<HomeAppItem, String>(String.CASE_INSENSITIVE_ORDER) { it.displayName }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.id }
                    .reversed()
            )
            HomeAppSortMode.UPDATES_FIRST -> items.sortedWith(
                // Every card offering a rebuild, newer patches and a newer app version alike
                compareByDescending<HomeAppItem> { it.expectedStatus.offersRebuild }
                    .then(morpheComparator)
            )
            HomeAppSortMode.RECENTLY_PATCHED -> items.sortedWith(
                // Newest patch first; apps never patched sort last, in recommended order
                compareByDescending<HomeAppItem> { it.installedApp?.patchedAt ?: Long.MIN_VALUE }
                    .then(morpheComparator)
            )
        }
    }

    /**
     * Resets the swipe gesture hint after it has been shown.
     */
    fun markSwipeGestureHintShown() {
        showSwipeGestureHint.value = false
    }

    /** Triggers the swipe gesture hint animation on the first card. */
    fun triggerSwipeGestureHint() {
        showSwipeGestureHint.value = true
    }

    /**
     * Invalidates AppDataResolver cache for [packageNames] and forces homeAppState recomputation.
     * Call this after any install/uninstall operation that doesn't change the DB record.
     */
    fun notifyAppStateChanged(vararg packageNames: String) = refreshPackages(packageNames.toSet())

    /** Triggers the swipe gesture hint whenever a custom bundle is added. */
    val showSwipeGestureHint = MutableStateFlow(false)

    init {
        observePackageChanges()
        refreshPendingPackages()
        observeSavedPatchedApkChanges()
        observeAppStateChanges()
        observeMountChanges()
        observeHiddenMounts()
        observeTrackedApps()
        observeInstalledAppUpdates()
    }

    /** Rebuilds every card from scratch, after the sources were refreshed. */
    fun reload() {
        appDataResolver.invalidateAll()
        _appStateTicker.update { it + 1 }
    }

    fun saveAppOrder(packageNames: List<String>) {
        homeAppButtonPrefs.saveOrder(packageNames)
    }

    fun saveAppSourceOrder(sourceUid: Int, cardIds: List<String>) {
        homeAppButtonPrefs.saveSourceOrder(sourceUid, cardIds)
    }

    fun resetAppOrder() {
        homeAppButtonPrefs.resetOrder()
    }

    fun resetAppSourceOrder(sourceUid: Int) {
        homeAppButtonPrefs.resetSourceOrder(sourceUid)
    }

    fun saveAppSourceGroupOrder(sourceUids: List<Int>) {
        scope.launch {
            val visibleUids = sourceUids.distinct()
            val visibleUidSet = visibleUids.toSet()
            val currentUids = patchBundleRepository.awaitSnapshot().sources.map { it.uid }
            val mergedUids = visibleUids + currentUids.filter { it !in visibleUidSet }
            prefs.sourceBundleSortMode.update(SourceBundleSortMode.MANUAL.name)
            patchBundleRepository.reorderBundles(mergedUids)
        }
    }

    fun setAppSortMode(sortMode: HomeAppSortMode) {
        homeAppButtonPrefs.setSortMode(sortMode)
    }

    fun setAppCategoryViewMode(viewMode: HomeAppCategoryViewMode) {
        homeAppButtonPrefs.setCategoryViewMode(viewMode)
    }

    fun toggleAppSourceGroupCollapsed(sourceUid: Int) {
        homeAppButtonPrefs.toggleSourceGroupCollapsed(sourceUid)
    }

    /**
     * Hide an app from the home screen.
     */
    fun hideApp(packageName: String) {
        homeAppButtonPrefs.hide(packageName)
    }

    /**
     * Unhide an app on the home screen.
     */
    fun unhideApp(packageName: String) {
        homeAppButtonPrefs.unhide(packageName)
    }

    /**
     * Reactively checks installed apps for available bundle updates.
     * Triggered on initial load and after each completed bundle update.
     */
    private fun observeInstalledAppUpdates() {
        // Check on initial load and when sources or installed apps change
        scope.launch {
            combine(
                installedAppRepository.getAll(),
                patchBundleRepository.sources,
                patchBundleRepository.bundleUpdateProgress
            ) { installedApps, sources, progress ->
                // Only trigger after a completed update (Success/NoUpdates) or on initial load
                // (progress == null). Never trigger mid-update (None) to avoid checking against
                // incomplete bundle data.
                val updateCompleted = progress == null ||
                        progress.result == BundleUpdateResult.Success ||
                        progress.result == BundleUpdateResult.NoUpdates
                Triple(installedApps, sources, updateCompleted)
            }
                .filter { [installedApps, sources, updateCompleted] ->
                    installedApps.isNotEmpty() && sources.isNotEmpty() && updateCompleted
                }
                .conflate() // drop intermediate emissions, process only the latest
                .collect { [installedApps, _, _] ->
                    _appUpdatesAvailable.value = appPatchUpdates.check(installedApps)
                }
        }
    }
}
