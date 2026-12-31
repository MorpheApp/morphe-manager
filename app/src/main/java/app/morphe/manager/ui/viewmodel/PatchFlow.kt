/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.morphe.manager.R
import app.morphe.manager.data.room.apps.installed.InstalledApp
import app.morphe.manager.data.room.apps.installed.trackingKey
import app.morphe.manager.domain.apk.*
import app.morphe.manager.domain.batch.BatchPatchCoordinator
import app.morphe.manager.domain.bundles.*
import app.morphe.manager.domain.installer.InstallerManager
import app.morphe.manager.domain.manager.*
import app.morphe.manager.domain.repository.*
import app.morphe.manager.domain.selection.PatchSelectionUtils.restrictTo
import app.morphe.manager.domain.selection.PatchSelectionUtils.sanitizeForPatcher
import app.morphe.manager.domain.selection.PickedConfiguration
import app.morphe.manager.domain.selection.RunPlan
import app.morphe.manager.domain.selection.RunPlanner
import app.morphe.manager.domain.selection.RunRequest
import app.morphe.manager.domain.selection.SavedPatchConfiguration
import app.morphe.manager.domain.selection.appliedPatches
import app.morphe.manager.domain.selection.configurationKey
import app.morphe.manager.domain.selection.patchDeclaresPackageName
import app.morphe.manager.domain.selection.pendingConfigurationKey
import app.morphe.manager.domain.selection.selectsRename
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.patcher.patch.*
import app.morphe.manager.patcher.patch.PatchBundleInfo.Extensions.otherBuildPatchesByUid
import app.morphe.manager.patcher.patch.PatchBundleInfo.Extensions.patchNamesByUid
import app.morphe.manager.patcher.patch.PatchBundleInfo.Extensions.patchesLeftOutByUid
import app.morphe.manager.patcher.runtime.PatcherProcesses
import app.morphe.manager.ui.model.*
import app.morphe.manager.ui.model.navigation.PatcherInput
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.util.*
import app.morphe.patcher.apk.SplitArchive
import app.morphe.patcher.patch.AppTarget
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.StateFlow

/** Free storage below which patching is warned against before it starts. */
const val LOW_DISK_SPACE_THRESHOLD_BYTES = 1_000_000_000L

/** * Dialog state for unsupported version warning. */
data class UnsupportedVersionDialogState(
    val packageName: String,
    val version: String,
    val versionCode: Long? = null,
    val recommendedVersion: AppTarget?,
    /** The versions offered instead, each under the source that names it. */
    val compatibleVersions: List<BundledAppTarget> = emptyList(),
    /** True if the selected version is marked as experimental in the patch bundle. */
    val isExperimental: Boolean = false
)

/** Dialog state for wrong package warning. */
data class WrongPackageDialogState(
    val expectedPackage: String,
    val actualPackage: String
)

/**
 * Dialog state for APK signature mismatch warning.
 * Shown when the selected APK's signing certificate does not match
 * the expected signatures declared in the patch bundle.
 *
 * @param expectedCertificates SHA-256 fingerprints the sources declare for the app.
 * @param apkCertificates SHA-256 fingerprints of the certificates the APK verifies with.
 */
data class InvalidSignatureDialogState(
    val packageName: String,
    val appName: String,
    val expectedCertificates: Set<String>,
    val apkCertificates: Set<String>,
) {
    /** No signature of the APK verifies at all, which points at a damaged file, not another signer. */
    val broken get() = apkCertificates.isEmpty()
}

/**
 * What the patch flow knows of the run it sets up, from the app it was started for to where an
 * APK of it can be had. Gone once the run starts or is given up, so nothing of one run carries
 * into the next.
 *
 * @param packageName The app being patched, null for one no source names.
 * @param repatchPackageName The tracked install the run rebuilds, or null when it produces a
 *   separate one. Patching an app that is already installed keeps that install, so a run has to
 *   say which of an app's installs it is aimed at before it can replace anything.
 * @param selectedVersion The version an APK is looked for at, the recommended one until another
 *   is picked. Sources share versions, so the pick names its source too, which answers for an
 *   APK of that version.
 * @param versionPicked Whether [selectedVersion] was picked by hand rather than preselected. Only
 *   a pick by hand narrows the run to the source it was made under.
 * @param bundleUid The source picked in simple mode before the APK, which the run patches from.
 * @param installedVersion The unpatched version the device has right now, which the version list
 *   marks even when [installedApk] is not offered as a source, and which is called out when it is
 *   past every version the patches target.
 * @param stockAppInstalled Whether a mount install would have the app itself to overlay, which a
 *   patched build under the same package name is not. Null until it is looked up.
 * @param downloadUrl Where the APK is downloaded from, the unfollowed search link until the
 *   redirect lands.
 */
data class PatchFlowSession(
    val packageName: String?,
    val appName: String,
    val repatchPackageName: String? = null,
    val recommendedVersion: AppTarget? = null,
    val compatibleVersions: List<BundledAppTarget> = emptyList(),
    val selectedVersion: BundledAppTarget? = null,
    val versionPicked: Boolean = false,
    val bundleUid: Int? = null,
    val savedApk: SavedApkInfo? = null,
    val installedApk: InstalledApkInfo? = null,
    val installedVersion: String? = null,
    val stockAppInstalled: Boolean? = null,
    val downloadUrl: String? = null,
    /** Sources the app is kept from, which the APK dialog says how to bring back. */
    val hiddenSources: Int = 0
) {
    /** The version an APK is looked for at. */
    val requestedVersion: String? get() = (selectedVersion?.target ?: recommendedVersion)?.version
}

/**
 * Sets up a run of the patcher for one app: finds the APK through the dialogs in [dialogs], checks
 * it, settles the patches, and opens the patcher on the run. Also opens the information on
 * an installed app, which a run can be started from.
 */
class PatchFlow(
    private val scope: CoroutineScope,
    private val navigator: Navigator,
    private val app: Application,
    private val messages: UserMessages,
    private val patchBundleRepository: PatchBundleRepository,
    private val sourceMuteRepository: SourceMuteRepository,
    private val savedConfiguration: SavedPatchConfiguration,
    private val prefs: PreferencesManager,
    private val installerManager: InstallerManager,
    private val batchPatchCoordinator: BatchPatchCoordinator,
    private val downloadUrlResolver: DownloadUrlResolver,
    private val localApkSources: LocalApkSources,
    private val apks: PatchFlowApks,
    private val compatibleVersions: StateFlow<Map<String, List<BundledAppTarget>>?>,
    expertModePanel: SelectionPanelController,
    private val patcherProcesses: PatcherProcesses,
    private val runPlanner: RunPlanner,
    downloadedApkFinder: DownloadedApkFinder
) : ApkDownloadHelperHost {
    /** The dialogs the flow has open, see [HomeDialog]. */
    val dialogs = HomeDialogStack()

    /** The run being set up, null while there is none. */
    var session by mutableStateOf<PatchFlowSession?>(null)
        private set

    /** The patches picked by hand for the run, while the expert dialog is open. */
    val expertMode = ExpertModeSelection(scope, expertModePanel)

    /** The APK the user went to the browser for, taken once it is saved as if it had been picked. */
    val downloadedApk = DownloadedApkLookup(downloadedApkFinder) { apk ->
        handleApkSelection(Uri.fromFile(apk.file))
    }

    /** True while a picked APK is loaded and checked in the background. */
    var processingApkSelection by mutableStateOf(false)
        private set

    var loadingInstalledApps by mutableStateOf(false)
        private set
    var installedAppsForPicker by mutableStateOf<List<InstalledAppPickerItem>>(emptyList())
        private set

    /** Patch mode of the run being set up, chosen before patching on a rooted device. */
    var usingMountInstall: Boolean = false
        private set

    // An APK waiting on a dialog to decide how its run goes on, which owns its file until then
    private var heldApp: SelectedApp? = null
    // Whether the run of the held APK reaches patches that declare other app versions
    private var heldAllowsIncompatible = false

    // The patching held back by a guard dialog until the user answers it
    private var pendingPatchAction: (suspend () -> Unit)? = null

    // The step the run is moving on with. The dialog that started it stays up until the next one
    // takes its place, so it is not answered twice in the meantime
    private var stepJob: Job? = null

    // The redirect being resolved, given up for the next one when the user comes back for another version
    private var downloadRedirectJob: Job? = null

    // The file picked last, with the icon and label read from it
    private var pickedApk by mutableStateOf<ApkLoadResult.Success?>(null)

    /** Icon read from the file picked for expert mode, for an app no source has one for yet. */
    val expertModeAppIcon: Drawable?
        get() = pickedApk
            ?.takeIf { it.app.file == (expertMode.app as? SelectedApp.Local)?.file }
            ?.icon

    // Counts the openings of the app information, so each one starts afresh
    private var appInfoOpenings = 0

    private val appMetadata get() = patchBundleRepository.appMetadata.value

    private suspend fun isExpertMode() = prefs.useExpertMode.get()

    fun openInstalledAppInfo(packageName: String) {
        dismissInstalledAppInfo()
        dialogs.open(HomeDialog.AppInfo(packageName, ++appInfoOpenings))
    }

    fun dismissInstalledAppInfo() {
        dialogs.closeAll { it is HomeDialog.AppInfo }
    }

    /**
     * Show patch dialog.
     *
     * Dialog logic:
     * - SHOW dialog when:
     *   1. New app (not installed yet) - shows download button, no saved APK button
     *   2. Expert mode - always show with all options
     *   3. Simple mode + no saved APK - shows download button, no saved APK button
     *   4. Simple mode + saved APK != recommended - shows all options
     *
     * - SKIP dialog and auto-use saved APK when:
     *   - Simple mode + saved APK == recommended version
     *
     * @param repatchedPackageName The tracked install to rebuild. Null starts an install of its
     *   own, which is how an app that is already patched gets a second, cloned copy.
     * @param patchedFrom The sources the rebuilt install was patched from, which settle the
     *   version suggested for it, see [targetsFor].
     */
    fun showPatchDialog(
        packageName: String,
        repatchedPackageName: String? = null,
        patchedFrom: Set<Int> = emptySet()
    ) {
        // A run still on its way to a dialog gives way, or it would go on in the session of this one
        stepJob?.cancel()
        session = sessionFor(packageName, repatchedPackageName, patchedFrom)
        // Started while the user picks the APK and patches, so patching does not wait for it
        patcherProcesses.startAhead()

        // Guard: if a source has an update left to download, show the outdated-patches
        // dialog before proceeding with the actual APK selection flow.
        guardPatching { showPatchDialogInternal(packageName) }
    }

    /** Rebuilds [app] from the app it was patched from, over the install it is tracked as. */
    fun repatch(app: InstalledApp) =
        showPatchDialog(app.originalPackageName, app.trackingKey, app.appliedPatches.keys)

    /**
     * What the run calls [packageName]: the name the sources give it, see
     * [PatchBundleRepository.appDisplayNames], or else the label of the file picked for it, which
     * is at hand before the sources are and names an app they do not.
     *
     * @param names The names the sources give, passed in by a caller that observes them.
     */
    fun appNameFor(
        packageName: String,
        names: Map<String, String> = patchBundleRepository.appDisplayNames.value
    ): String = names[packageName]
        ?: pickedApk?.takeIf { it.app.packageName == packageName }?.label
        ?: KnownApps.getAppName(packageName)

    /** Every version the sources cover for [packageName], none while they are being read. */
    private fun versionsOf(packageName: String) = compatibleVersions.value?.get(packageName).orEmpty()

    /** A fresh run for [packageName], seeded from the current bundle data. */
    private fun sessionFor(
        packageName: String,
        repatchedPackageName: String? = null,
        patchedFrom: Set<Int> = emptySet()
    ): PatchFlowSession {
        val versions = versionsOf(packageName)
        // A rebuild is suggested the version its home card names, out of every one shown
        val recommended = versions.targetsFor(build = null, patchedFrom).recommendedEntry()
        return PatchFlowSession(
            packageName = packageName,
            appName = appNameFor(packageName),
            repatchPackageName = repatchedPackageName,
            recommendedVersion = recommended?.target,
            compatibleVersions = versions,
            // The dialog shows it picked, so it answers for the APK as a pick by hand would
            selectedVersion = recommended
        )
    }

    /**
     * The source answering for [app]: the one picked in simple mode, or in expert mode the one the
     * version was picked under, once the APK turns out to be that version. Null leaves it to every
     * source.
     */
    private fun chosenBundleUidFor(app: SelectedApp): Int? {
        val current = session ?: return null
        current.bundleUid?.let { return it }
        // Simple mode offers no versions to pick from, so its recommended one stands for no choice
        if (!prefs.useExpertMode.getBlocking()) return null
        return current.selectedVersion?.takeIf { it.target.version == app.version }?.bundleUid
    }

    private suspend fun showPatchDialogInternal(packageName: String) {
        val savedInfo = withContext(Dispatchers.IO) {
            localApkSources.saved(packageName)
        }
        session = session?.copy(savedApk = savedInfo)

        // Check if every declared version is incompatible with the current device SDK
        val versions = versionsOf(packageName).offered()
        val allIncompatible = versions.isNotEmpty() && versions.none { it.installableOnDevice() }
        if (allIncompatible) {
            dialogs.advanceTo(HomeDialog.NoCompatibleVersions(packageName))
            return
        }

        // In simple mode: if multiple bundles cover this package, ask the user to pick one
        // before showing the APK selection dialog so the correct recommended version is used
        if (!isExpertMode() && session?.bundleUid == null) {
            val candidates = withContext(Dispatchers.IO) {
                patchBundleRepository.simpleSourceChoices(packageName)
            }
            if (candidates.size > 1) {
                dialogs.advanceTo(HomeDialog.SimpleBundleSelect(packageName, candidates))
                return
            }
        }

        continueApkSelectionFlow(packageName)
    }

    /**
     * Called when the user picks a source in the simple mode bundle selection. Before the APK is
     * known, the source settles the version to look for and the APK selection goes on with it;
     * after, the held APK is patched from it.
     */
    fun proceedWithSelectedBundle(dialog: HomeDialog.SimpleBundleSelect, bundleUid: Int, rememberChoice: Boolean = false) = moveOn {
        val packageName = dialog.packageName

        // Settles the question for good rather than for this run: the sources turned down here
        // stop being offered for this app, so the dialog has nothing left to ask next time.
        // Written before moving on, so the APK dialog already counts them as hidden
        if (rememberChoice) {
            val offeredUids = dialog.candidates.mapTo(mutableSetOf()) { [bundle, _] -> bundle.uid }
            withContext(Dispatchers.IO) {
                sourceMuteRepository.keepOnly(packageName, bundleUid, offeredUids)
            }
        }

        val app = heldApp
        if (app != null) {
            heldApp = null
            startPatchingWithApp(app, heldAllowsIncompatible, bundleUid)
            return@moveOn
        }

        // Update recommended version to the one the chosen bundle will be used at
        val bundleRecommended = versionsOf(packageName)
            .filter { it.bundleUid == bundleUid }
            .recommendedEntry()
        session = session?.let { current ->
            if (bundleRecommended == null) current.copy(bundleUid = bundleUid)
            else current.copy(
                bundleUid = bundleUid,
                recommendedVersion = bundleRecommended.target,
                selectedVersion = bundleRecommended
            )
        }

        continueApkSelectionFlow(packageName)
    }

    /**
     * Second half of the patch-dialog flow: runs after bundle selection (or immediately when
     * no bundle disambiguation is needed). Decides whether to auto-use the saved APK or to
     * open the APK availability dialog.
     */
    private suspend fun continueApkSelectionFlow(packageName: String) {
        // Load saved APK (Room + AppDataResolver) and installed app (PackageManager) in
        // parallel. The device is asked about in both modes, because the version list marks the
        // installed version even where the installed APK itself is not offered as a source
        val expertMode = isExpertMode()
        coroutineScope {
            val savedJob = if (session?.savedApk == null) {
                async(Dispatchers.IO) { localApkSources.saved(packageName) }
            } else null
            val installedJob = async(Dispatchers.IO) { localApkSources.installed(packageName) }
            val hiddenJob = async(Dispatchers.IO) { patchBundleRepository.hiddenSourceCount(packageName) }
            savedJob?.await()?.let { saved -> session = session?.copy(savedApk = saved) }
            applyInstalledAppSource(installedJob.await(), offersApk = expertMode)
            session = session?.copy(hiddenSources = hiddenJob.await())
        }

        val current = session ?: return
        val shouldAutoUseSaved = !expertMode &&
                current.savedApk?.isCopyOf(current.selectedVersion) == true

        if (shouldAutoUseSaved) {
            // Skip dialog and use saved APK directly
            handleSavedApkSelection()
        } else {
            // Show dialog
            dialogs.advanceTo(HomeDialog.ApkAvailability)
        }
    }

    /**
     * Stores the installed-app lookup, keeping the APK only when its version can be patched
     * so every caller offers the installed source under the same condition. [offersApk] is what
     * the flow itself allows: simple mode hides the button rather than the app behind it.
     */
    private fun applyInstalledAppSource(source: InstalledAppSource, offersApk: Boolean = true) {
        session = session?.let { current ->
            current.copy(
                stockAppInstalled = source.hasStockInstall,
                installedVersion = source.version,
                installedApk = source.apk
                    .takeIf { offersApk }
                    .patchableBy(current.compatibleVersions)
            )
        }
    }

    /** Picks [version] to look an APK up at. */
    fun selectVersion(version: BundledAppTarget) {
        session = session?.copy(selectedVersion = version, versionPicked = true)
    }

    /**
     * Handle selection of the currently installed APK from the APK availability dialog.
     * For single APKs: copies to a temp file. For split APKs: packs into a temp .apks archive.
     * The source is NOT saved to the original-APK repository.
     */
    fun handleInstalledApkSelection() {
        val current = session
        val installedInfo = current?.installedApk
        val packageName = current?.packageName

        if (installedInfo == null || packageName == null) {
            endRun()
            return
        }

        launchApkSelection(
            logMessage = "Failed to prepare installed APK",
            failureMessage = R.string.home_invalid_apk_io_error,
            prepare = { apks.copyInstalled(packageName, installedInfo) },
            // Skip signature check: the installed APK may already be patched with our key
            proceed = { processSelectedAppIgnoringSignature(it) }
        )
    }

    /**
     * Prepares the APK a source hands over off the main thread, with the selection showing as
     * busy meanwhile, and passes it to [proceed]. One that cannot be prepared ends the run, with
     * [failureMessage] unless [prepare] already told the user why.
     */
    private fun launchApkSelection(
        logMessage: String,
        @StringRes failureMessage: Int?,
        prepare: suspend () -> SelectedApp.Local?,
        proceed: suspend (SelectedApp.Local) -> Unit
    ) {
        scope.launch {
            processingApkSelection = true
            try {
                val selectedApp = withContext(Dispatchers.IO) {
                    try {
                        prepare()
                    } catch (e: Exception) {
                        Log.e(LOG_TAG, logMessage, e)
                        null
                    }
                }

                if (selectedApp != null) {
                    proceed(selectedApp)
                } else {
                    failureMessage?.let { messages.show(it) }
                    endRun()
                }
            } finally {
                processingApkSelection = false
            }
        }
    }

    /**
     * Handles a helper result where the user installed the target app outside Morphe.
     *
     * Reached in simple mode too, where the installed source is otherwise hidden: the helper is
     * opt-in and the hand-off was confirmed, so the app store is the whole point of the request.
     */
    private fun handleHelperInstalledAppSelection(packageName: String) {
        scope.launch {
            val pending = session?.packageName
            if (pending != null && pending != packageName) {
                // The helper answered about an app the user never asked to patch
                stopHelperHandoff(pending, R.string.home_apk_helper_wrong_package)
                return@launch
            }

            // A hand-off through an app store can outlive Morphe, so the flow is rebuilt from the
            // bundle data. Unknown packages are refused because without their compatible versions
            // there is nothing left to check the installed build against
            if (pending == null) {
                if (compatibleVersions.value?.containsKey(packageName) != true) {
                    messages.show(R.string.home_apk_helper_installed_unavailable)
                    endRun()
                    return@launch
                }
                session = sessionFor(packageName)
            }

            processingApkSelection = true
            val source = withContext(Dispatchers.IO) {
                localApkSources.installed(packageName)
            }
            applyInstalledAppSource(source)

            val installedInfo = session?.installedApk
            if (installedInfo == null) {
                // An app store hands out the newest build, which is regularly one no bundle covers
                stopHelperHandoff(
                    packageName,
                    if (source.apk == null) {
                        R.string.home_apk_helper_installed_unavailable
                    } else {
                        R.string.home_apk_helper_installed_incompatible
                    }
                )
                return@launch
            }

            // Continuing here would swallow the warning the availability dialog carries when the
            // certificate could not be read, so that case goes back to the user
            if (installedInfo.patchStateUnknown) {
                stopHelperHandoff(packageName)
                return@launch
            }

            handleInstalledApkSelection()
        }
    }

    /**
     * Ends a helper hand-off at the APK availability dialog, so the remaining sources stay one tap
     * away instead of the user landing back on the home screen with nothing to act on.
     */
    private suspend fun stopHelperHandoff(packageName: String, @StringRes message: Int? = null) {
        processingApkSelection = false
        message?.let { messages.show(it) }

        if (session?.savedApk == null) {
            val saved = withContext(Dispatchers.IO) { localApkSources.saved(packageName) }
            session = session?.copy(savedApk = saved)
        }
        dialogs.advanceTo(HomeDialog.ApkAvailability)
    }

    /**
     * Loads all user-installed apps and opens the picker dialog.
     * Called from the "Other apps" file-picker prompt when the user taps "Use installed app".
     */
    fun loadInstalledAppsForPicker() {
        if (loadingInstalledApps) return
        scope.launch {
            installedAppsForPicker = emptyList()
            loadingInstalledApps = true
            dialogs.open(HomeDialog.InstalledAppPicker)
            try {
                val items = try {
                    apks.installedApps()
                } catch (e: Exception) {
                    Log.e(LOG_TAG, "Failed to load installed apps for picker", e)
                    emptyList()
                }
                installedAppsForPicker = items
            } finally {
                loadingInstalledApps = false
            }
        }
    }

    /**
     * Handles selection of an app from the universal-patch installed-app picker.
     * Extracts the APK (or packs splits into an archive) and sends it through the patch flow.
     */
    fun handleInstalledAppPickerSelection(item: InstalledAppPickerItem) {
        session = session?.copy(appName = item.label)
        launchApkSelection(
            logMessage = "Failed to prepare APK from picker",
            failureMessage = R.string.home_invalid_apk_io_error,
            prepare = { apks.copyInstalled(item.packageName, item.info) },
            // The picker only offers unpatched installs - skip the file checks.
            // Version/versionCode check still runs via processSelectedApp.
            proceed = { processSelectedApp(it, skipFileChecks = true) }
        )
    }

    /**
     * Handle APK file selection.
     */
    fun handleApkSelection(uri: Uri?) {
        // Nothing picked leaves the run at the dialog the picker was opened from, if any is left
        if (uri == null) {
            if (!dialogs.hasRunDialog) endRun()
            return
        }
        scope.launch {
            processingApkSelection = true
            try {
                when (val result = apks.load(uri)) {
                    is ApkLoadResult.Success -> {
                        pickedApk = result
                        // A run for any app is named by the section it started from until the file
                        // says which app it is, as the installed app picker names it by its label
                        session = session?.let { current ->
                            if (current.packageName == null) {
                                current.copy(appName = appNameFor(result.app.packageName))
                            } else current
                        }
                        // Picked in place of the one held for a warning, which it takes the run over from
                        heldApp?.discard()
                        heldApp = null
                        processSelectedApp(result.app, apkCertificates = result.certificates)
                    }
                    is ApkLoadResult.Unreadable -> messages.show(R.string.home_invalid_apk_unreadable)
                    is ApkLoadResult.NotAnApk -> messages.show(R.string.home_invalid_apk_not_an_apk)
                    is ApkLoadResult.AlreadyPatched -> messages.show(R.string.home_invalid_apk_already_patched)
                    is ApkLoadResult.IoError -> messages.show(R.string.home_invalid_apk_io_error)
                }
            } finally {
                processingApkSelection = false
            }
        }
    }

    /**
     * Handle selection of saved APK from APK availability dialog.
     */
    fun handleSavedApkSelection() {
        val savedInfo = session?.savedApk
        val packageName = session?.packageName

        if (savedInfo == null || packageName == null) {
            messages.show(R.string.home_app_info_repatch_no_original_apk)
            endRun()
            return
        }

        launchApkSelection(
            logMessage = "Failed to load saved APK",
            failureMessage = null,
            prepare = {
                apks.useSaved(packageName, savedInfo).also { saved ->
                    if (saved == null) messages.show(R.string.home_app_info_repatch_no_original_apk)
                }
            },
            // Saved file may be signed with our keystore - skip signature check.
            // Version/versionCode check still runs via processSelectedApp.
            proceed = { processSelectedApp(it, skipFileChecks = true) }
        )
    }

    /**
     * Process selected APK file.
     *
     * This function only answers: "do any patches EXIST for this APK?"
     * The include/selection logic is handled in [startPatchingWithApp].
     *
     * @param skipFileChecks Skips the checks of the picked file itself: its ABIs, split format and
     *   signature.
     * @param abiAccepted The user chose to patch the file although the device runs none of its ABIs.
     * @param apkCertificates Certificate fingerprints of the file, when the pass that loaded it
     *   already read them, see [ApkLoadResult.Success.certificates].
     */
    private suspend fun processSelectedApp(
        selectedApp: SelectedApp,
        skipFileChecks: Boolean = false,
        abiAccepted: Boolean = false,
        apkCertificates: Set<String>? = null
    ) {
        // Validate package name if expected (known-app flow sets the session's package)
        val expectedPackage = session?.packageName
        if (expectedPackage != null && selectedApp.packageName != expectedPackage) {
            selectedApp.discard()
            // The run goes on with another file, so it is kept until the dialog is turned down
            dialogs.advanceTo(
                HomeDialog.WrongPackage(
                    WrongPackageDialogState(
                        expectedPackage = expectedPackage,
                        actualPackage = selectedApp.packageName
                    )
                )
            )
            return
        }

        // Native code the device cannot run fails the install only after the whole run, so it is
        // asked about before anything else of the file. Still allowed, as the app may be meant
        // for another device
        if (selectedApp is SelectedApp.Local && !skipFileChecks && !abiAccepted) {
            val foreignAbis = ApkArchitectureResolver.abisForeignToDevice(selectedApp.file)
            if (foreignAbis.isNotEmpty()) {
                holdFor(
                    HomeDialog.ForeignAbiWarning(
                        packageName = selectedApp.packageName,
                        apkAbis = foreignAbis,
                        deviceAbis = Build.SUPPORTED_ABIS.toList()
                    ),
                    selectedApp
                )
                return
            }
        }

        // Warn when the selected file is a split APK while the bundle requires a full APK.
        // This must happen BEFORE signature verification - split archives (.apkm/.apks/.xapk)
        // are not valid APKs so PackageManager cannot read their signature, which would cause
        // a false "invalid signature" dialog instead of the correct "split APK" warning.
        if (selectedApp is SelectedApp.Local && !skipFileChecks) {
            val requiredApkFileType = appMetadata[selectedApp.packageName]?.apkFileType

            val isSplitFile = SplitArchive.isSplitArchive(selectedApp.file)

            if (isSplitFile && requiredApkFileType?.isApk == true && requiredApkFileType.isRequired) {
                holdFor(HomeDialog.SplitApkWarning(selectedApp.packageName), selectedApp)
                return
            }

            // Verify APK signature against the expected signatures declared in the patch bundle.
            // GET_SIGNING_CERTIFICATES (API 28+) is required for reliable archive signature reads.
            // On Android 8-10 the legacy GET_SIGNATURES path cannot read signatures from
            // archive files correctly, so we skip verification there to avoid false-blocking users.
            val declared = appMetadata[selectedApp.packageName]?.signatures
            var certificates = emptySet<String>()
            val signature = apkSignatureCheck(Build.VERSION.SDK_INT, declared) {
                (apkCertificates ?: apks.certificates(selectedApp.file)).also { certificates = it }
            }
            if (signature != ApkSignatureCheck.ACCEPTED) {
                holdFor(
                    HomeDialog.InvalidSignature(
                        InvalidSignatureDialogState(
                            packageName = selectedApp.packageName,
                            appName = session?.appName ?: appNameFor(selectedApp.packageName),
                            expectedCertificates = declared.orEmpty(),
                            apkCertificates = certificates
                        )
                    ),
                    selectedApp
                )
                return
            }
        }

        // Get scoped bundles for this APK (package + version).
        // Scoped.patches contains every patch that is compatible with this packageName
        // (including universal patches, see PatchInfo.isUniversal).
        // Scoped.compatible = version matches, Scoped.incompatible = package matches but wrong version,
        // Scoped.universal = universal patches (applies to any package/version).
        val bundles = withContext(Dispatchers.IO) {
            patchBundleRepository.resolvingBundleInfo(
                selectedApp.packageName,
                selectedApp.version,
                selectedApp.versionCode,
                { apks.formFactor(selectedApp) },
                chosenBundleUidFor(selectedApp)
            )
        }
        val support = VersionSupport(bundles)

        if (!support.hasPatches) {
            // Named, so patches kept for another build of the app are not taken for missing ones
            messages.show(
                support.missingBuild?.buildText(
                    app.resources,
                    phone = R.string.home_no_patches_for_phone_build,
                    other = R.string.home_no_patches_for_build
                ) ?: app.getString(R.string.home_no_patches_available)
            )
            selectedApp.discard()
            endRun()
            return
        }

        // Show the unsupported-version warning when:
        //   - version-specific patches exist for this package (incompatible list is non-empty)
        //   - BUT none of them match this APK version (compatible list is empty)
        // Universal patches do not suppress this warning - the user should still be informed
        // that the APK version is not officially supported.
        // Note: experimental versions are compatible (they pass the version check) but show an
        // additional "Experimental" badge in the warning dialog.
        if (support.isMismatch) {
            holdFor(HomeDialog.UnsupportedVersion(unsupportedVersionState(selectedApp, support.isExperimental)), selectedApp)
            return
        }

        // Experimental check is independent - a version can be experimental AND compatible.
        // If it is, show the appropriate warning for the sources marking it so:
        // - Experimental mode ON → ExperimentalVersionWarningDialog, once per app, since the
        //   patches warn inside the app about every new experimental version from then on
        // - Experimental mode OFF → UnsupportedVersionWarningDialog
        if (support.isExperimental) {
            val experimentalEnabledUids = prefs.bundleExperimentalVersionsEnabled.getBlocking()
            val isExperimentalModeEnabled = support.experimentalUids.any { uid ->
                uid.toString() in experimentalEnabledUids
            }
            val confirmed = isExperimentalModeEnabled &&
                    selectedApp.packageName in prefs.experimentalVersionsConfirmed.get()
            if (!confirmed) {
                val state = unsupportedVersionState(selectedApp, isExperimental = true)
                holdFor(
                    if (isExperimentalModeEnabled) {
                        HomeDialog.ExperimentalVersion(state)
                    } else {
                        HomeDialog.UnsupportedVersion(state)
                    },
                    selectedApp
                )
                return
            }
        }

        // Patches exist and are applicable → proceed.
        // For root-capable devices, we must know the patch mode BEFORE patching
        // because it is the install target patches declare their availability against.
        // Show the pre-patching mode dialog so the user can choose.
        // For non-root devices, just proceed - installer selection happens after patching.
        processSelectedAppIgnoringSignature(selectedApp)
    }

    /**
     * The way out of a version the sources do not stand behind: what the user picked, and the
     * versions they can go for instead. Shared by both warnings, which differ only in tone.
     */
    private fun unsupportedVersionState(
        selectedApp: SelectedApp,
        isExperimental: Boolean
    ): UnsupportedVersionDialogState {
        // A chosen source answers for the APK alone
        val chosenBundleUid = chosenBundleUidFor(selectedApp)
        val offered = versionsOf(selectedApp.packageName).offered()
            .let { all -> all.filter { it.bundleUid == chosenBundleUid }.ifEmpty { all } }

        return UnsupportedVersionDialogState(
            packageName = selectedApp.packageName,
            version = selectedApp.version ?: "unknown",
            versionCode = selectedApp.versionCode,
            recommendedVersion = offered.recommended(),
            compatibleVersions = offered,
            isExperimental = isExperimental
        )
    }

    /**
     * Puts [app] on hold for [dialog], which decides how its run goes on. The steps of getting
     * the APK are done with by then, while the run keeps what it knows for the dialog to show.
     */
    private fun holdFor(dialog: HomeDialog, app: SelectedApp, allowIncompatible: Boolean = false) {
        heldApp = app
        heldAllowsIncompatible = allowIncompatible
        dialogs.advanceTo(dialog)
    }

    /** Goes on with the run of the held APK as the dialog on screen decided. */
    private fun resumeHeld(next: suspend (app: SelectedApp, allowIncompatible: Boolean) -> Unit) = moveOn {
        val app = heldApp ?: return@moveOn
        heldApp = null
        next(app, heldAllowsIncompatible)
    }

    /**
     * Moves the run on with [step] while the dialog that asked for it stays up, for the next one
     * to take its place or the run to end. Further answers to it are ignored until then.
     */
    private fun moveOn(step: suspend () -> Unit) {
        if (stepJob?.isActive == true) return
        stepJob = scope.launch { step() }
    }

    /** User chose to proceed with patching despite the split APK warning. */
    fun proceedWithSplitApk() = resumeHeld { app, _ ->
        processSelectedApp(app, skipFileChecks = true)
    }

    /** User chose to patch an APK whose native code the device cannot run. */
    fun proceedWithForeignAbi() = resumeHeld { app, _ ->
        processSelectedApp(app, abiAccepted = true)
    }

    /**
     * User chose to proceed past a version warning. An unsupported version patches with the
     * patches that declare other versions, while an experimental one is supported and only
     * flagged as such in the patch bundle.
     */
    fun proceedDespiteVersion(dialog: HomeDialog) = resumeHeld { app, _ ->
        if (dialog is HomeDialog.ExperimentalVersion) {
            prefs.experimentalVersionsConfirmed.update(prefs.experimentalVersionsConfirmed.get() + app.packageName)
        }
        startPatchingInPatchMode(app, allowIncompatible = dialog is HomeDialog.UnsupportedVersion)
    }

    /** User chose to proceed patching despite the signature mismatch warning. */
    fun proceedIgnoringSignature() = resumeHeld { app, _ ->
        processSelectedAppIgnoringSignature(app)
    }

    /**
     * Called when the user selects a patch mode from the pre-patching dialog.
     * Sets [usingMountInstall] and starts patching with the correct patch configuration.
     */
    fun resolvePrePatchInstallerChoice(useMount: Boolean) = resumeHeld { app, allowIncompatible ->
        usingMountInstall = useMount
        startPatchingWithApp(app, allowIncompatible)
    }

    /**
     * Gives up the run the dialog on screen was asked for, the APK held for it included. Every
     * dialog of the flow that is turned down ends the run this way.
     */
    fun dismiss() {
        // The step that answers this dialog may still be suspended (planning, checking for bundle
        // updates); turning the dialog down must stop it from handing the run to the patcher
        stepJob?.cancel()
        pendingPatchAction = null
        endRun()
    }

    /**
     * Skips all preliminary checks (signature, version, bundle) and routes directly to patching.
     * Used when the user confirms proceeding despite a signature mismatch, or when patching
     * from the installed app where checks are not applicable.
     */
    private suspend fun processSelectedAppIgnoringSignature(selectedApp: SelectedApp) {
        startPatchingInPatchMode(selectedApp, allowIncompatible = false)
    }

    /**
     * Starts patching in the mode the run is set up for. A rooted device asks for it first or
     * follows its patch mode, while anywhere else the build is a standard one.
     */
    private suspend fun startPatchingInPatchMode(selectedApp: SelectedApp, allowIncompatible: Boolean) {
        if (installerManager.promptsBeforePatching()) {
            holdFor(HomeDialog.PrePatchInstaller, selectedApp, allowIncompatible)
            return
        }
        usingMountInstall = installerManager.mountsByDefault()
        startPatchingWithApp(selectedApp, allowIncompatible)
    }

    /**
     * Start patching flow, as [RunPlanner] decides it goes on.
     *
     * @param bundleUid The source chosen for the APK, see [chosenBundleUidFor] and [RunRequest].
     */
    private suspend fun startPatchingWithApp(
        selectedApp: SelectedApp,
        allowIncompatible: Boolean,
        bundleUid: Int? = chosenBundleUidFor(selectedApp),
        picked: PickedConfiguration? = null
    ) {
        val plan = runPlanner.plan(
            RunRequest(
                app = selectedApp,
                useMount = usingMountInstall,
                allowIncompatible = allowIncompatible,
                bundleUid = bundleUid,
                versionPicked = session?.versionPicked == true,
                repatchPackageName = session?.repatchPackageName,
                picked = picked
            )
        )
        when (plan) {
            RunPlan.NoPatches -> {
                messages.show(R.string.home_no_patches_available)
                selectedApp.discard()
                endRun()
            }

            is RunPlan.Expert -> {
                expertMode.open(
                    app = selectedApp,
                    allBundles = plan.allBundles,
                    mutedSources = plan.mutedSources,
                    leadingBundleUid = plan.leadingBundleUid,
                    patches = plan.patches,
                    options = plan.options,
                    changes = plan.changes,
                    allowIncompatible = allowIncompatible,
                    target = plan.target
                )
                dialogs.advanceTo(HomeDialog.ExpertMode)
            }

            is RunPlan.ChooseSource -> holdFor(
                HomeDialog.SimpleBundleSelect(selectedApp.packageName, plan.candidates),
                selectedApp,
                allowIncompatible
            )

            is RunPlan.Start -> proceedWithPatching(
                selectedApp,
                plan.patches,
                plan.options,
                selectedByHand = false,
                plan.allowIncompatible,
                plan.scope
            )
        }
    }

    /**
     * Hands the run to the patcher, which takes it from here.
     *
     * @param scope The sources the run was offered, see [PatcherInput.sourceScope].
     */
    private fun proceedWithPatching(
        selectedApp: SelectedApp,
        patches: PatchSelection,
        options: Options,
        selectedByHand: Boolean,
        allowIncompatible: Boolean,
        scope: Set<Int>
    ) {
        navigator.open(
            Screen.Patcher(
                PatcherInput(
                    selectedApp = selectedApp,
                    selectedPatches = patches,
                    options = options,
                    selectedByHand = selectedByHand,
                    sourceScope = scope,
                    // Handed over before the run is let go of below, since the patcher has no other
                    // way to learn which install it was started for
                    targetPackageName = session?.repatchPackageName,
                    allowIncompatible = allowIncompatible,
                    useMount = usingMountInstall
                )
            )
        )

        // Closed as the patcher opens over them, the app information the flow may have started from
        // included, so they leave along with the home screen
        dialogs.closeAll()
        endRun()
    }

    /**
     * Reopens the selection a failed [run] was started from, so the patch that failed it can be
     * dropped without picking the APK again. A selection picked by hand comes back as the run
     * had it, saved or not.
     */
    fun reopenPatchSelection(run: PatcherInput) {
        // A failed run leaves its input in place, but storage cleanup may have taken it since
        if ((run.selectedApp as? SelectedApp.Local)?.file?.exists() == false) {
            messages.show(R.string.home_invalid_apk_io_error)
            return
        }
        session = sessionFor(run.selectedApp.packageName, run.targetPackageName)
        usingMountInstall = run.useMount
        scope.launch {
            startPatchingWithApp(
                run.selectedApp,
                run.allowIncompatible,
                picked = run.takeIf { it.selectedByHand }?.let { PickedConfiguration(it.selectedPatches, it.options) }
            )
        }
    }

    /**
     * Called when the user confirms the ExpertModeDialog. Persists the final selection
     * and options, then navigates to the patcher.
     */
    fun proceedExpertMode() = moveOn {
        val selectedApp = expertMode.app ?: return@moveOn
        val bundles = expertMode.bundles
        val scope = bundles.mapTo(mutableSetOf()) { it.uid }
        val finalPatches = expertMode.runSelection
        val finalOptions = expertMode.options
        val allowIncompatible = expertMode.allowIncompatible
        // Strip UI-only empty strings (fields cleared via ✕) so the patcher engine
        // receives null / no key for those options and falls back to its own default,
        // rather than receiving a literal empty string.
        val patcherOptions = finalOptions.sanitizeForPatcher()

        // A path that leads nowhere fails the run, and by then this dialog is gone and the
        // option it belongs to is out of reach. So it is asked about while the selection is
        // still open and the value can be fixed or dropped on the spot
        val failures = withContext(Dispatchers.IO) {
            validateOptionPaths(patcherOptions.restrictTo(finalPatches), bundles, selectedApp.packageName)
        }

        if (failures.isNotEmpty()) {
            expertMode.reportUnreadablePaths(failures)
            return@moveOn
        }

        // Saved before patching runs so a long selection survives a failed run, under the install
        // the run will save it to anyway. A copy yet to be built has none, and writing it to the
        // app instead would hand the app the copy's patches. Only the bundles offered by the
        // dialog are covered by this selection, so bundles that were disabled or held back at
        // patch time keep whatever the user saved for them earlier. Simple mode opens the dialog
        // without what is saved, and would replace it with the few patches picked there
        if (isExpertMode()) pendingConfigurationKey(
            originalPackageName = selectedApp.packageName,
            repatchedPackageName = session?.repatchPackageName,
            selectsRename = finalPatches.selectsRename(bundles::patchDeclaresPackageName)
        )?.let { configurationKey ->
            savedConfiguration.save(
                configurationKey = configurationKey,
                selection = finalPatches,
                scope = scope,
                options = finalOptions,
                seenPatches = bundles.patchNamesByUid(),
                leftOutPatches = bundles.patchesLeftOutByUid(allowIncompatible),
                otherBuildPatches = bundles.otherBuildPatchesByUid()
            )
        }

        proceedWithPatching(selectedApp, finalPatches, patcherOptions, selectedByHand = true, allowIncompatible, scope)
        expertMode.clear()
    }

    /**
     * Drops the options behind the unreadable paths and goes on with the run, which then uses
     * the defaults the patches declare.
     */
    fun proceedExpertModeWithoutUnreadablePaths() {
        expertMode.dropUnreadablePaths()
        proceedExpertMode()
    }

    /** Closes the expert dialog, giving up the run it was setting up. */
    fun dismissExpertMode() {
        expertMode.app?.discard()
        expertMode.clear()
        dismiss()
    }

    /**
     * Guard entry-point for all patching flows.
     * Shows OutdatedPatchesDialog when a source has an update left to download, see
     * [PatchBundleRepository.pendingUpdates],
     * so the user can choose to update patches first or patch anyway.
     * Otherwise, launches [action] immediately.
     */
    private fun guardPatching(action: suspend () -> Unit) {
        // A batch run owns the patcher worker for its whole duration, so starting a single
        // patch would replace the app the queue is currently working on
        if (batchPatchCoordinator.isRunning) {
            messages.show(R.string.batch_patch_in_progress)
            return
        }

        // Check available storage first - low disk space is the most common cause of
        // cryptic "file not found" errors and corrupt output APKs during patching.
        val freeBytes = StatFs(app.filesDir.absolutePath).availableBytes
        if (freeBytes < LOW_DISK_SPACE_THRESHOLD_BYTES) {
            pendingPatchAction = action
            dialogs.advanceTo(HomeDialog.LowDiskSpace(freeBytes))
            return
        }
        guardOutdatedPatches(action)
    }

    // The outdated patches check of guardPatching, which the low disk space warning resumes into
    private fun guardOutdatedPatches(action: suspend () -> Unit) {
        if (patchBundleRepository.pendingUpdates.value.isNotEmpty()) {
            pendingPatchAction = action
            dialogs.advanceTo(HomeDialog.OutdatedPatches)
        } else {
            moveOn(action)
        }
    }

    // Takes the patching a guard dialog held back, which the dialog stays up for until it moves on
    private fun takePendingPatchAction(): (suspend () -> Unit)? =
        pendingPatchAction.also { pendingPatchAction = null }

    /**
     * User chose to update patches first, then automatically continue patching. The update can
     * take a while with nothing to show for it, so the dialog does not wait on it.
     */
    fun refreshBundlesAndContinuePatching() {
        val action = takePendingPatchAction() ?: return
        dialogs.close(HomeDialog.OutdatedPatches)
        moveOn {
            // User explicitly requested update - bypass the auto updates setting and wait for completion
            patchBundleRepository.updateCheckAndAwait(allowUnsafeNetwork = true)
            action()
        }
    }

    /**
     * User chose to patch with the currently cached patches despite the updates waiting.
     */
    fun dismissOutdatedPatchesDialogAndProceed() {
        val action = takePendingPatchAction() ?: return
        moveOn(action)
    }

    /**
     * User chose to proceed with patching despite low disk space.
     * Continues to the outdated patches check if applicable, then launches the action.
     */
    fun dismissLowDiskSpaceDialogAndProceed() {
        val action = takePendingPatchAction() ?: return
        guardOutdatedPatches(action)
    }

    /**
     * Resolve download redirect.
     */
    private fun resolveDownloadRedirect() {
        val current = session ?: return
        val packageName = current.packageName ?: return
        val version = current.requestedVersion
        val target = downloadTarget(current)

        // Marks the destination as unknown, which is what the dialog waits on before it can
        // say anything about the download or let the user leave for it
        session = current.copy(downloadUrl = downloadUrlResolver.apiSearchUrl(packageName, version, target))

        downloadRedirectJob?.cancel()
        downloadRedirectJob = scope.launch {
            val resolved = withContext(Dispatchers.IO) {
                val patchSources = patchBundleRepository.patchSourceHeaders(packageName, downloadSourceUids(current))
                downloadUrlResolver.resolve(packageName, version, patchSources, target)
            }
            session = session?.copy(downloadUrl = resolved)
        }
    }

    /**
     * The source version the APK is looked for at, which names the build and form factor the
     * patches need: the one picked, or else the first source that lists the requested version.
     */
    private fun downloadTarget(current: PatchFlowSession): BundledAppTarget? {
        val version = current.requestedVersion ?: return null
        current.selectedVersion?.takeIf { it.target.version == version }?.let { return it }
        return current.compatibleVersions.firstOrNull {
            it.target.version == version && (current.bundleUid == null || it.bundleUid == current.bundleUid)
        }
    }

    /**
     * Sources the requested version is patched from: the one picked, or else every source that
     * lists the version. Empty when none lists it, which leaves it to every source of the app.
     */
    private fun downloadSourceUids(current: PatchFlowSession): List<Int> {
        current.bundleUid?.let { return listOf(it) }
        current.selectedVersion?.takeIf { current.versionPicked }?.let { return listOf(it.bundleUid) }
        return current.compatibleVersions
            .filter { it.target.version == current.requestedVersion }
            .map { it.bundleUid }
    }

    override val helperSignatureCheckAvailable: Boolean
        get() = session?.packageName?.let { helperSignatureCheckAvailable(appMetadata[it]) } == true

    /**
     * Build the request for an APK download helper, describing the original APK of the pending app.
     */
    override fun createApkDownloadHelperIntent(component: ComponentName): Intent? {
        val current = session ?: return null
        val packageName = current.packageName ?: return null
        val requestedVersion = current.requestedVersion

        return createApkDownloadHelperRequest(
            component = component,
            callerPackage = app.packageName,
            packageName = packageName,
            appName = current.appName,
            versionName = requestedVersion,
            compatible = current.compatibleVersions,
            metadata = appMetadata[packageName],
            stockInstallRequired = usingMountInstall && current.stockAppInstalled != true,
            webSearchUrl = downloadUrlResolver.apiSearchUrl(packageName, requestedVersion, downloadTarget(current)),
            fallbackWebUrl = downloadUrlResolver.webSearchUrl(packageName, requestedVersion)
        )
    }

    override fun onHelperApkReceived(uri: Uri) {
        handleApkSelection(uri)
    }

    override fun onHelperInstalledAppChosen(packageName: String) {
        handleHelperInstalledAppSelection(packageName)
    }

    /**
     * Opens the download instructions over the APK availability or a warning about the picked APK,
     * which going back returns to.
     */
    fun showDownloadInstructions() {
        dialogs.open(HomeDialog.DownloadInstructions)
        resolveDownloadRedirect()
    }

    /**
     * Handle download instructions continue.
     */
    fun handleDownloadInstructionsContinue(handOff: (String) -> Boolean) {
        val current = session ?: return
        val urlToOpen = current.downloadUrl ?: return

        if (handOff(urlToOpen)) {
            current.packageName?.let(downloadedApk::expect)
            dialogs.open(HomeDialog.FilePickerPrompt)
        } else {
            Log.w(LOG_TAG, "Failed to open URL")
            messages.show(R.string.sources_management_failed_to_open_url)
            endRun()
        }
    }

    /** Starts the flow for [appName], an app no source names, at picking its APK. */
    fun startOtherAppsFlow(appName: String) {
        dismiss()
        session = PatchFlowSession(packageName = null, appName = appName)
        patcherProcesses.startAhead()
        dialogs.open(HomeDialog.FilePickerPrompt)
    }

    /**
     * Goes back a step of getting the APK, or to the warning that sent the user for another one.
     * From the first step it leaves the flow.
     */
    fun backFromApkSource() {
        (dialogs.top as? HomeDialog.ApkSource)?.let(dialogs::close)
        if (!dialogs.hasRunDialog) endRun()
    }

    /** Gives up the run being set up, the APK held for it and the dialogs it went through included. */
    private fun endRun() {
        downloadRedirectJob?.cancel()
        downloadedApk.clear()
        heldApp?.discard()
        heldApp = null
        session = null
        dialogs.closeAll { it !is HomeDialog.AppInfo }
    }

    /** Closes every dialog of the flow and gives up the run, for the user to start afresh. */
    fun cancel() {
        stepJob?.cancel()
        expertMode.app?.discard()
        expertMode.clear()
        pendingPatchAction = null
        dialogs.closeAll()
        endRun()
    }

    /** Deletes the APK held for a run, as nothing is left to patch it. */
    fun close() {
        heldApp?.discard()
        expertMode.app?.discard()
    }
}

/** Deletes the file of a picked APK that was copied for the run alone. */
private fun SelectedApp.discard() {
    if (this is SelectedApp.Local && temporary) file.delete()
}

