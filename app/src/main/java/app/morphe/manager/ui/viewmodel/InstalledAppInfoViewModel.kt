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
import app.morphe.manager.domain.apk.InstalledPatchState
import app.morphe.manager.domain.apk.LocalApkSources
import app.morphe.manager.domain.apk.PM
import app.morphe.manager.domain.apk.canRemoveTrackedRecord
import app.morphe.manager.domain.apk.readableLabel
import app.morphe.manager.domain.bundles.AppVersionCatalog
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
import app.morphe.manager.domain.repository.PatchOptionsRepository
import app.morphe.manager.domain.selection.appliedPatches
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.patcher.patch.ApkFormFactorResolver
import app.morphe.manager.patcher.util.NativeLibs
import app.morphe.manager.ui.model.AppliedPatchBundleUi
import app.morphe.manager.ui.model.displayedPackageInfo
import app.morphe.manager.ui.model.patchEntries
import app.morphe.manager.ui.model.resolveAppliedBundleAttribution
import app.morphe.manager.ui.model.trackedInstallPresentation
import app.morphe.manager.util.*
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.FormFactor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class InstalledAppInfoViewModel(
    private val packageName: String,
    private val context: Application,
    private val messages: UserMessages,
    private val pm: PM,
    private val installedAppRepository: InstalledAppRepository,
    private val patchBundleRepository: PatchBundleRepository,
    private val rootInstaller: RootInstaller,
    private val installerManager: InstallerManager,
    private val originalApkRepository: OriginalApkRepository,
    private val optionsRepository: PatchOptionsRepository,
    private val applicationScope: AppCoroutineScope,
    private val localApkSources: LocalApkSources,
    private val appLinksManager: AppLinksManager,
    private val prefs: PreferencesManager,
    versionCatalog: AppVersionCatalog
) : ViewModel() {
    private val closeRequestChannel = Channel<Unit>(Channel.CONFLATED)

    /** Emits once the app is removed, record and all, which leaves its information nothing to show. */
    val closeRequests: Flow<Unit> = closeRequestChannel.receiveAsFlow()

    var installedApp: InstalledApp? by mutableStateOf(null)
        private set
    var appInfo: PackageInfo? by mutableStateOf(null)
        private set

    // The label of [appInfo], which loads the app's resources and so is read off the main thread
    private var deviceLabel: String? by mutableStateOf(null)

    /**
     * The app's name, resolved in the order its home card resolves it, so a record reads the same
     * in both places.
     */
    val appLabel: StateFlow<String> = combine(
        snapshotFlow { installedApp to deviceLabel },
        patchBundleRepository.appDisplayNames
    ) { (app, label), sourceNames -> resolveAppLabel(app, label, sourceNames) }.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        resolveAppLabel(null, null, patchBundleRepository.appDisplayNames.value)
    )

    private fun resolveAppLabel(app: InstalledApp?, deviceLabel: String?, sourceNames: Map<String, String>): String =
        app?.appLabel
            ?: deviceLabel
            ?: sourceNames[app?.originalPackageName ?: packageName]
            ?: KnownApps.getAppName(packageName)

    /** Size in bytes of the APK installed under the app's package, null while none is. */
    var installedApkSize: Long? by mutableStateOf(null)
        private set

    /** The ABIs the installed APK ships native libraries for, empty until read or when it ships none. */
    var installedApkAbis: List<String> by mutableStateOf(emptyList())
        private set
    private var installedApkAbisJob: Job? = null
    private var usableSavedApk: File? = null

    private val _installedFormFactor = MutableStateFlow<FormFactor?>(null)

    /** Build of the install where its sources declare more than one, see [ApkFormFactorResolver.installedBuild]. */
    val installedFormFactor: StateFlow<FormFactor?> = _installedFormFactor.asStateFlow()

    private val _appliedPatches = MutableStateFlow<PatchSelection?>(null)
    var appliedPatches: PatchSelection?
        get() = _appliedPatches.value
        set(value) { _appliedPatches.value = value }
    var isMounted by mutableStateOf(false)
        private set
    var isInstalledOnDevice by mutableStateOf(false)
        private set
    var hasSavedCopy by mutableStateOf(false)
        private set
    var hasOriginalApk by mutableStateOf(false)
        private set

    /** Whether a replaced mount can be put back from its root module, see [RootInstaller.restoreFromModule]. */
    var canRestoreFromModule by mutableStateOf(false)
        private set

    /** Web links of the installed app, null while nothing is installed under its package. */
    var appLinksStatus: AppLinksStatus? by mutableStateOf(null)
        private set

    /** Packages whose unverified links banner the user turned down. */
    val ignoredAppLinksPackages = prefs.ignoredAppLinksPackages.flow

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

    val mountsByDefault: Boolean
        get() = installerManager.mountsByDefault()

    init {
        viewModelScope.launch {
            // Use Flow to automatically update when app data changes in database
            installedAppRepository.getAsFlow(packageName).collect { app ->
                installedApp = app

                // Scoped to this emission and caught, so a failed check cancels its siblings and
                // leaves the next emission to try again instead of ending the collection
                if (app != null) try {
                    coroutineScope {
                        // Run all checks in parallel
                        val deferredOriginalApk = async { originalApkRepository.get(app.originalPackageName) != null }
                        val deferredSiblings = async { installedAppRepository.hasSiblingRecords(app) }
                        val deferredAppState = async { refreshAppState(app) }

                        // Wait for all to complete
                        hasOriginalApk = deferredOriginalApk.await()
                        deletesOriginalApk = hasOriginalApk && !deferredSiblings.await()
                        deferredAppState.await()
                        appliedPatches = app.appliedPatches
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Log.e(LOG_TAG, "Failed to read the state of ${app.currentPackageName}", e)
                }

                // Mark as loaded
                isLoading = false
            }
        }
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
                    // Covers both a package replaced under an open dialog and one whose identity
                    // cannot be established, so the message must not claim which of the two it is
                    messages.show(R.string.launch_app_unverified)
                    refreshAppState(app)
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
            InstallType.SAVED -> {
                viewModelScope.launch {
                    try {
                        if (localApkSources.trackedPatchState(app) != InstalledPatchState.Patched) {
                            messages.show(R.string.uninstall_app_unverified)
                            refreshAppState(app)
                            installedAppRepository.notifyAppStateChanged(app.currentPackageName)
                            return@launch
                        }
                        installerManager.uninstallPackage(app.currentPackageName, app.installType)
                        refreshCurrentAppState()
                        installedAppRepository.notifyAppStateChanged(app.currentPackageName)
                    } catch (_: UninstallCancelledException) {
                        // User dismissed dialog - do nothing
                    } catch (e: Exception) {
                        // Leaving the dialog cancels the wait, which is no failed uninstall
                        if (e is CancellationException) throw e
                        messages.show(R.string.uninstall_app_fail, e.simpleMessage())
                    }
                }
            }

            // No verification gate: unmounting only removes the bind mount and the module files,
            // so it never touches whichever package currently owns the name
            InstallType.MOUNT -> applicationScope.launch {
                // Detached from viewModelScope: dialog dismissal must not abort the cleanup. That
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
                closeRequestChannel.trySend(Unit)
            }
        }
    }

    /**
     * Remove app completely: database record, patched APK and the original APK it was built from.
     * Patch selection and options are preserved for future patching.
     */
    fun removeAppCompletely() = applicationScope.launch {
        // Detached from viewModelScope: dialog dismissal must not abort the cleanup
        val app = installedApp ?: return@launch
        // The archive is kept under the app's own package name and answers for every record of
        // it, so it only leaves along with the last record that could repatch from it
        val keepsOriginalApk = installedAppRepository.hasSiblingRecords(app)
        deleteRecordAndApk(app)

        withContext(Dispatchers.IO) {
            if (!keepsOriginalApk) {
                originalApkRepository.get(app.originalPackageName)?.let { originalApk ->
                    originalApkRepository.delete(originalApk)
                }
            }
        }

        withContext(Dispatchers.Main) {
            installedApp = null
            appInfo = null
            deviceLabel = null
            appliedPatches = null
            isInstalledOnDevice = false
            messages.show(R.string.saved_app_removed_toast)
            installedAppRepository.notifyAppStateChanged(app.currentPackageName)
            if (app.originalPackageName != app.currentPackageName) {
                installedAppRepository.notifyAppStateChanged(app.originalPackageName)
            }
            closeRequestChannel.trySend(Unit)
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

    /**
     * Records that the installer finished installing [installedPackageName] as [installType]. The
     * installer is shared, so an install of another app it still reports is not this record's.
     */
    fun onInstalled(installedPackageName: String, installType: InstallType) {
        val app = installedApp
        if (app != null &&
            installedPackageName != app.currentPackageName &&
            installedPackageName != app.originalPackageName
        ) return
        viewModelScope.launch {
            // A build only saved so far is installed the default way once it is
            updateInstallType(
                installedPackageName,
                installType.takeUnless { it == InstallType.SAVED } ?: InstallType.DEFAULT
            )
            installedAppRepository.notifyAppStateChanged(installedPackageName)
        }
    }

    suspend fun updateInstallType(packageName: String, newInstallType: InstallType) {
        val app = installedApp ?: return
        // Update in database
        withContext(Dispatchers.IO) {
            installedAppRepository.recordReinstall(app, packageName, newInstallType)
        }
        // Refresh app state to update UI
        refreshAppState(app.copy(installType = newInstallType, currentPackageName = packageName))
    }

    fun savedApkFile(): File? = usableSavedApk

    private suspend fun refreshAppState(app: InstalledApp) {
        val snapshot = localApkSources.trackedAppSnapshot(app)
        val installedInfo = snapshot.installedPackageInfo
        val installedApk = installedInfo?.applicationInfo?.sourceDir?.let(::File)
        installedApkSize = installedApk?.length()
        readInstalledApkAbis(installedApk)
        usableSavedApk = snapshot.savedPatchedApk
        _installedFormFactor.value = (installedApk ?: usableSavedApk)?.let { apk ->
            val declared = patchBundleRepository.appMetadata.value[app.originalPackageName]?.formFactors.orEmpty()
            ApkFormFactorResolver.installedBuild(declared, apk)
        }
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
        deviceLabel = appInfo?.let { info ->
            withContext(Dispatchers.IO) { info.readableLabel(context.packageManager) }
        }
        isAppDeleted = trackedPresentation.isDeleted
        isInstallStateNotPatched = trackedPresentation.isNotPatched
        isReplacedByPlayStore = isInstallStateNotPatched &&
                pm.getInstallerPackageName(app.currentPackageName) == PLAY_STORE_INSTALLER_PACKAGE
        isInstallStateUnknown = trackedPresentation.isUnknown
        // Asked only of a mount another version replaced, the one case it is restored for
        canRestoreFromModule = app.installType == InstallType.MOUNT && isInstallStateNotPatched &&
                rootInstaller.hasModuleCopies(app.currentPackageName)

        canRemoveRecord = canRemoveTrackedRecord(app.installType, trackedPatchState, hasSavedCopy)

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

    /** Manually refresh app state (e.g., after app installation/uninstallation) */
    fun refreshCurrentAppState() {
        val app = installedApp ?: return
        viewModelScope.launch {
            refreshAppState(app)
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
            versionCatalog.compatibleVersions,
            _appliedPatches,
            _installedFormFactor
        ) { app, versions, patches, build ->
            // Unknown until the applied patches load, so no banner offers a version meanwhile
            patches ?: return@combine null
            versions[app?.originalPackageName ?: packageName].orEmpty().supportedFor(build, patches.keys)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * UI model for each bundle that was used to patch the current app.
     * Combines applied patches, bundle metadata and stored bundle versions from DB.
     * Recomputed reactively when any input changes.
     */
    val appliedBundles: StateFlow<List<AppliedPatchBundleUi>> =
        combine(
            installedAppRepository.getAsFlow(packageName).filterNotNull(),
            patchBundleRepository.allBundlesInfoFlow,
            patchBundleRepository.sources,
            _appliedPatches
        ) { app, bundleInfo, sources, patches ->
            if (patches.isNullOrEmpty()) return@combine emptyList()

            patches.entries.mapNotNull { (bundleUid, bundlePatches) ->
                if (bundlePatches.isEmpty()) return@mapNotNull null
                val info = bundleInfo[bundleUid]
                val source = sources.firstOrNull { it.uid == bundleUid }
                val fallbackName = if (bundleUid == 0) {
                    context.getString(R.string.home_app_info_patches_name_default)
                } else {
                    context.getString(R.string.home_app_info_patches_source_removed)
                }
                val attribution = resolveAppliedBundleAttribution(
                    sourceTitle = source?.displayTitle,
                    bundleName = info?.name,
                    bundleVersion = info?.version,
                    recorded = app.selectionPayload?.bundles?.firstOrNull { it.bundleUid == bundleUid },
                    fallbackTitle = fallbackName
                )
                val title = attribution.title
                val version = attribution.version
                // Scoped to the app the patches were picked for, so keys match what was stored
                val patchInfos = info?.forPackage(app.originalPackageName, null)?.patches
                    ?.filter { it.name in bundlePatches }
                    ?.sortedBy { it.name }
                    ?: emptyList()
                val displayNames = patchInfos.associate { it.name to it.displayName }
                // Patches the source no longer has, listed under the names they were stored by
                val missingNames = bundlePatches.filterNot(displayNames::containsKey).sorted()
                AppliedPatchBundleUi(
                    uid = bundleUid,
                    title = title,
                    version = version,
                    // Options are stored under the selection key, which is suffixed on duplicate names
                    entries = patchEntries(
                        keys = patchInfos.map { it.name } + missingNames,
                        options = optionsRepository.getDisplayedOptions(app.originalPackageName, bundleUid),
                        displayName = displayNames::get,
                        dimmed = missingNames.toSet()::contains
                    )
                )
            }.sortedBy { it.title }
        }
            .flowOn(Dispatchers.IO)
            .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    /** Human-readable summary of applied bundles with versions for display in the dialog. */
    val bundlesUsedSummary: StateFlow<String> = appliedBundles
        .map { bundles ->
            bundles.joinToString("\n") { bundle ->
                val version = bundle.version?.takeIf { it.isNotBlank() }
                if (version != null) "${bundle.title} ($version)" else bundle.title
            }
        }
        .stateIn(viewModelScope, SharingStarted.Lazily, "")
}
