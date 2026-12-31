/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.app.Application
import android.content.*
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.morphe.manager.R
import app.morphe.manager.data.platform.NetworkInfo
import app.morphe.manager.data.room.apps.installed.InstallType
import app.morphe.manager.data.room.apps.installed.InstalledApp
import app.morphe.manager.domain.apk.PM
import app.morphe.manager.domain.batch.BatchPatchCoordinator
import app.morphe.manager.domain.batch.BatchRunState
import app.morphe.manager.domain.batch.BatchTarget
import app.morphe.manager.domain.batch.SavedBatchQueue
import app.morphe.manager.domain.bundles.*
import app.morphe.manager.domain.installer.BatchUninstaller
import app.morphe.manager.domain.manager.*
import app.morphe.manager.domain.repository.*
import app.morphe.manager.domain.selection.appliedPatches
import app.morphe.manager.network.dto.AppUpdateCheck
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.notification.reportingFailure
import app.morphe.manager.patcher.patch.*
import app.morphe.manager.ui.model.*
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.util.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Bundle update status for snackbar display. */
enum class BundleUpdateStatus {
    Updating,   // Update in progress
    Success,    // Update completed successfully
    Incomplete, // Some of the sources could not be updated
    Offline,    // Could not run without internet
    Error       // Error occurred
}

/** What the patches screen of an app shows: its sources in the order of their tabs. */
class AppPatchesPreview(
    val sources: List<AppPatchSource>,
    /**
     * The package the app opens as on the device, patched or not, or null when it is not there or
     * has nothing to open. Lets the user see what the app already does before patching it.
     */
    val launchPackage: String?
)

/**
 * The home screen: its app list, the sources and their updates, and the patch flow its apps are
 * patched through, see [PatchFlow].
 *
 * @param scope Scope the parts of the screen run in too, closed along with the view model.
 * @param navigator Opens the screens the home screen leads to, and returns to it for what is asked
 *   for from outside the app.
 */
class HomeViewModel(
    scope: CoroutineScope,
    private val navigator: Navigator,
    /** The app list on the home screen. */
    val apps: HomeApps,
    /** The patch sources: adding, importing and changing them, and the dialogs that go with it. */
    val sources: HomeSources,
    /** The sources as their page lists them, with what their cards show. */
    val sourceList: HomeSourceList,
    /** Sets up a patching run for one app, and the dialogs it goes through. */
    val patchFlow: PatchFlow,
    app: Application,
    private val messages: UserMessages,
    val patchBundleRepository: PatchBundleRepository,
    private val installedAppRepository: InstalledAppRepository,
    private val managerUpdateRepository: ManagerUpdateRepository,
    val prefs: PreferencesManager,
    private val pm: PM,
    private val batchPatchCoordinator: BatchPatchCoordinator,
    versionCatalog: AppVersionCatalog,
    private val batchUninstaller: BatchUninstaller,
    networkInfo: NetworkInfo
) : ViewModel(scope) {
    private val availablePatches = patchBundleRepository.availablePatchCount
    val bundleUpdateProgress = patchBundleRepository.bundleUpdateProgress

    /** Whether a source download is held up by the device being offline. */
    val bundleDownloadWaiting: StateFlow<Boolean> = networkInfo
        .offlineWhile(bundleUpdateProgress.map { it?.phase == BundleUpdatePhase.Downloading })
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    private val contentResolver: ContentResolver = app.contentResolver

    /** Android 11 kills the app process after granting the "install apps" permission. */
    private val android11BugActive get() = Build.VERSION.SDK_INT == Build.VERSION_CODES.R && !pm.canInstallPackages()

    var updatedManagerVersion: String? by mutableStateOf(null)
        private set

    // Dialog visibility states
    var showAndroid11Dialog by mutableStateOf(false)

    /**
     * Opens a file another app handed over. Messengers rename what they pass on, so a patch source is
     * told by its contents; anything else shared goes on as an APK, and anything else opened is refused.
     */
    fun openIncomingFile(uri: Uri, shared: Boolean) {
        navigator.backHome()
        viewModelScope.launch {
            when {
                withContext(Dispatchers.IO) { uri.isPatchBundle(contentResolver) } -> {
                    dismissOpenDialogs()
                    sources.openMpp(uri)
                }
                shared -> handleExternalApkUri(uri)
                else -> messages.show(R.string.incoming_file_not_patch_source)
            }
        }
    }

    // Bundle update snackbar state
    var showBundleUpdateSnackbar by mutableStateOf(false)
    var snackbarStatus by mutableStateOf(BundleUpdateStatus.Updating)

    /** Pull-to-refresh state. */
    val isRefreshing: StateFlow<Boolean>
        field = MutableStateFlow(false)

    // Loading state for installed apps
    var installedAppsLoading by mutableStateOf(true)

    // Read by the patch flow and the check that lets it start, so the two never disagree
    private val loadedVersions = versionCatalog.loadedVersions

    // Convenience accessor - reads the current value synchronously for non-reactive call sites
    val compatibleVersions: Map<String, List<BundledAppTarget>> get() = loadedVersions.value.orEmpty()

    init {
        observeManagerUpdate()
        // As the sources are checked on launch, see PatchBundleRepository.updateCheck
        viewModelScope.launch {
            if (prefs.autoUpdates.get().checksOnLaunch) checkForManagerUpdates()
        }
        observeLoadingState()
        observeSnackbarState()
    }

    /**
     * Reactively updates [installedAppsLoading] based on bundle update progress and app list state.
     */
    private fun observeLoadingState() {
        viewModelScope.launch {
            combine(
                patchBundleRepository.bundleUpdateProgress,
                patchBundleRepository.sources,
                installedAppRepository.getAll(),
                availablePatches
            ) { progress, sources, installedApps, patchCount ->
                val isBundleUpdateInProgress =
                    progress?.result == BundleUpdateResult.None
                val hasEnabledSources = sources.any { it.enabled }
                // Guard: sources list is empty on the very first emission before the DB is read.
                // Treat that transient state as "still loading" so we never flash the empty-state
                // UI before the real bundle configuration is known.
                val sourcesInitialized = sources.isNotEmpty() || patchCount > 0
                // An update that ended without patches, offline on a first launch for one, brings
                // nothing more to wait for
                val updateEnded = progress?.result in setOf(
                    BundleUpdateResult.NoInternet,
                    BundleUpdateResult.Error,
                    BundleUpdateResult.UpdatesAvailable
                )
                // If no sources are enabled (and we know the DB has been read), there is nothing
                // to load - this is a valid terminal state, not a loading state.
                val hasLoadedData = sourcesInitialized &&
                        (!hasEnabledSources || installedApps.isNotEmpty() || patchCount > 0 || updateEnded)
                isBundleUpdateInProgress || !hasLoadedData
            }
                .distinctUntilChanged()
                .collect { loading ->
                    installedAppsLoading = loading
                }
        }
    }

    /**
     * Reactively maps bundle update progress to snackbar visibility and status.
     */
    private fun observeSnackbarState() {
        viewModelScope.launch {
            combine(patchBundleRepository.bundleUpdateProgress, isRefreshing, ::Pair).collect { [progress, refreshing] ->
                // A pull spins its own indicator while the check runs, so the alert only tells how it ended,
                // and a quiet check shows nothing until something is downloading.
                // Updates left to download stay on their own alert, which outlasts this one
                val checkingQuietly = progress?.quiet == true &&
                        progress.phase == BundleUpdatePhase.Checking
                val status = when (progress?.result) {
                    null -> null
                    BundleUpdateResult.UpdatesAvailable ->
                        BundleUpdateStatus.Incomplete.takeIf { progress.failed > 0 }
                    BundleUpdateResult.None ->
                        BundleUpdateStatus.Updating.takeUnless { refreshing || checkingQuietly }
                    BundleUpdateResult.Success,
                    BundleUpdateResult.NoUpdates ->
                        if (progress.failed > 0) BundleUpdateStatus.Incomplete else BundleUpdateStatus.Success
                    BundleUpdateResult.NoInternet -> BundleUpdateStatus.Offline
                    BundleUpdateResult.Error -> BundleUpdateStatus.Error
                }
                showBundleUpdateSnackbar = status != null
                status?.let { snackbarStatus = it }
            }
        }
    }

    /**
     * Triggers a manual refresh: updates bundles and checks for manager updates.
     * Guard against double-trigger if user swipes while refresh is in progress.
     */
    fun refresh() {
        if (isRefreshing.value) return
        // Reported by its own banner, so offline its timeout does not hold the indicator up
        checkForManagerUpdates()
        viewModelScope.launch {
            isRefreshing.value = true
            try {
                // Awaited, so the indicator spins for as long as the check runs and stands in for
                // its result when nothing was new
                patchBundleRepository.updateCheckAndAwait(reportUpToDate = false)
                delay(500.milliseconds)
            } finally {
                isRefreshing.value = false
            }
            apps.reload()
        }
    }

    /**
     * The batch queue, which outlives its screen: a deep link or shortcut returns to home while
     * it keeps patching, and home is then the only way back to it.
     */
    val batchRun: StateFlow<BatchRunState?> = batchPatchCoordinator.state

    /** The queue waiting to be started, which apps are added to from here. */
    val savedBatchQueue: StateFlow<SavedBatchQueue?> = batchPatchCoordinator.savedQueue

    /**
     * Every app whose card offers a rebuild, a newer app version as much as newer patches: the
     * queue fetches the newer APK itself where it may, and asks for one otherwise. Those already
     * queued are left to the queue's own alert.
     */
    val repatchableApps: StateFlow<List<HomeAppItem>> = combine(apps.homeAppState, savedBatchQueue) { state, saved ->
        val queued = saved?.targets.orEmpty().mapTo(HashSet()) { it.id }
        state?.visible.orEmpty().filter { it.status.offersRebuild && it.batchTarget().id !in queued }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * Opens the batch queue on [targets], or says why it cannot. A live queue keeps its own
     * selection, so it opens as it is and says so instead of swapping the apps.
     */
    fun openBatchQueue(targets: List<BatchTarget>) {
        if (!canStartPatching() || targets.isEmpty()) return
        if (batchPatchCoordinator.isRunning) messages.show(R.string.batch_patch_in_progress)
        navigator.open(Screen.BatchPatcher(targets))
    }

    /**
     * Opens the queue the home screen tells about. A run opens on its own apps, so the batch screen
     * keeps it instead of planning a new one. A queue left by an earlier process is only stored.
     */
    fun resumeBatchQueue() {
        val run = batchRun.value
        when {
            run != null -> navigator.open(Screen.BatchPatcher(run.targets))
            else -> savedBatchQueue.value?.let { openBatchQueue(it.targets) }
        }
    }

    /**
     * Adds [item] to the queue waiting on the home screen, saying how that went. A finished run is
     * left alone, as its patched APKs are only installed from its own screen.
     */
    fun addToBatchQueue(item: HomeAppItem) {
        if (!canStartPatching()) return
        val target = item.batchTarget()
        val run = batchRun.value
        when {
            run?.isActive == true -> messages.show(R.string.batch_patch_in_progress)
            run?.hasOutcome == true -> messages.show(R.string.batch_queue_finished_unseen)
            savedBatchQueue.value?.targets.orEmpty().any { it.id == target.id } ->
                messages.show(R.string.batch_queue_app_already_added, item.displayName)
            else -> {
                batchPatchCoordinator.enqueue(listOf(target), keep = true)
                messages.show(R.string.batch_queue_app_added, item.displayName)
            }
        }
    }

    /**
     * Mirrors the last check into [updatedManagerVersion] so the banner also appears when a
     * background check finds the release, and goes away once the channel has nothing newer.
     * A failed check is ignored rather than hiding a banner the user is already looking at.
     */
    private fun observeManagerUpdate() = viewModelScope.launch {
        managerUpdateRepository.lastCheck.collect { check ->
            when (check) {
                is AppUpdateCheck.Available -> updatedManagerVersion = check.asset.version
                AppUpdateCheck.UpToDate -> updatedManagerVersion = null
                AppUpdateCheck.Failed, null -> Unit
            }
        }
    }

    /**
     * Checks for a manager update. The repository only reports releases whose APK is already
     * downloadable, so the banner can never point at an asset that is still uploading.
     */
    fun checkForManagerUpdates() {
        viewModelScope.launch {
            messages.reportingFailure(R.string.failed_to_check_updates, "Failed to check for updates") {
                managerUpdateRepository.refresh()
            }
        }
    }

    /** Checks the sources and the manager for updates, when a notification asks for it. */
    fun checkForUpdates() {
        viewModelScope.launch { patchBundleRepository.updateCheck() }
        checkForManagerUpdates()
    }

    /** Opens the information of the app installed as [packageName], when a notification asks for it. */
    fun openAppInfo(packageName: String) {
        navigator.backHome()
        dismissOpenDialogs()
        navigator.open(Screen.InstalledAppInfo(packageName))
    }

    /**
     * Called when the app is opened via a deep link containing a source URL.
     * Shows a confirmation dialog instead of adding silently.
     */
    fun handleDeepLinkAddSource(source: HomeSources.DeepLinkSource) {
        navigator.backHome()
        dismissOpenDialogs()
        sources.offerDeepLinkSource(source)
    }

    /**
     * Closes every open dialog and sheet so what is asked for from outside the app is not stacked
     * behind one, and so the flow the user resumes afterward is rebuilt from the new set of sources.
     */
    private fun dismissOpenDialogs() {
        patchFlow.cancel()
        showAndroid11Dialog = false
        sources.dismissRenameBundle()
    }

    /**
     * Metadata for all apps across enabled bundles - display names, icon colors, signatures, etc.
     * Delegates to [PatchBundleRepository.appMetadata] as the single source of truth.
     */
    val bundleAppMetadataFlow: StateFlow<Map<String, BundleAppMetadata>> =
        patchBundleRepository.appMetadata

    /** What the sources call each app, see [PatchBundleRepository.appDisplayNames]. */
    val appDisplayNamesFlow: StateFlow<Map<String, String>> = patchBundleRepository.appDisplayNames

    private val patchSourcesState: StateFlow<Map<Int, PatchBundleSource>> =
        patchBundleRepository.sources
            .map { list -> list.associateBy { it.uid } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** Returns the [PatchBundleSource] with [uid], or null if it has not been loaded yet. */
    fun getPatchSource(uid: Int): PatchBundleSource? = patchSourcesState.value[uid]

    /**
     * What the patches screen of [item] lists: the patches every enabled source has for it. A card
     * without bundle metadata was patched via "Other apps" with universal patches, which no source
     * names the app for, so it shows what was actually applied instead of an empty list. Applied
     * names that reference bundles no longer available are dropped.
     */
    suspend fun patchesPreview(item: HomeAppItem): AppPatchesPreview = withContext(Dispatchers.Default) {
        val packageName = item.packageName
        // Waited for, as a card can show from the cache before the sources are read
        val snapshot = patchBundleRepository.awaitSnapshot()
        val applied = item.installedApp?.appliedPatches.orEmpty()
        val appliedOnly = item.installedApp != null && packageName !in snapshot.appMetadata
        val sources = snapshot.info.mapNotNull { [uid, info] ->
            if (!info.enabled && !appliedOnly) return@mapNotNull null
            val patches = info.forPackage(packageName, null).patches
                .filter { !appliedOnly || it.name in applied[uid].orEmpty() }
            if (patches.isEmpty()) null else AppPatchSource(uid, info.name, patches)
        }
        AppPatchesPreview(
            sources = sources.inTabOrder(patchedFrom = applied.keys),
            launchPackage = item.currentPackageName
                .takeIf { item.isInstalledOnDevice && pm.canLaunch(it) }
        )
    }

    fun openApp(packageName: String) = pm.launch(packageName)

    /** What installs the saved builds of [items] again, those with no record or no saved build left out. */
    fun reinstallRequests(items: List<HomeAppItem>): List<InstallQueueRequest> = items.mapNotNull { item ->
        val installed = item.installedApp ?: return@mapNotNull null
        val savedFile = item.savedApkFile ?: return@mapNotNull null
        InstallQueueRequest(
            file = savedFile,
            appName = item.displayName,
            originalPackageName = installed.originalPackageName,
            installedApp = installed,
            onPersistApp = { packageName, installType ->
                persistReinstalledApp(installed, packageName, installType)
            },
            onInstalled = apps::notifyAppStateChanged
        )
    }

    private suspend fun persistReinstalledApp(
        app: InstalledApp,
        packageName: String,
        installType: InstallType
    ): Boolean = withContext(Dispatchers.IO) {
        installedAppRepository.recordReinstall(app, packageName, installType)
        apps.notifyAppStateChanged(packageName, app.currentPackageName)
        true
    }

    /** Deletes the patched apps among [items], from the device and from Morphe. */
    fun deleteApps(items: Collection<HomeAppItem>) {
        viewModelScope.launch {
            batchUninstaller.delete(items.mapNotNull { it.installedApp }) { record ->
                apps.notifyAppStateChanged(record.currentPackageName, record.originalPackageName)
            }
        }
    }

    /**
     * Whether a patch flow has versions and patches to work with, saying what stands in the way
     * where it does not. Asked of the versions the flow reads, so it never starts between the
     * sources being read and the versions being worked out from them.
     */
    private fun sourcesLoaded(): Boolean {
        val reason = when {
            loadedVersions.value == null -> R.string.home_sources_are_loading
            patchBundleRepository.snapshot.value?.patchCount == 0 -> R.string.home_sources_no_patches
            else -> return true
        }
        messages.show(reason)
        return false
    }

    /** Whether a patch flow can start, saying or asking what stands in its way where it cannot. */
    private fun canStartPatching(): Boolean {
        if (!sourcesLoaded()) return false
        if (android11BugActive) {
            showAndroid11Dialog = true
            return false
        }
        return true
    }

    /** Opens the information of an installed app, even while the sources update, or patches one not installed yet. */
    fun handleAppClick(item: HomeAppItem) {
        val installedApp = item.installedApp
        when {
            installedApp != null -> navigator.open(Screen.InstalledAppInfo(installedApp.currentPackageName))
            else -> patchApp(item)
        }
    }

    /** Rebuilds the install [item] stands for, or patches the app where it has none. */
    fun patchApp(item: HomeAppItem) {
        val installedApp = item.installedApp
        when {
            installedApp != null -> repatch(installedApp)
            canStartPatching() -> patchFlow.showPatchDialog(item.packageName)
        }
    }

    /**
     * Rebuilds [app]. Its card can show from the cache before the sources are read, and a rebuild
     * started then would have no versions to offer.
     */
    fun repatch(app: InstalledApp) {
        if (canStartPatching()) patchFlow.repatch(app)
    }

    /** Starts patching an app the home screen does not list, under [title]. */
    fun startOtherAppsFlow(title: String) {
        if (sourcesLoaded()) patchFlow.startOtherAppsFlow(title)
    }

    /**
     * Called when an APK is shared to Morphe via the system share sheet.
     * Shows a message and returns early if expert mode is disabled.
     * Otherwise, waits until [installedAppsLoading] is false before handing it to the patch flow.
     */
    private suspend fun handleExternalApkUri(uri: Uri) {
        if (!prefs.useExpertMode.get()) {
            messages.show(R.string.home_external_apk_expert_mode_required)
            return
        }
        // Wait for patches to be ready, capped in case the sources never answer
        withTimeoutOrNull(30.seconds) {
            snapshotFlow { installedAppsLoading }.first { !it }
        }
        patchFlow.handleApkSelection(uri)
    }

    override fun onCleared() {
        // The system can destroy the ViewModel while a temporary APK is still held for a run
        patchFlow.close()
    }
}
