/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/ui/viewmodel/InstalledAppInfoViewModel.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.ui.viewmodel

import android.app.Application
import android.content.pm.PackageInfo
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.morphe.manager.R
import app.morphe.manager.data.room.apps.installed.InstallType
import app.morphe.manager.data.room.apps.installed.InstalledApp
import app.morphe.manager.data.room.apps.installed.reinstallsByMount
import app.morphe.manager.domain.apk.ApkFormFactorResolver
import app.morphe.manager.domain.apk.InstalledPatchState
import app.morphe.manager.domain.apk.LocalApkSources
import app.morphe.manager.domain.apk.PM
import app.morphe.manager.domain.apk.TrackedAppSnapshot
import app.morphe.manager.domain.apk.canRemoveTrackedRecord
import app.morphe.manager.domain.apk.readableLabel
import app.morphe.manager.domain.bundles.AppVersionCatalog
import app.morphe.manager.domain.bundles.BundledAppTarget
import app.morphe.manager.domain.bundles.supportedFor
import app.morphe.manager.domain.installer.InstallerManager
import app.morphe.manager.domain.installer.RootInstaller
import app.morphe.manager.domain.installer.UninstallCancelledException
import app.morphe.manager.domain.links.AppLinksManager
import app.morphe.manager.domain.links.AppLinksStatus
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.domain.repository.InstalledAppRepository
import app.morphe.manager.domain.repository.OriginalApkRepository
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.domain.selection.appliedPatches
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.patcher.util.NativeLibs
import app.morphe.manager.ui.model.InstallState
import app.morphe.manager.ui.model.appliedBundles
import app.morphe.manager.ui.model.displayedPackageInfo
import app.morphe.manager.ui.model.trackedInstallPresentation
import app.morphe.manager.util.*
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.FormFactor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * What is known of the app patched here that is installed as [packageName], and what can be done with it.
 *
 * @param homeApps Holds the app's home card, which answers for it until its state is read.
 * @param installer Installs and mounts the app. Shared by the pages of every app, so an install goes
 * on once the page is left, and its last result may be that of another app.
 */
class InstalledAppInfoViewModel(
    private val packageName: String,
    homeApps: HomeApps,
    private val installer: InstallViewModel,
    private val context: Application,
    private val messages: UserMessages,
    private val pm: PM,
    private val installedAppRepository: InstalledAppRepository,
    private val patchBundleRepository: PatchBundleRepository,
    private val rootInstaller: RootInstaller,
    private val installerManager: InstallerManager,
    private val originalApkRepository: OriginalApkRepository,
    private val applicationScope: AppCoroutineScope,
    private val localApkSources: LocalApkSources,
    private val appLinksManager: AppLinksManager,
    private val prefs: PreferencesManager,
    versionCatalog: AppVersionCatalog
) : ViewModel() {
    // Null where the page is opened ahead of the home screen, as by a notification
    private val homeCard = homeApps.homeAppState.value?.installedCard(packageName)

    var installedApp: InstalledApp? by mutableStateOf(homeCard?.installedApp)
        private set
    var appInfo: PackageInfo? by mutableStateOf(homeCard?.packageInfo)
        private set

    // The label of [appInfo], which loads the app's resources and so is read off the main thread
    private var deviceLabel: String? by mutableStateOf(homeCard?.displayName)

    /**
     * The app's name, resolved in the order its home card resolves it, so a record reads the same
     * in both places. Blank until the record is read, where there is no card to take it from.
     */
    val appLabel: StateFlow<String> = combine(
        snapshotFlow { installedApp?.let { it to deviceLabel } }.filterNotNull(),
        patchBundleRepository.appDisplayNames
    ) { [app, label], sourceNames ->
        app.appLabel
            ?: label
            ?: sourceNames[app.originalPackageName]
            ?: KnownApps.getAppName(app.originalPackageName)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, homeCard?.displayName.orEmpty())

    /** Size in bytes of the APK installed under the app's package, null while none is. */
    var installedApkSize: Long? by mutableStateOf(null)
        private set

    /** The ABIs the installed APK ships native libraries for, empty until read or when it ships none. */
    var installedApkAbis: List<String> by mutableStateOf(emptyList())
        private set
    private var installedApkAbisJob: Job? = null
    private var usableSavedApk: File? = null

    /** Build of the install where its sources declare more than one, see [ApkFormFactorResolver.installedBuild]. */
    val installedFormFactor: StateFlow<FormFactor?>
        field = MutableStateFlow(homeCard?.installedFormFactor)

    private var installedFormFactorJob: Job? = null

    /** The patches the app was built with, null until its state is read. */
    val appliedPatches: StateFlow<PatchSelection?>
        field = MutableStateFlow<PatchSelection?>(null)

    var isMounted by mutableStateOf(false)
        private set
    var isInstalledOnDevice by mutableStateOf(false)
        private set
    var hasSavedCopy by mutableStateOf(false)
        private set
    var hasOriginalApk by mutableStateOf(false)
        private set

    // Whether a replaced mount can be put back from its root module, see [RootInstaller.restoreFromModule]
    private var canRestoreFromModule by mutableStateOf(false)
    private val canRestoreFromSavedBuilds: Boolean get() = hasSavedCopy && hasOriginalApk

    /** Whether there is anything to put a mount another version replaced back from, see [restoreMount]. */
    val canRestoreMount: Boolean get() = canRestoreFromSavedBuilds || canRestoreFromModule

    /** Web links of the installed app, null while nothing is installed under its package. */
    var appLinksStatus: AppLinksStatus? by mutableStateOf(null)
        private set

    /** Packages whose unverified links banner the user turned down. */
    val ignoredAppLinksPackages = prefs.ignoredAppLinksPackages

    /**
     * Whether removing this record is what takes the original APK archive with it, which is not
     * the case while another record of the same app can still repatch from that archive.
     */
    var deletesOriginalApk by mutableStateOf(false)
        private set
    var isAppDeleted by mutableStateOf(false)
        private set
    var isInstallStateNotPatched by mutableStateOf(false)
        private set

    /** Whether the unpatched install that replaced the record came from Google Play. */
    var isReplacedByPlayStore by mutableStateOf(false)
        private set
    var isInstallStateUnknown by mutableStateOf(false)
        private set
    var canRemoveRecord by mutableStateOf(false)
        private set
    var isLoading by mutableStateOf(true)
        private set

    /** Whether the app is gone, record and all, which leaves its information nothing to show. */
    val isRemoved: Boolean get() = !isLoading && installedApp == null

    private val mountsByDefault: Boolean
        get() = installerManager.mountsByDefault()

    /** Whether installing the saved build would mount an app that was installed another way. */
    val installSwitchesToMount: Boolean
        get() = mountsByDefault && installedApp?.installType != InstallType.MOUNT

    private val earlierInstallState = installer.installState

    /** What an install from this page ran into, until it is answered. */
    val installConflict: InstallState.Conflict?
        get() = (installer.installState as? InstallState.Conflict).takeIf { it !== earlierInstallState }

    // Counts the changes to the install that its record does not tell
    private val stateChanges = MutableStateFlow(0)

    init {
        // The home screen has looked into most installs already, which lets their page slide in
        // filled while all of it is read again
        installedApp?.let(homeApps::inspected)?.let { inspected ->
            showInstall(inspected.app, inspected.snapshot)
            hasOriginalApk = inspected.hasOriginalApk
            appLinksStatus = inspected.appLinksStatus
            appliedPatches.value = inspected.app.appliedPatches
            isLoading = false
        }
        viewModelScope.launch {
            // Use Flow to automatically update when app data changes in database. Only the newest
            // state is read to its end, so one overtaken by a change never writes over it
            combine(installedAppRepository.getAsFlow(packageName), stateChanges) { app, _ -> app }.collectLatest { app ->
                installedApp = app

                // Scoped to this emission and caught, so a failed check cancels its siblings and
                // leaves the next emission to try again instead of ending the collection
                if (app != null) try {
                    coroutineScope {
                        // Run all checks in parallel
                        val deferredOriginalApk = async { originalApkRepository.get(app.originalPackageName) != null }
                        val deferredSiblings = async { installedAppRepository.hasSiblingRecords(app) }
                        val deferredAppState = async { readAppState(app) }

                        // Wait for all to complete
                        hasOriginalApk = deferredOriginalApk.await()
                        deletesOriginalApk = hasOriginalApk && !deferredSiblings.await()
                        deferredAppState.await()
                        appliedPatches.value = app.appliedPatches
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Log.e(LOG_TAG, "Failed to read the state of ${app.currentPackageName}", e)
                }

                // Mark as loaded
                isLoading = false
            }
        }
        observeInstaller()
        // Also what the installer has no result for, such as an uninstall whose install is then given up on
        viewModelScope.launch {
            pm.packageChanges.filter { it == packageName }.collect { refreshAppState() }
        }
    }

    /** Follows what the installer does from here on, also while another screen is open over the page. */
    private fun observeInstaller() {
        viewModelScope.launch {
            snapshotFlow { installer.installState }.drop(1).collect { state ->
                when (state) {
                    is InstallState.Installed -> refreshAppState()
                    is InstallState.Error -> messages.show(state.message)
                    else -> Unit
                }
            }
        }
        viewModelScope.launch {
            snapshotFlow { installer.mountOperation }.drop(1).filter { it == null }.collect { refreshAppState() }
        }
    }

    /**
     * Installs the saved patched build again. A mount build is always mounted, and any other one
     * where apps are mounted by default, see [installSwitchesToMount].
     */
    fun installSavedCopy() {
        val app = installedApp ?: return
        val savedApk = usableSavedApk ?: return
        val record: suspend (String, InstallType) -> Boolean = { installedPackageName, installType ->
            installedAppRepository.recordReinstall(app, installedPackageName, installType)
            installedAppRepository.notifyAppStateChanged(installedPackageName)
            true
        }
        if (app.reinstallsByMount(mountsByDefault)) {
            installer.installSavedMount(savedApk, app.currentPackageName, record)
        } else {
            installer.install(savedApk, app.originalPackageName, record)
        }
    }

    /**
     * Puts a mount another version replaced back, reinstalling the matching original first. The builds
     * Morphe saved come first, and the copies the root module keeps stand in where they are gone.
     */
    fun restoreMount() {
        val app = installedApp ?: return
        if (canRestoreFromSavedBuilds) installSavedCopy()
        else installer.restoreMountFromModule(app.currentPackageName, app.version)
    }

    fun launch() {
        val app = installedApp ?: return
        if (app.installType == InstallType.SAVED) {
            messages.show(R.string.saved_app_launch_unavailable)
        } else {
            viewModelScope.launch {
                if (localApkSources.trackedPatchState(app) == InstalledPatchState.Patched) {
                    pm.launch(app.currentPackageName)
                } else {
                    // Covers both a package replaced under an open page and one whose identity
                    // cannot be established, so the message must not claim which of the two it is
                    messages.show(R.string.launch_app_unverified)
                    refreshAppState()
                    installedAppRepository.notifyAppStateChanged(app.currentPackageName)
                }
            }
        }
    }

    fun uninstall() {
        val app = installedApp ?: return
        when (app.installType) {
            InstallType.DEFAULT,
            InstallType.PLAY_STORE,
            InstallType.ROOT,
            InstallType.ROOT_PLAY_STORE,
            InstallType.CUSTOM,
            InstallType.SHIZUKU,
            InstallType.SHIZUKU_PLAY_STORE,
            InstallType.DHIZUKU,
            InstallType.SAVED -> {
                viewModelScope.launch {
                    try {
                        if (localApkSources.trackedPatchState(app) != InstalledPatchState.Patched) {
                            messages.show(R.string.uninstall_app_unverified)
                            refreshAppState()
                            installedAppRepository.notifyAppStateChanged(app.currentPackageName)
                            return@launch
                        }
                        installerManager.uninstallPackage(app.currentPackageName, app.installType)
                        refreshAppState()
                        installedAppRepository.notifyAppStateChanged(app.currentPackageName)
                    } catch (_: UninstallCancelledException) {
                        // User dismissed dialog - do nothing
                    } catch (e: Exception) {
                        // Leaving the page cancels the wait, which is no failed uninstall
                        if (e is CancellationException) throw e
                        messages.show(R.string.uninstall_app_fail, e.simpleMessage())
                    }
                }
            }

            // No verification gate: unmounting only removes the bind mount and the module files,
            // so it never touches whichever package currently owns the name
            InstallType.MOUNT -> applicationScope.launch {
                // Detached from viewModelScope: leaving the page must not abort the cleanup. That
                // scope has no handler, so a failed root command is reported rather than thrown
                try {
                    rootInstaller.uninstall(app.currentPackageName)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    messages.show(R.string.uninstall_app_fail, e.simpleMessage())
                    return@launch
                }
                // Delete record and APK but preserve selection and options
                deleteRecordAndApk(app)
                installedAppRepository.notifyAppStateChanged(app.currentPackageName)
            }
        }
    }

    /**
     * Remove app completely: database record, patched APK and the original APK it was built from.
     * Patch selection and options are preserved for future patching.
     */
    fun removeAppCompletely() = applicationScope.launch {
        // Detached from viewModelScope: leaving the page must not abort the cleanup
        val app = installedApp ?: return@launch
        localApkSources.forget(app)

        withContext(Dispatchers.Main) {
            usableSavedApk = null
            messages.show(R.string.saved_app_removed_toast)
            installedAppRepository.notifyAppStateChanged(app.currentPackageName)
            if (app.originalPackageName != app.currentPackageName) {
                installedAppRepository.notifyAppStateChanged(app.originalPackageName)
            }
        }
    }

    /**
     * Delete database record and patched APK file.
     * Note: Patch selection and options are NOT deleted - they remain for future patching.
     */
    private suspend fun deleteRecordAndApk(app: InstalledApp) {
        // Removes the record together with every retained copy it owns
        installedAppRepository.delete(app)
        usableSavedApk = null
        hasSavedCopy = false
    }

    fun savedApkFile(): File? = usableSavedApk

    /** Has the state of the install read again, once it changed without its record. */
    private fun refreshAppState() = stateChanges.update { it + 1 }

    /** Shows what [snapshot] tells of the install of [app] and nothing more has to be read for. */
    private fun showInstall(app: InstalledApp, snapshot: TrackedAppSnapshot) {
        val installedInfo = snapshot.installedPackageInfo
        val installedApk = installedInfo?.applicationInfo?.sourceDir?.let(::File)
        installedApkSize = installedApk?.length()
        usableSavedApk = snapshot.savedPatchedApk
        hasSavedCopy = usableSavedApk != null
        val trackedPatchState = snapshot.patchState
        val trackedPresentation = trackedInstallPresentation(app.installType, trackedPatchState)

        // This flag authorizes actions against Morphe's tracked build, so a confirmed stock
        // replacement remains false even though its own metadata is safe to display.
        isInstalledOnDevice = installedInfo != null && trackedPresentation.isPatched
        appInfo = trackedPresentation.displayedPackageInfo(
            installedPackageInfo = installedInfo,
            savedPackageInfo = snapshot.savedPatchedApkInfo
        )
        isAppDeleted = trackedPresentation.isDeleted
        isInstallStateNotPatched = trackedPresentation.isNotPatched
        isInstallStateUnknown = trackedPresentation.isUnknown
        canRemoveRecord = canRemoveTrackedRecord(app.installType, trackedPatchState, hasSavedCopy)
        snapshot.mounted?.let { isMounted = it }
    }

    private suspend fun readAppState(app: InstalledApp) {
        val snapshot = localApkSources.trackedAppSnapshot(app)
        showInstall(app, snapshot)
        val installedInfo = snapshot.installedPackageInfo
        val installedApk = installedInfo?.applicationInfo?.sourceDir?.let(::File)
        readInstalledApkAbis(installedApk)
        readInstalledFormFactor(app, installedApk ?: usableSavedApk)
        deviceLabel = appInfo?.let { info ->
            withContext(Dispatchers.IO) { info.readableLabel(context.packageManager) }
        }
        isReplacedByPlayStore = isInstallStateNotPatched &&
                pm.getInstallerPackageName(app.currentPackageName) == PLAY_STORE_INSTALLER_PACKAGE
        // Asked only of a mount another version replaced, the one case it is restored for
        canRestoreFromModule = app.installType == InstallType.MOUNT && isInstallStateNotPatched &&
                rootInstaller.hasModuleCopies(app.currentPackageName)

        // Update mounted state, which a mount install already read for its patch state
        isMounted = snapshot.mounted
            ?: (rootInstaller.isDeviceRooted() && rootInstaller.isAppMounted(app.currentPackageName))

        appLinksStatus = installedInfo?.let { appLinksManager.getStatus(app.currentPackageName) }
    }

    // Listing the native libraries walks the whole APK, which for the largest apps would hold the
    // rest of the state back, so they are read on their own and the row comes in once they are
    private fun readInstalledApkAbis(apk: File?) {
        installedApkAbisJob?.cancel()
        installedApkAbisJob = viewModelScope.launch {
            installedApkAbis = apk?.let { withContext(Dispatchers.IO) { NativeLibs.abisOf(it) } }.orEmpty()
        }
    }

    // Needs the sources, which details opened from a notification can be ahead of, so it is read on
    // its own and holds nothing else back
    private fun readInstalledFormFactor(app: InstalledApp, apk: File?) {
        installedFormFactorJob?.cancel()
        installedFormFactorJob = viewModelScope.launch {
            installedFormFactor.value = apk?.let {
                val metadata = patchBundleRepository.awaitSnapshot().appMetadata[app.originalPackageName]
                ApkFormFactorResolver.installedBuild(metadata?.formFactors.orEmpty(), it)
            }
        }
    }

    /** Reads the link selection again, which only the system screen changes. */
    fun refreshAppLinks() {
        val app = installedApp ?: return
        if (appLinksStatus == null) return
        viewModelScope.launch { appLinksStatus = appLinksManager.getStatus(app.currentPackageName) }
    }

    /** Hides the unverified links banner of this app for good. The info row still reports them. */
    fun ignoreAppLinks() {
        val app = installedApp ?: return
        viewModelScope.launch {
            prefs.ignoredAppLinksPackages.update(prefs.ignoredAppLinksPackages.get() + app.currentPackageName)
        }
    }

    /** Count of all patches across all enabled bundles. */
    val availablePatches: StateFlow<Int> = patchBundleRepository.availablePatchCount

    /**
     * The newest version the sources this install was patched from support for its build, see
     * [supportedFor]. Keyed by the package the sources know it as, the original one for a renamed build.
     */
    val supportedVersion: StateFlow<AppTarget?> =
        combine(
            installedAppRepository.getAsFlow(packageName),
            versionCatalog.loadedVersions,
            appliedPatches,
            installedFormFactor,
            ::supportedVersionOf
        ).stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            supportedVersionOf(
                installedApp, versionCatalog.loadedVersions.value, appliedPatches.value, installedFormFactor.value
            )
        )

    private fun supportedVersionOf(
        app: InstalledApp?,
        versions: Map<String, List<BundledAppTarget>>?,
        patches: PatchSelection?,
        build: FormFactor?
    ): AppTarget? {
        // Unknown until the applied patches load, so no banner offers a version meanwhile
        patches ?: return null
        return versions?.get(app?.originalPackageName ?: packageName)?.supportedFor(build, patches.keys)
    }

    /** The sources the app was patched from with their versions, a line for each. Empty until read. */
    val bundlesUsedSummary: StateFlow<String> = combine(
        installedAppRepository.getAsFlow(packageName).filterNotNull(),
        patchBundleRepository.snapshot,
        ::summaryOfBundles
    )
        .flowOn(Dispatchers.Default)
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            installedApp?.let { summaryOfBundles(it, patchBundleRepository.snapshot.value) }.orEmpty()
        )

    private fun summaryOfBundles(app: InstalledApp, sources: PatchBundleRepository.SourcesSnapshot?): String =
        app.appliedBundles(sources, context.resources).joinToString("\n") { [_, bundle] ->
            if (bundle.version != null) "${bundle.title} (${bundle.version})" else bundle.title
        }
}
