/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.util.Log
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
import app.morphe.manager.domain.worker.PatcherWorker
import app.morphe.manager.domain.worker.WorkerRepository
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

/** A question of the patch flow that stands over the screen it came up on, see [PatchFlow.question]. */
sealed interface PatchFlowQuestion {
    /** Whether to patch with only [freeBytes] of storage left. */
    data class LowDiskSpace(val freeBytes: Long) : PatchFlowQuestion

    /** Whether to update the sources first, as an update is out for one of them. */
    data object OutdatedPatches : PatchFlowQuestion

    /** Whether to mount the build or install it, which decides the patches that apply. */
    data object InstallMode : PatchFlowQuestion
}

/**
 * What the patch flow knows of the run it sets up, from the app it was started for to where an
 * APK of it can be had. Gone once the run starts or is given up, so nothing of one run carries
 * into the next.
 *
 * @param packageName The app being patched, null for one no source names.
 * @param origin The screen the run was started from, which its first step opens over.
 * @param repatchPackageName The tracked install the run rebuilds, or null when it produces a
 *   separate one. Patching an app that is already installed keeps that install, so a run has to
 *   say which of an app's installs it is aimed at before it can replace anything.
 * @param selectedVersion The version an APK is looked for at, the recommended one until another
 *   is picked. Sources share versions, so the pick names its source too, which answers for an
 *   APK of that version.
 * @param versionPicked Whether [selectedVersion] was picked by hand rather than preselected. Only
 *   a pick by hand narrows the run to the source it was made under.
 * @param bundleUid The source picked in simple mode, which the run patches from.
 * @param installedVersion The unpatched version the device has right now, which the version list
 *   marks even when [installedApk] is not offered as a source, and which is called out when it is
 *   past every version the patches target.
 * @param stockAppInstalled Whether a mount install would have the app itself to overlay, which a
 *   patched build under the same package name is not. Null until it is looked up.
 * @param useMount Whether the build is mounted, chosen before patching on a rooted device.
 * @param allowIncompatible Whether the run reaches patches that declare other app versions.
 */
data class PatchFlowSession(
    override val packageName: String?,
    override val appName: String,
    val origin: Screen,
    val repatchPackageName: String? = null,
    override val recommendedVersion: AppTarget? = null,
    override val compatibleVersions: List<BundledAppTarget> = emptyList(),
    override val selectedVersion: BundledAppTarget? = null,
    val versionPicked: Boolean = false,
    val bundleUid: Int? = null,
    override val savedApk: SavedApkInfo? = null,
    override val installedApk: InstalledApkInfo? = null,
    override val installedVersion: String? = null,
    val stockAppInstalled: Boolean? = null,
    val useMount: Boolean = false,
    val allowIncompatible: Boolean = false,
    override val downloadUrl: String? = null,
    override val hiddenSources: Int = 0
) : ApkRequest {
    override val lacksMountTarget: Boolean get() = useMount && stockAppInstalled != true
}

/**
 * Sets up a run of the patcher for one app: finds the APK through the screens of [Screen.RunStep],
 * checks it, settles the patches, and opens the patcher on the run. Going back from the first of
 * those screens gives the run up.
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
    private val workerRepository: WorkerRepository,
    private val downloadUrlResolver: DownloadUrlResolver,
    private val localApkSources: LocalApkSources,
    private val apks: PatchFlowApks,
    private val compatibleVersions: StateFlow<Map<String, List<BundledAppTarget>>?>,
    private val selectionPanel: SelectionPanelController,
    private val patcherProcesses: PatcherProcesses,
    private val runPlanner: RunPlanner,
    downloadedApkFinder: DownloadedApkFinder
) : RunSetup {
    private val steps = RunSteps(navigator, queue = null, onLeft = ::cancel)

    /** The run being set up, null while there is none. */
    var session by mutableStateOf<PatchFlowSession?>(null)
        private set

    override val apkRequest: ApkRequest? get() = session

    override var sourceQuestion by mutableStateOf<SourceQuestion?>(null)
        private set

    override var patchChoice by mutableStateOf<PatchSelectionEditor?>(null)
        private set

    /**
     * What is asked over the screen the run is at. It stays up until the run has moved on, so it is
     * not answered twice in the meantime.
     */
    var question by mutableStateOf<PatchFlowQuestion?>(null)
        private set

    override val downloadedApk = DownloadedApkLookup(downloadedApkFinder) { apk ->
        useApk(Uri.fromFile(apk.file))
    }

    private val apkWork = BusyCount()

    /** True while a picked APK is loaded and checked in the background. */
    val isProcessingApk: Boolean get() = apkWork.isBusy

    // The APK the run has, whose file is the flow's to delete until the patcher takes it over
    private var heldApp: SelectedApp? = null

    // The patching held back by a question until the user answers it
    private var pendingPatchAction: (suspend () -> Unit)? = null

    // The step the run is moving on with. The screen that started it stays up until the next one
    // takes its place, so it is not answered twice in the meantime
    private var stepJob: Job? = null

    // The APK being loaded and checked, let go of along with the run
    private var apkJob: Job? = null

    // The redirect being resolved, given up for the next one when the user comes back for another version
    private var downloadRedirectJob: Job? = null

    // The file picked last, with the icon and label read from it
    private var pickedApk: ApkLoadResult.Success? = null

    private val appMetadata get() = patchBundleRepository.appMetadata.value

    private suspend fun isExpertMode() = prefs.useExpertMode.get()

    /**
     * Sets up a run for [packageName]. Simple mode asks for the source first where several have
     * patches for it. The screen saying where the APK comes from follows, which simple mode skips
     * where the original kept from an earlier run is the recommended version.
     *
     * @param repatchedPackageName The tracked install to rebuild. Null starts an install of its
     *   own, which is how an app that is already patched gets a second, cloned copy.
     * @param patchedFrom The sources the rebuilt install was patched from, which settle the
     *   version suggested for it, see [targetsFor].
     */
    fun start(
        packageName: String,
        repatchedPackageName: String? = null,
        patchedFrom: Set<Int> = emptySet()
    ) = startAfresh {
        session = sessionFor(packageName, repatchedPackageName, patchedFrom)
        // Started while the user picks the APK and patches, so patching does not wait for it
        patcherProcesses.startAhead()

        guardPatching { findApk(packageName) }
    }

    /**
     * Starts setting a run up with [start], in place of the one being set up. The patcher works on one
     * app at a time and a run started meanwhile would end the one under way, so it is refused instead.
     */
    private fun startAfresh(start: suspend () -> Unit) {
        // A run still on its way to a screen gives way, or it would go on in the session of this one
        cancel()
        moveOn {
            when {
                batchPatchCoordinator.isRunning -> messages.show(R.string.batch_patch_in_progress)
                workerRepository.isActive<PatcherWorker>() -> messages.show(R.string.patcher_in_progress)
                else -> start()
            }
        }
    }

    /** Rebuilds [app] from the app it was patched from, over the install it is tracked as. */
    fun repatch(app: InstalledApp) =
        start(app.originalPackageName, app.trackingKey, app.appliedPatches.keys)

    /**
     * What the run calls [packageName]: the name the sources give it, see
     * [PatchBundleRepository.appDisplayNames], or else the label of the file picked for it, which
     * names an app they do not.
     */
    private fun appNameFor(packageName: String): String = patchBundleRepository.appDisplayNames.value[packageName]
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
            origin = navigator.screens.last(),
            repatchPackageName = repatchedPackageName,
            recommendedVersion = recommended?.target,
            compatibleVersions = versions,
            // The version list shows it picked, so it answers for the APK as a pick by hand would
            selectedVersion = recommended
        )
    }

    /** A fresh run for an app only its APK tells, called [name] until then. */
    private fun sessionForAnyApp(name: String) =
        PatchFlowSession(packageName = null, appName = name, origin = navigator.screens.last())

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

    /** Opens [step] in place of those the run went through so far. */
    private fun advanceTo(step: Screen.RunStep) {
        question = null
        steps.advanceTo(step, origin = session?.origin ?: Screen.Home)
    }

    private suspend fun findApk(packageName: String) {
        // Check if every declared version is incompatible with the current device SDK
        val versions = versionsOf(packageName).offered()
        val allIncompatible = versions.isNotEmpty() && versions.none { it.installableOnDevice() }
        if (allIncompatible) {
            showProblem(ApkProblem.NoCompatibleVersions(packageName, appNameFor(packageName)))
            return
        }

        // In simple mode: if multiple bundles cover this package, ask the user to pick one
        // before looking for the APK so the correct recommended version is used
        if (!isExpertMode()) {
            val candidates = withContext(Dispatchers.IO) {
                patchBundleRepository.simpleSourceChoices(packageName)
            }
            if (candidates.size > 1) {
                askForSource(packageName, candidates)
                return
            }
        }

        findApkOnDevice(packageName)
    }

    /** Asks which of [choices] to patch [packageName] from. */
    private fun askForSource(packageName: String, choices: List<Pair<PatchBundleInfo.Scoped, Set<String>>>) {
        sourceQuestion = SourceQuestion(
            packageName = packageName,
            appName = session?.appName ?: appNameFor(packageName),
            choices = choices,
            versions = versionsOf(packageName)
        )
        advanceTo(Screen.SourceChoice())
    }

    /**
     * Called when the user picks a source in simple mode. Before the APK is known, the source
     * settles the version to look for and the search for the APK goes on with it; after, the held
     * APK is patched from it.
     */
    override fun chooseSource(bundleUid: Int, rememberChoice: Boolean) = moveOn {
        val question = sourceQuestion ?: return@moveOn
        val packageName = question.packageName

        // Settles the question for good rather than for this run: the sources turned down here
        // stop being offered for this app, so there is nothing left to ask next time.
        // Written before moving on, so the screen the APK comes from already counts them as hidden
        if (rememberChoice) {
            val offeredUids = question.choices.mapTo(mutableSetOf()) { [bundle, _] -> bundle.uid }
            withContext(Dispatchers.IO) {
                sourceMuteRepository.keepOnly(packageName, bundleUid, offeredUids)
            }
        }

        session = session?.copy(bundleUid = bundleUid)
        heldApp?.let { app ->
            startPatchingWithApp(app)
            return@moveOn
        }

        // Update recommended version to the one the chosen bundle will be used at
        versionsOf(packageName).filter { it.bundleUid == bundleUid }.recommendedEntry()?.let { recommended ->
            session = session?.copy(recommendedVersion = recommended.target, selectedVersion = recommended)
        }

        findApkOnDevice(packageName)
    }

    /**
     * Looks for what the device has of [packageName] already. Decides whether to auto-use the saved
     * APK or to ask where the APK comes from.
     */
    private suspend fun findApkOnDevice(packageName: String) {
        // Load saved APK (Room + AppDataResolver) and installed app (PackageManager) in
        // parallel. The device is asked about in both modes, because the version list marks the
        // installed version even where the installed APK itself is not offered as a source
        val expertMode = isExpertMode()
        coroutineScope {
            val savedJob = async(Dispatchers.IO) { localApkSources.saved(packageName) }
            val installedJob = async(Dispatchers.IO) { localApkSources.installed(packageName) }
            val hiddenJob = async(Dispatchers.IO) { patchBundleRepository.hiddenSourceCount(packageName) }
            val saved = savedJob.await()
            val hidden = hiddenJob.await()
            session = session?.copy(
                savedApk = saved,
                hiddenSources = hidden,
                useMount = installerManager.mountsByDefault()
            )
            applyInstalledAppSource(installedJob.await(), offersApk = expertMode)
        }

        val current = session ?: return
        val shouldAutoUseSaved = !expertMode &&
                current.savedApk?.isCopyOf(current.selectedVersion) == true

        if (shouldAutoUseSaved) {
            useSavedApk()
        } else {
            advanceTo(Screen.ApkSource())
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

    override fun selectVersion(version: BundledAppTarget) {
        session = session?.copy(selectedVersion = version, versionPicked = true)
    }

    /**
     * Takes the APK of the installed app.
     * For single APKs: copies to a temp file. For split APKs: packs into a temp .apks archive.
     * The source is NOT saved to the original-APK repository.
     */
    override fun useInstalledApk() {
        val packageName = session?.packageName ?: return
        val installed = session?.installedApk ?: return
        takeApk({ copyOfInstalled(packageName, installed) }) { app ->
            // Skip signature check: the installed APK may already be patched with our key
            startPatchingInPatchMode(app)
        }
    }

    /** The APK [info] describes of the installed [packageName], null where it could not be copied. */
    private suspend fun copyOfInstalled(packageName: String, info: InstalledApkInfo): SelectedApp.Local? = try {
        withContext(Dispatchers.IO) { apks.copyInstalled(packageName, info) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(LOG_TAG, "Failed to prepare installed APK", e)
        messages.show(R.string.home_invalid_apk_io_error)
        null
    }

    /**
     * Gives the run the APK [load] gets, in place of one it had, and goes on with it as [proceed]
     * does, with the flow showing as busy meanwhile. Where [load] gets none, having told the user
     * why, the run is back at the screen the APK was asked for on, or over without one.
     */
    private fun takeApk(
        load: suspend () -> SelectedApp.Local?,
        proceed: suspend (SelectedApp.Local) -> Unit
    ) {
        apkJob = scope.launch {
            apkWork.during {
                val app = load()
                if (app != null) {
                    hold(app)
                    proceed(app)
                } else if (steps.isEmpty) {
                    endRun()
                }
            }
        }
    }

    /** Has the run keep [app] until the patcher takes it, instead of one picked before. */
    private fun hold(app: SelectedApp) {
        if (app != heldApp) heldApp?.discard()
        heldApp = app
    }

    /**
     * Handles a helper result where the user installed the target app outside Morphe.
     *
     * Reached in simple mode too, where the installed source is otherwise hidden: the helper is
     * opt-in and the hand-off was confirmed, so the app store is the whole point of the request.
     */
    override fun onHelperInstalledAppChosen(packageName: String) =
        takeApk({ apkInstalledByHelper(packageName) }) { startPatchingInPatchMode(it) }

    /** The APK of [packageName] as a helper had it installed, null where the hand-off ends without one. */
    private suspend fun apkInstalledByHelper(packageName: String): SelectedApp.Local? {
        val pending = session?.packageName
        if (pending != null && pending != packageName) {
            // The helper answered about an app the user never asked to patch
            messages.show(R.string.home_apk_helper_wrong_package)
            advanceTo(Screen.ApkSource())
            return null
        }

        // A hand-off through an app store can outlive Morphe, so the flow is rebuilt from the
        // bundle data. Unknown packages are refused because without their compatible versions
        // there is nothing left to check the installed build against
        if (pending == null) {
            if (compatibleVersions.value?.containsKey(packageName) != true) {
                messages.show(R.string.home_apk_helper_installed_unavailable)
                return null
            }
            session = sessionFor(packageName)
                .copy(savedApk = withContext(Dispatchers.IO) { localApkSources.saved(packageName) })
        }

        val source = withContext(Dispatchers.IO) { localApkSources.installed(packageName) }
        applyInstalledAppSource(source)
        val installed = session?.installedApk

        // An app store hands out the newest build, which is regularly one no bundle covers
        if (installed == null) {
            messages.show(
                if (source.apk == null) {
                    R.string.home_apk_helper_installed_unavailable
                } else {
                    R.string.home_apk_helper_installed_incompatible
                }
            )
        }
        // Continuing here would swallow the warning shown beside the installed app when its
        // certificate could not be read, so that case goes back to the user, as every one without
        // an APK does: the remaining sources stay one tap away
        if (installed == null || installed.patchStateUnknown) {
            advanceTo(Screen.ApkSource())
            return null
        }
        return copyOfInstalled(packageName, installed)
    }

    /**
     * Patches the installed app [item] with universal patches.
     * Extracts the APK (or packs splits into an archive) and sends it through the patch flow.
     */
    fun useInstalledApp(item: InstalledAppPickerItem) {
        session = session?.copy(appName = item.label)
        takeApk({ copyOfInstalled(item.packageName, item.info) }) { app ->
            // Only unpatched installs are listed - skip the file checks.
            // Version/versionCode check still runs via processSelectedApp.
            processSelectedApp(app, skipFileChecks = true)
        }
    }

    /** Starts a run of its own for the APK at [uri], which another app shared. */
    fun startForSharedApk(uri: Uri) = startAfresh { useApk(uri) }

    override fun useApk(uri: Uri?) {
        if (uri == null) return
        // A file shared to the app starts a run of its own, and so does one that comes back to the
        // app after the system had ended it
        if (session == null) session = sessionForAnyApp(name = "")
        takeApk({ apkAt(uri) }) { app ->
            processSelectedApp(app, apkCertificates = pickedApk?.certificates)
        }
    }

    /** The APK at [uri], null where it is no APK to patch. */
    private suspend fun apkAt(uri: Uri): SelectedApp.Local? {
        when (val result = apks.load(uri)) {
            is ApkLoadResult.Success -> {
                pickedApk = result
                // A run for any app is named by the section it started from until the file
                // says which app it is, as an installed app names it by its label
                session = session?.let { current ->
                    if (current.packageName == null) {
                        current.copy(appName = appNameFor(result.app.packageName))
                    } else current
                }
                return result.app
            }
            is ApkLoadResult.Unreadable -> messages.show(R.string.home_invalid_apk_unreadable)
            is ApkLoadResult.NotAnApk -> messages.show(R.string.home_invalid_apk_not_an_apk)
            is ApkLoadResult.AlreadyPatched -> messages.show(R.string.home_invalid_apk_already_patched)
            is ApkLoadResult.IoError -> messages.show(R.string.home_invalid_apk_io_error)
        }
        return null
    }

    override fun useSavedApk() {
        val packageName = session?.packageName ?: return
        val saved = session?.savedApk ?: return
        takeApk(
            load = {
                val app = withContext(Dispatchers.IO) { apks.useSaved(packageName, saved) }
                if (app == null) messages.show(R.string.home_app_info_repatch_no_original_apk)
                app
            }
        ) { app ->
            // Saved file may be signed with our keystore - skip signature check.
            // Version/versionCode check still runs via processSelectedApp.
            processSelectedApp(app, skipFileChecks = true)
        }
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
        val appName = session?.appName.orEmpty()
        // Validate package name if expected (known-app flow sets the session's package)
        val expectedPackage = session?.packageName
        if (expectedPackage != null && selectedApp.packageName != expectedPackage) {
            // The run goes on with another file, so it is kept until the user goes back from it
            showProblem(ApkProblem.WrongPackage(expectedPackage, appName, actualPackage = selectedApp.packageName))
            return
        }

        // Native code the device cannot run fails the install only after the whole run, so it is
        // asked about before anything else of the file. Still allowed, as the app may be meant
        // for another device
        if (selectedApp is SelectedApp.Local && !skipFileChecks && !abiAccepted) {
            val foreignAbis = ApkArchitectureResolver.abisForeignToDevice(selectedApp.file)
            if (foreignAbis.isNotEmpty()) {
                showProblem(
                    ApkProblem.ForeignAbi(
                        packageName = selectedApp.packageName,
                        appName = appName,
                        apkAbis = foreignAbis,
                        deviceAbis = Build.SUPPORTED_ABIS.toList()
                    )
                )
                return
            }
        }

        // Warn when the selected file is a split APK while the bundle requires a full APK.
        // This must happen BEFORE signature verification - split archives (.apkm/.apks/.xapk)
        // are not valid APKs so PackageManager cannot read their signature, which would cause
        // a false "invalid signature" warning instead of the correct "split APK" one.
        if (selectedApp is SelectedApp.Local && !skipFileChecks) {
            val requiredApkFileType = appMetadata[selectedApp.packageName]?.apkFileType

            val isSplitFile = SplitArchive.isSplitArchive(selectedApp.file)

            if (isSplitFile && requiredApkFileType?.isApk == true && requiredApkFileType.isRequired) {
                showProblem(ApkProblem.SplitArchive(selectedApp.packageName, appName))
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
                showProblem(
                    ApkProblem.InvalidSignature(
                        packageName = selectedApp.packageName,
                        appName = appName,
                        expectedCertificates = declared.orEmpty(),
                        apkCertificates = certificates
                    )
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
            endRun()
            return
        }

        // Show the unsupported-version warning when:
        //   - version-specific patches exist for this package (incompatible list is non-empty)
        //   - BUT none of them match this APK version (compatible list is empty)
        // Universal patches do not suppress this warning - the user should still be informed
        // that the APK version is not officially supported.
        // Note: experimental versions are compatible (they pass the version check) but show an
        // additional "Experimental" badge in the warning.
        if (support.isMismatch) {
            showProblem(unsupportedVersion(selectedApp, support.isExperimental))
            return
        }

        // Experimental check is independent - a version can be experimental AND compatible.
        // If it is, show the appropriate warning for the sources marking it so:
        // - Experimental mode ON → ExperimentalVersion, once per app, since the
        //   patches warn inside the app about every new experimental version from then on
        // - Experimental mode OFF → UnsupportedVersion
        if (support.isExperimental) {
            val experimentalEnabledUids = prefs.bundleExperimentalVersionsEnabled.getBlocking()
            val isExperimentalModeEnabled = support.experimentalUids.any { uid ->
                uid.toString() in experimentalEnabledUids
            }
            val confirmed = isExperimentalModeEnabled &&
                    selectedApp.packageName in prefs.experimentalVersionsConfirmed.get()
            if (!confirmed) {
                showProblem(
                    if (isExperimentalModeEnabled) {
                        ApkProblem.ExperimentalVersion(selectedApp.packageName, appName)
                    } else {
                        unsupportedVersion(selectedApp, isExperimental = true)
                    }
                )
                return
            }
        }

        // Patches exist and are applicable → proceed.
        // For root-capable devices, we must know the patch mode BEFORE patching
        // because it is the install target patches declare their availability against.
        // Ask for it so the user can choose.
        // For non-root devices, just proceed - installer selection happens after patching.
        startPatchingInPatchMode(selectedApp)
    }

    /**
     * The way out of a version the sources do not stand behind: what the user picked, and the
     * versions they can go for instead.
     */
    private fun unsupportedVersion(
        selectedApp: SelectedApp,
        isExperimental: Boolean
    ): ApkProblem.UnsupportedVersion {
        // A chosen source answers for the APK alone
        val chosenBundleUid = chosenBundleUidFor(selectedApp)
        val offered = versionsOf(selectedApp.packageName).offered()
            .let { all -> all.filter { it.bundleUid == chosenBundleUid }.ifEmpty { all } }

        return ApkProblem.UnsupportedVersion(
            packageName = selectedApp.packageName,
            appName = session?.appName.orEmpty(),
            version = selectedApp.version ?: "unknown",
            versionCode = selectedApp.versionCode,
            recommendedVersion = offered.recommended(),
            compatibleVersions = offered,
            isExperimental = isExperimental
        )
    }

    /** Puts the run on hold for [problem], whose screen decides how it goes on. */
    private fun showProblem(problem: ApkProblem) = advanceTo(Screen.RunProblem(problem))

    /**
     * User chose to patch the held APK despite [problem]. An unsupported version patches with the
     * patches that declare other versions, while an experimental one is supported and only
     * flagged as such in the patch bundle.
     */
    fun proceedDespite(problem: ApkProblem) = moveOn {
        val app = heldApp ?: return@moveOn
        when (problem) {
            is ApkProblem.SplitArchive -> processSelectedApp(app, skipFileChecks = true)
            is ApkProblem.ForeignAbi -> processSelectedApp(app, abiAccepted = true)
            // Skips the remaining checks (version, bundle) and routes directly to patching
            is ApkProblem.InvalidSignature -> startPatchingInPatchMode(app)
            is ApkProblem.UnsupportedVersion -> startPatchingInPatchMode(app, allowIncompatible = true)
            is ApkProblem.ExperimentalVersion -> {
                prefs.experimentalVersionsConfirmed.update(prefs.experimentalVersionsConfirmed.get() + app.packageName)
                startPatchingInPatchMode(app)
            }
            // Neither leaves anything to patch
            is ApkProblem.NoCompatibleVersions, is ApkProblem.WrongPackage -> Unit
        }
    }

    /**
     * Moves the run on with [step] while the screen that asked for it stays up, for the next one
     * to take its place or the run to end. Further answers to it are ignored until then.
     */
    private fun moveOn(step: suspend () -> Unit) {
        if (stepJob?.isActive == true) return
        stepJob = scope.launch { step() }
    }

    /**
     * Starts patching in the mode the run is set up for. A rooted device asks for it first or
     * follows its patch mode, while anywhere else the build is a standard one.
     */
    private suspend fun startPatchingInPatchMode(selectedApp: SelectedApp, allowIncompatible: Boolean = false) {
        session = session?.copy(allowIncompatible = allowIncompatible)
        if (installerManager.promptsBeforePatching()) {
            question = PatchFlowQuestion.InstallMode
            return
        }
        session = session?.copy(useMount = installerManager.mountsByDefault())
        startPatchingWithApp(selectedApp)
    }

    /**
     * Called when the user selects a patch mode before patching.
     * Starts patching with the patches that mode has.
     */
    fun chooseInstallMode(useMount: Boolean) = moveOn {
        val app = heldApp ?: return@moveOn
        session = session?.copy(useMount = useMount)
        startPatchingWithApp(app)
    }

    /**
     * Leaves the [question] unanswered. The run goes back to the screen it came up on, and is given
     * up where it had none yet.
     */
    fun dismissQuestion() {
        // The step that answers it may still be suspended (planning, checking for bundle updates);
        // turning the question down must stop it from handing the run to the patcher
        stepJob?.cancel()
        pendingPatchAction = null
        question = null
        if (steps.isEmpty) endRun()
    }

    /** Starts patching the held [selectedApp], as [RunPlanner] decides it goes on. */
    private suspend fun startPatchingWithApp(selectedApp: SelectedApp, picked: PickedConfiguration? = null) {
        val run = session ?: return
        val plan = runPlanner.plan(
            RunRequest(
                app = selectedApp,
                useMount = run.useMount,
                allowIncompatible = run.allowIncompatible,
                bundleUid = chosenBundleUidFor(selectedApp),
                versionPicked = run.versionPicked,
                repatchPackageName = run.repatchPackageName,
                picked = picked
            )
        )
        when (plan) {
            RunPlan.NoPatches -> {
                messages.show(R.string.home_no_patches_available)
                endRun()
            }

            is RunPlan.Expert -> {
                patchChoice = PatchSelectionEditor(
                    scope = scope,
                    messages = messages,
                    panel = selectionPanel,
                    packageName = selectedApp.packageName,
                    appName = run.appName,
                    allBundles = plan.allBundles,
                    mutedSources = plan.mutedSources,
                    leadingBundleUid = plan.leadingBundleUid,
                    savedSelection = plan.patches,
                    savedOptions = plan.options,
                    changes = plan.changes,
                    allowIncompatible = run.allowIncompatible,
                    target = plan.target
                )
                advanceTo(Screen.PatchChoice())
            }

            is RunPlan.ChooseSource -> askForSource(selectedApp.packageName, plan.candidates)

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
        val run = Screen.Patcher(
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
                useMount = session?.useMount == true
            )
        )
        // The patcher deletes the file from here on
        heldApp = null
        // A run started from an app's information ends back on the app list, where its card tells how it
        // went. One over by now leaves its screen as well, since the new one patches in the same folder
        navigator.replace(run) { it in steps || it is Screen.InstalledAppInfo || it is Screen.Patcher }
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
        cancel()
        session = sessionFor(run.selectedApp.packageName, run.targetPackageName)
            .copy(useMount = run.useMount, allowIncompatible = run.allowIncompatible)
        hold(run.selectedApp)
        moveOn {
            startPatchingWithApp(
                run.selectedApp,
                picked = run.takeIf { it.selectedByHand }?.let { PickedConfiguration(it.selectedPatches, it.options) }
            )
        }
    }

    /**
     * Called when the user confirms the patches picked by hand. Persists the final selection
     * and options, then navigates to the patcher.
     */
    override fun confirmPatches() = moveOn {
        val choice = patchChoice ?: return@moveOn
        val selectedApp = heldApp ?: return@moveOn
        val bundles = choice.bundles
        val scope = bundles.mapTo(mutableSetOf()) { it.uid }
        val finalPatches = choice.runSelection
        val finalOptions = choice.options
        val allowIncompatible = choice.allowIncompatible
        // Strip UI-only empty strings (fields cleared via ✕) so the patcher engine
        // receives null / no key for those options and falls back to its own default,
        // rather than receiving a literal empty string.
        val patcherOptions = finalOptions.sanitizeForPatcher()

        // A path that leads nowhere fails the run, and by then the selection is gone and the
        // option it belongs to is out of reach. So it is asked about while the selection is
        // still open and the value can be fixed or dropped on the spot
        val failures = withContext(Dispatchers.IO) {
            validateOptionPaths(patcherOptions.restrictTo(finalPatches), bundles, selectedApp.packageName)
        }

        choice.reportUnreadablePaths(failures)
        if (failures.isNotEmpty()) return@moveOn

        // Saved before patching runs so a long selection survives a failed run, under the install
        // the run will save it to anyway. A copy yet to be built has none, and writing it to the
        // app instead would hand the app the copy's patches. Only the bundles offered are covered
        // by this selection, so bundles that were disabled or held back at patch time keep
        // whatever the user saved for them earlier. Simple mode starts the selection without
        // what is saved, and would replace it with the few patches picked there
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
    }

    /**
     * Guard entry-point for all patching flows.
     * Asks first when a source has an update left to download, see
     * [PatchBundleRepository.pendingUpdates],
     * so the user can choose to update patches first or patch anyway.
     * Otherwise, runs [action] immediately.
     */
    private suspend fun guardPatching(action: suspend () -> Unit) {
        // Check available storage first - low disk space is the most common cause of
        // cryptic "file not found" errors and corrupt output APKs during patching.
        val freeBytes = StatFs(app.filesDir.absolutePath).availableBytes
        if (freeBytes < LOW_DISK_SPACE_THRESHOLD_BYTES) {
            pendingPatchAction = action
            question = PatchFlowQuestion.LowDiskSpace(freeBytes)
            return
        }
        guardOutdatedPatches(action)
    }

    // The outdated patches check of guardPatching, which the low disk space warning resumes into
    private suspend fun guardOutdatedPatches(action: suspend () -> Unit) {
        if (patchBundleRepository.pendingUpdates.value.isNotEmpty()) {
            pendingPatchAction = action
            question = PatchFlowQuestion.OutdatedPatches
        } else {
            action()
        }
    }

    // Takes the patching a guard question held back, which the question stays up for until it moves on
    private fun takePendingPatchAction(): (suspend () -> Unit)? =
        pendingPatchAction.also { pendingPatchAction = null }

    /**
     * User chose to update patches first, then automatically continue patching. The update can
     * take a while with nothing to show for it, so the question does not wait on it.
     */
    fun updateAndPatch() {
        val action = takePendingPatchAction() ?: return
        question = null
        moveOn {
            // User explicitly requested update - bypass the auto updates setting and wait for completion
            patchBundleRepository.updateCheckAndAwait(allowUnsafeNetwork = true)
            action()
        }
    }

    /**
     * User chose to patch with the currently cached patches despite the updates waiting.
     */
    fun patchWithoutUpdate() {
        val action = takePendingPatchAction() ?: return
        moveOn(action)
    }

    /**
     * User chose to proceed with patching despite low disk space.
     * Continues to the outdated patches check if applicable, then launches the action.
     */
    fun patchOnLowDiskSpace() {
        val action = takePendingPatchAction() ?: return
        moveOn { guardOutdatedPatches(action) }
    }

    /**
     * Resolve download redirect.
     */
    private fun resolveDownloadRedirect() {
        val current = session ?: return
        val packageName = current.packageName ?: return
        val version = current.requestedVersion
        val target = downloadTarget(current)

        // Marks the destination as unknown, which is what the screen waits on before it can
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
            stockInstallRequired = current.lacksMountTarget,
            webSearchUrl = downloadUrlResolver.apiSearchUrl(packageName, requestedVersion, downloadTarget(current)),
            fallbackWebUrl = downloadUrlResolver.webSearchUrl(packageName, requestedVersion)
        )
    }

    override fun onHelperApkReceived(uri: Uri) = useApk(uri)

    override fun openDownload() {
        steps.open(Screen.ApkDownload())
        resolveDownloadRedirect()
    }

    override fun leaveForDownload(handOff: (url: String) -> Boolean) {
        val current = session ?: return
        val urlToOpen = current.downloadUrl ?: return

        if (handOff(urlToOpen)) {
            current.packageName?.let(downloadedApk::expect)
            steps.open(Screen.ApkFile())
        } else {
            Log.w(LOG_TAG, "Failed to open URL")
            messages.show(R.string.sources_management_failed_to_open_url)
        }
    }

    /** Starts the flow for [appName], an app no source names, at picking its APK. */
    fun startForAnyApp(appName: String) = startAfresh {
        session = sessionForAnyApp(appName)
        patcherProcesses.startAhead()
        advanceTo(Screen.ApkFile())
    }

    /** Lists the installed apps to patch one of, for a run of any app. */
    fun openInstalledApps() = steps.open(Screen.InstalledApps)

    /** Gives up the run being set up, the APK held for it and the screens it went through included. */
    private fun endRun() {
        downloadRedirectJob?.cancel()
        downloadedApk.clear()
        close()
        session = null
        question = null
        sourceQuestion = null
        patchChoice = null
        steps.closeAll()
    }

    /** Gives up the run wherever it is, for the user to start afresh. */
    fun cancel() {
        stepJob?.cancel()
        apkJob?.cancel()
        pendingPatchAction = null
        endRun()
    }

    /** Deletes the APK held for a run, as nothing is left to patch it. */
    fun close() {
        heldApp?.discard()
        heldApp = null
    }
}

/** Deletes the file of a picked APK that was copied for the run alone. */
private fun SelectedApp.discard() {
    if (this is SelectedApp.Local && temporary) file.delete()
}
