/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/ui/viewmodel/PatcherViewModel.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.ui.viewmodel

import android.app.Application
import android.content.Intent
import android.content.pm.PackageInfo
import android.net.Uri
import android.os.Bundle
import android.os.ParcelUuid
import android.os.PowerManager
import android.util.Log
import androidx.activity.result.ActivityResult
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.autoSaver
import androidx.compose.runtime.setValue
import androidx.core.os.BundleCompat
import androidx.lifecycle.*
import androidx.lifecycle.viewmodel.compose.SavedStateHandleSaveableApi
import androidx.lifecycle.viewmodel.compose.saveable
import androidx.work.WorkInfo
import androidx.work.WorkManager
import app.morphe.manager.R
import app.morphe.manager.data.platform.Filesystem
import app.morphe.manager.data.room.apps.installed.InstallType
import app.morphe.manager.domain.apk.ApkArchitectureResolver
import app.morphe.manager.domain.apk.ApkExportData
import app.morphe.manager.domain.apk.ApkFormFactorResolver
import app.morphe.manager.domain.apk.ExportNameFormatter
import app.morphe.manager.domain.apk.PM
import app.morphe.manager.domain.apk.SelectedApp
import app.morphe.manager.domain.apk.exportData
import app.morphe.manager.domain.apk.exportFileName
import app.morphe.manager.domain.installer.InstallerManager
import app.morphe.manager.domain.links.AppLinksManager
import app.morphe.manager.domain.links.AppLinksStatus
import app.morphe.manager.domain.manager.PatchOptionsPreferencesManager
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.domain.repository.*
import app.morphe.manager.domain.selection.PatchSelectionUtils.inSourceOrder
import app.morphe.manager.domain.selection.PatchSelectionUtils.restrictTo
import app.morphe.manager.domain.selection.PatchSelectionUtils.validatePatchOptions
import app.morphe.manager.domain.selection.RenameWarning
import app.morphe.manager.domain.selection.SavedPatchConfiguration
import app.morphe.manager.domain.selection.builtConfigurationKey
import app.morphe.manager.domain.selection.configurationKey
import app.morphe.manager.domain.selection.declaresPackageName
import app.morphe.manager.domain.selection.patchDeclaresPackageName
import app.morphe.manager.domain.selection.producesClone
import app.morphe.manager.domain.worker.PatcherWorker
import app.morphe.manager.domain.worker.WorkerRepository
import app.morphe.manager.notification.OngoingContent
import app.morphe.manager.notification.UpdateNotificationDelivery
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.patcher.patch.PatchBundleInfo
import app.morphe.manager.patcher.patch.PatchBundleInfo.Extensions.otherBuildPatchesByUid
import app.morphe.manager.patcher.patch.PatchBundleInfo.Extensions.patchNamesByUid
import app.morphe.manager.patcher.patch.PatchBundleInfo.Extensions.patchesByName
import app.morphe.manager.patcher.patch.PatchBundleInfo.Extensions.patchesLeftOutByUid
import app.morphe.manager.patcher.patch.PatchLockState
import app.morphe.manager.patcher.patch.PatchSourceRef
import app.morphe.manager.patcher.patch.PathValidationResult
import app.morphe.manager.patcher.patch.installerTypeFor
import app.morphe.manager.patcher.patch.validateOptionPaths
import app.morphe.manager.patcher.patch.withoutFailingPaths
import app.morphe.manager.patcher.progress.PatchRunLog
import app.morphe.manager.patcher.progress.PatchRunProgress
import app.morphe.manager.patcher.progress.PatchRunReport
import app.morphe.manager.patcher.progress.State
import app.morphe.manager.patcher.progress.Step
import app.morphe.manager.patcher.progress.StepProgressProvider
import app.morphe.manager.patcher.progress.toLogText
import app.morphe.manager.service.ForegroundWork
import app.morphe.manager.ui.model.*
import app.morphe.manager.ui.model.navigation.PatcherInput
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.util.*
import app.morphe.patcher.apk.ApkManifest
import app.morphe.patcher.apk.SplitArchive
import app.morphe.patcher.patch.ApkArchitecture
import app.morphe.patcher.patch.FormFactor
import app.morphe.patcher.patch.InstallerType
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Log lines the error page already spells out field by field in its diagnostics card, dropped
 * from the log it falls back to so the same values are not read twice.
 */
private val SummarisedLogPrefixes = listOf(
    PatchRunLog.PREFIX_BUILD,
    PatchRunLog.PREFIX_DEVICE,
    PatchRunLog.PREFIX_SOURCE
)

/**
 * @param installer The installer of the screen showing this run. The patched APK goes through it
 *   whether the user or the run itself starts the install, so both report on the same screen.
 */
@OptIn(SavedStateHandleSaveableApi::class)
class PatcherViewModel(
    private val input: PatcherInput,
    private val installer: InstallViewModel,
    private val app: Application,
    private val messages: UserMessages,
    private val fs: Filesystem,
    private val pm: PM,
    private val workerRepository: WorkerRepository,
    private val patchBundleRepository: PatchBundleRepository,
    private val savedConfiguration: SavedPatchConfiguration,
    private val installedAppRepository: InstalledAppRepository,
    private val prefs: PreferencesManager,
    private val patchOptionsPrefs: PatchOptionsPreferencesManager,
    private val originalApkRepository: OriginalApkRepository,
    private val installerManager: InstallerManager,
    private val appLinksManager: AppLinksManager,
    private val foregroundWork: ForegroundWork,
    updateDelivery: UpdateNotificationDelivery,
    private val savedStateHandle: SavedStateHandle
) : ViewModel(), StepProgressProvider {

    private val saveOriginalApkMutex = Mutex()

    var exportMetadata by mutableStateOf<ApkExportData?>(null)
        private set

    /**
     * The APK this run built, read once it is written. A patch may give it a name, icon or
     * package of its own, so the result is named by it rather than by the app the run started from.
     */
    var patchedPackageInfo by mutableStateOf<PackageInfo?>(null)
        private set

    /** Formatted export file name derived from [exportMetadata]. */
    val exportFileName: String by derivedStateOf {
        val data = exportMetadata ?: ApkExportData(
            appName = packageName,
            packageName = packageName,
            appVersion = version ?: UNSPECIFIED_VERSION
        )
        ExportNameFormatter.format(data)
    }
    private var appliedSelection: PatchSelection = input.selectedPatches.mapValues { it.value.toSet() }
    private var appliedOptions: Options = input.options
    private val patchedFromInstalledDevice: Boolean
        get() = (selectedApp as? SelectedApp.Local)?.fromInstalledDevice == true

    /**
     * The conflict the install has stopped at, where that is with the installed app this run was
     * patched from. Its key was bound to differ, so the user is asked about it on a page of its own
     * instead of the result showing a failure. Only one that an uninstall here clears, as the page
     * speaks of it.
     */
    val expectedConflict: InstallState.Conflict?
        get() = (installer.installState as? InstallState.Conflict)?.takeIf {
            patchedFromInstalledDevice && !usingMountInstall && it.canUninstall &&
                    it.permissionHolders.isEmpty() && it.reason == InstallConflictReason.DIFFERENT_KEY
        }

    private var currentActivityRequest: Pair<CompletableDeferred<Boolean>, String>? by mutableStateOf(
        null
    )
    val activityPromptDialog by derivedStateOf { currentActivityRequest?.second }

    private var launchedActivity: CompletableDeferred<ActivityResult>? = null
    private val launchActivityChannel = Channel<Intent>()
    val launchActivityFlow = launchActivityChannel.receiveAsFlow()

    private val _patchingFailedChannel = Channel<Unit>(Channel.CONFLATED)

    /** Fires once a run fails, for the screen to open the error on. A recreated screen does not hear it again. */
    val patchingFailedEvent: Flow<Unit> = _patchingFailedChannel.receiveAsFlow()

    /** Whether this run installs on its own, set before the install starts so the screen shows it coming. */
    var autoInstallPending by mutableStateOf(false)
        private set

    var patchingCompletedAt: Long? = null
        private set

    var patchingCompletedInForeground: Boolean = false
        private set

    var showSuccessScreen: Boolean by mutableStateOf(false)
        private set

    var isPatching: Boolean by mutableStateOf(true)
        private set

    private val selectedApp = input.selectedApp
    val packageName = selectedApp.packageName
    val version = selectedApp.version

    // Read once at most, by the preflight check that comes first while a temporary input still
    // exists, as it is gone by the time the finished run asks again
    private val apkFormFactor = viewModelScope.async(start = CoroutineStart.LAZY) {
        ApkFormFactorResolver.resolve(selectedApp, pm)
    }

    /** Whether the build is mounted over the stock app rather than installed. */
    val usingMountInstall = input.useMount

    /**
     * How the finished APK differs from the install this run was aimed at, or null when it lands
     * on that install after all. The name a patch builds under exists only once it has run, so
     * the output is the only place it can be read.
     */
    private suspend fun renameWarning(): RenameWarning? = withContext(Dispatchers.IO) {
        val target = input.targetPackageName ?: packageName
        val result = patchedApp()?.packageName ?: return@withContext null
        if (result == target) return@withContext null

        // Patches rename an app for reasons of their own, and a build the user never asked to
        // clone is still the app's only install however it ended up named
        if (!producedClone(result)) return@withContext null

        RenameWarning(
            targetPackageName = target,
            resultPackageName = result,
            // Asked of the device rather than the manager's records: what gets overwritten is
            // whatever holds the name, tracked here or not
            replacesExisting = pm.getPackageInfo(result) != null
        )
    }

    // Read once, by the preflight check: the run patches with the sources as they were then, and
    // a source updated while it runs must not change what it is recorded with. Not a deferred of
    // viewModelScope, as an install that outlives the screen may be the first to ask
    private var runBundles: Map<Int, PatchBundleInfo.Scoped>? = null
    private val runBundlesLock = Mutex()

    /** The sources this run drew from, scoped to the app it started from. */
    private suspend fun scopedBundles(): Map<Int, PatchBundleInfo.Scoped> = runBundlesLock.withLock {
        runBundles ?: patchBundleRepository.scopedBundleInfo(
            packageName,
            input.selectedApp.version,
            input.selectedApp.versionCode
        ) { apkFormFactor.await() }.associateBy { it.uid }.also { runBundles = it }
    }

    /**
     * Whether this run built a clone rather than the app's own install, judged the same way here
     * and where the result is recorded so the warning cannot contradict what gets stored.
     */
    private fun producedClone(
        resultPackageName: String,
        selection: PatchSelection,
        bundles: Map<Int, PatchBundleInfo.Scoped>
    ) = producesClone(
        originalPackageName = packageName,
        resultPackageName = resultPackageName,
        selection = selection,
        declaresPackageName = bundles.values::patchDeclaresPackageName
    )

    /** [producedClone] with the selection this run was built with. */
    private suspend fun producedClone(resultPackageName: String): Boolean {
        val bundles = scopedBundles()
        return producedClone(resultPackageName, sanitizeSelection(appliedSelection, bundles), bundles)
    }

    /**
     * Non-null when the saved selection names patches no enabled source offers anymore, which
     * the run is held on until the user says whether to go ahead without them.
     */
    data class MissingPatchWarningState(
        val patchNames: List<String>
    )
    var missingPatchWarning by mutableStateOf<MissingPatchWarningState?>(null)
        private set

    /** Set once the user has agreed to patch without them, so the same question is asked once. */
    private var missingPatchesAccepted = false

    /** Goes ahead with the patches that are still there, leaving out the ones that are gone. */
    fun continueWithoutMissingPatches() {
        missingPatchesAccepted = true
        missingPatchWarning = null

        viewModelScope.launch { runPreflightCheck() }
    }

    fun dismissMissingPatchWarning() {
        missingPatchWarning = null
    }

    var batteryOptimizationDialog by mutableStateOf(false)
        private set

    /** Non-null when one or more patch option paths cannot be read before patching starts. */
    var inaccessibleOptionPaths by mutableStateOf<List<PathValidationResult>?>(null)
        private set

    fun dismissInaccessibleOptionPathsError() {
        inaccessibleOptionPaths = null
    }

    /**
     * Drops the option values behind the failing paths and resumes the check, so a run whose
     * files are gone for good goes on with the defaults the patches declare.
     */
    fun clearInaccessibleOptionPaths() {
        val failures = inaccessibleOptionPaths.orEmpty()
        inaccessibleOptionPaths = null
        appliedOptions = appliedOptions.withoutFailingPaths(failures)

        viewModelScope.launch {
            // Options simple mode keeps in its settings would hand the same paths to its next run
            if (!input.selectedByHand) {
                failures.forEach { failure ->
                    patchOptionsPrefs.clearOptionValue(packageName, failure.patchName, failure.optionKey)
                }
            }

            runPreflightCheck()
        }
    }

    /**
     * Set when a bundle requires a newer morphe-patcher than the one bundled in this version of
     * Morphe, which leaves nothing to run. The page that says so takes the place of the run's.
     */
    var managerOutdated by mutableStateOf<Screen.ManagerOutdated?>(null)
        private set

    /**
     * Called when the user acknowledges the storage permission warning and chooses
     * to proceed anyway (e.g. after granting MANAGE_EXTERNAL_STORAGE in settings
     * and returning to the app, or if they believe the path is accessible).
     * Re-validates paths on IO dispatcher before starting the worker - if the
     * user actually granted the permission, the paths will now be readable.
     */
    fun retryAfterPermission() {
        inaccessibleOptionPaths = null
        viewModelScope.launch {
            runPreflightCheck()
        }
    }

    /**
     * Called when the user dismisses the battery optimization pre-flight dialog.
     * Marks the preference so the dialog is never shown again and resumes the preflight check.
     */
    fun onBatteryOptimizationDialogResult() {
        viewModelScope.launch {
            prefs.batteryOptimizationRequested.update(true)
            batteryOptimizationDialog = false
            runPreflightCheck()
        }
    }

    private var apkArchitecture: ApkArchitecture? = null

    /**
     * The device the patched APK is built for when it is neither a phone nor this device, which an
     * install here may take and still not start. Null for every other build.
     *
     * The APK is read only for an app the sources give a build for another device, which spares
     * nearly every run. The output is read rather than the input, which a temporary run has
     * deleted by now.
     */
    private suspend fun resolveForeignFormFactor(): FormFactor? {
        val device = pm.deviceFormFactor()
        val declared = patchBundleRepository.awaitSnapshot().appMetadata[packageName]?.formFactors.orEmpty()
        if (declared.none { it.isForeignTo(device) }) return null
        return ApkFormFactorResolver.resolve(outputFile)?.takeIf { it.isForeignTo(device) }
    }

    // A phone build runs on the other devices well enough to install, so only the reverse counts
    private fun FormFactor.isForeignTo(device: FormFactor) = this != FormFactor.MOBILE && this != device

    /**
     * Patches the sources declare unavailable for [installerType] that the run left out, so the
     * finished app can name what it was built without instead of leaving the user to spot the
     * missing patch. One the user picked regardless of the install target is built in, so not named.
     */
    private suspend fun unavailablePatchNames(installerType: InstallerType): List<String> {
        // Kept once resolved, because the input a temporary APK was read from is gone by the time
        // the install target changes and the list is asked for again
        val architecture = apkArchitecture
            ?: ApkArchitectureResolver.resolve(selectedApp, pm).also { apkArchitecture = it }

        return scopedBundles().values
            .asSequence()
            .flatMap { bundle ->
                val selected = appliedSelection[bundle.uid].orEmpty()
                bundle.patches.filter { it.name !in selected }
            }
            .filter { it.lockState(installerType, architecture) is PatchLockState.LockedOff }
            .map { it.displayName }
            .distinct()
            .sorted()
            .toList()
    }

    private suspend fun collectSelectedBundleMetadata(): List<PatchSourceRef> {
        val snapshot = patchBundleRepository.awaitSnapshot()
        val globalBundles = snapshot.enabledInfo
        val scopedBundles = scopedBundles()
        val sanitizedSelection = sanitizeSelection(appliedSelection, scopedBundles)
        val displayNames = snapshot.sources.associate { it.uid to it.displayTitle }

        return sanitizedSelection.inSourceOrder(displayNames.keys.toList()).keys.mapNotNull { uid ->
            val name = (displayNames[uid] ?: scopedBundles[uid]?.name ?: globalBundles[uid]?.name)
                ?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            PatchSourceRef(
                name = name,
                version = globalBundles[uid]?.version?.takeIf { it.isNotBlank() }
            )
        }.distinctBy { it.name }
    }

    /** The page on why [failure] came about, opened as soon as patching fails and from a failed install. */
    suspend fun failurePage(failure: PatcherFailure): Screen.RunFailure {
        val message = when (failure) {
            PatcherFailure.PATCHING -> failureDetails
            PatcherFailure.INSTALL -> (installer.installState as? InstallState.Error)?.message.orEmpty()
        }
        return Screen.RunFailure(failure, buildErrorInfo(), message)
    }

    /** Collects the app and bundle metadata the error is reported with. */
    private suspend fun buildErrorInfo(): PatcherErrorInfo {
        // Read from what the run started with, since a failed run leaves no output APK to name
        val label = withContext(Dispatchers.IO) {
            runCatching {
                when (val selected = selectedApp) {
                    // Read from the manifest, so a split archive is not unpacked for its base module
                    is SelectedApp.Local -> ApkManifest.of(selected.file, resolveLabel = true).label
                    else -> pm.getPackageInfo(packageName)?.let { with(pm) { it.label() } }
                }
            }.getOrNull()
        }
        val bundles = collectSelectedBundleMetadata()
        return PatcherErrorInfo(
            // A temporary input is gone once its run has ended well, by when the build is named
            appName = label ?: exportMetadata?.appName ?: packageName,
            packageName = packageName,
            appVersion = version ?: UNSPECIFIED_VERSION,
            patchCount = patchCount,
            failedPatch = failedPatch,
            bundles = bundles,
            stripsNativeLibs = prefs.stripUnusedNativeLibs.get()
        )
    }

    /** [patchedPackageInfo], read from the APK the first time it is asked for. */
    private suspend fun patchedApp(): PackageInfo? =
        patchedPackageInfo ?: withContext(Dispatchers.IO) { pm.getPackageInfo(outputFile) }
            ?.also { withContext(Dispatchers.Main) { patchedPackageInfo = it } }

    private suspend fun ensureExportMetadata() {
        if (exportMetadata != null) return
        // Parsing the patched APK stalls a frame, and export reaches here from the main thread
        val metadata = withContext(Dispatchers.IO) {
            patchedApp()?.let { builtApp(it).exportData }
        } ?: return
        withContext(Dispatchers.Main) {
            exportMetadata = metadata
        }
    }

    /** [exportFileName] once the metadata it is built from has been read, for a name used at once. */
    suspend fun resolvedExportFileName(): String {
        ensureExportMetadata()
        return exportFileName
    }

    private val tempDir = savedStateHandle.saveable(key = "tempDir") {
        fs.uiTempDir.resolve("installer").also {
            it.deleteRecursively()
            it.mkdirs()
        }
    }

    private var _inputFile: File? = null
    var inputFile: File?
        get() = _inputFile
        set(value) { _inputFile = value }

    /**
     * True when [inputFile] is owned by this VM and safe to drop after install.
     */
    val inputFileIsDisposable: Boolean
        get() {
            val file = inputFile ?: return false
            // Files under originalApksDir back the repatch flow and outlive this VM.
            val savedOriginalsRoot = fs.originalApksDir.absolutePath + File.separator
            return !file.absolutePath.startsWith(savedOriginalsRoot) &&
                    (selectedApp as? SelectedApp.Local)?.temporary == true
        }

    val outputFile = tempDir.resolve("output.apk")

    // What the worker patches with, short of the patches the user agreed to go on without
    private var runSelection by mutableStateOf(input.selectedPatches)

    val patchCount get() = runSelection.values.sumOf { it.size }

    private val restoredProgress: Bundle? = savedStateHandle[KEY_PROGRESS]

    /**
     * Step, log and progress state of this run. Shared with the patching screens through
     * `PatchProgressSource` so the batch queue can render the very same UI, and restored from
     * [SavedStateHandle] when the process was killed while the worker kept going.
     */
    val patchRun = PatchRunProgress(
        context = app,
        scope = viewModelScope,
        totalPatches = patchCount,
        splitStepActive = initialSplitRequirement(input.selectedApp),
        restoredSteps = restoredProgress?.let {
            BundleCompat.getParcelableArrayList(it, KEY_STEPS, Step::class.java)
        },
        restoredCompletedPatches = restoredProgress?.getInt(KEY_COMPLETED_PATCHES) ?: 0,
        restoredFailedPatch = restoredProgress?.getString(KEY_FAILED_PATCH)
    )

    /** The patch the run failed on, null while none has. */
    val failedPatch: String? get() = patchRun.state.value.failedPatch

    /** What the failed step reported, empty while the run has not failed or where it said nothing. */
    val failureMessage: String
        get() = patchRun.state.value.steps.firstOrNull { it.state == State.FAILED }?.message.orEmpty()

    /**
     * The error as its page spells it out. A failed step that says nothing falls back to
     * the patching log, so the user always has something to act on.
     */
    private val failureDetails: String
        get() = failureMessage.ifBlank {
            patchRun.report().log
                .filterNot { [_, message] -> SummarisedLogPrefixes.any { message.startsWith(it) } }
                .toLogText()
        }

    private val workManager = WorkManager.getInstance(app)
    val patcherSucceeded: StateFlow<Boolean?>
        field = MutableStateFlow<Boolean?>(null)

    /**
     * What the run logged, taken once it is over: a patch may warn up to its last moment. Null
     * until then, and for a run whose log died with its process.
     */
    var runReport: PatchRunReport? by mutableStateOf(null)
        private set

    private var observeWorkerJob: Job? = null

    private var patcherWorkerId: ParcelUuid?
        get() = savedStateHandle["patcher_worker_id"]
        set(value) {
            if (value == null) {
                savedStateHandle.remove<ParcelUuid>("patcher_worker_id")
            } else {
                savedStateHandle["patcher_worker_id"] = value
            }
        }

    private val succeeded = patcherSucceeded.filter { it == true }

    /** The sources the app was patched from, named on the success screen. */
    val patchSources: StateFlow<List<PatchSourceRef>> = succeeded
        .map { collectSelectedBundleMetadata() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** [resolveForeignFormFactor], read once the patched APK is there. */
    val foreignFormFactor: StateFlow<FormFactor?> = succeeded
        .map { resolveForeignFormFactor() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * [unavailablePatchNames] for the install the run builds for. Read while the screen is up
     * rather than at the run's end, which a temporary input does not live to see.
     */
    val excludedPatches: StateFlow<List<String>> =
        flow { emit(unavailablePatchNames(installerTypeFor(usingMountInstall))) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * The web link selection of the app the run was installed as, null until [refreshAppLinks]
     * reads it. Re-signing drops the verified links of the original publisher, so the finished
     * app says where they open now.
     */
    var appLinksStatus by mutableStateOf<AppLinksStatus?>(null)
        private set

    /** Reads the link selection of [installedPackageName], which the system screen changes too. */
    fun refreshAppLinks(installedPackageName: String) {
        viewModelScope.launch { appLinksStatus = appLinksManager.getStatus(installedPackageName) }
    }

    /** Patch sources collected during preflight, forwarded to the worker for logging. */
    private var patchSourcesForLog: List<PatchSourceRef> = emptyList()

    /** True when the current patching step has been running for over a minute. */
    val showLongStepWarning: StateFlow<Boolean> = patchRun.showLongStepWarning

    /** Notification and tour prompts raised after a successful install or export. */
    val postPatchPrompts = PostPatchPrompts(prefs, updateDelivery, viewModelScope)

    init {
        restoreOutcome()

        // The pipeline and the outcome survive process death, so a run that continued in the
        // worker while the UI was gone comes back exactly where it was left
        savedStateHandle.setSavedStateProvider(KEY_PROGRESS) {
            val run = patchRun.state.value
            Bundle().apply {
                putParcelableArrayList(KEY_STEPS, ArrayList(run.steps))
                putInt(KEY_COMPLETED_PATCHES, run.completedPatches)
                putString(KEY_FAILED_PATCH, run.failedPatch)
                putBoolean(KEY_SUCCESS_SCREEN, showSuccessScreen)
                patcherSucceeded.value?.let { putBoolean(KEY_SUCCEEDED, it) }
            }
        }

        val existingId = patcherWorkerId?.uuid
        if (existingId != null) {
            observeWorker(existingId)
        } else {
            viewModelScope.launch { runPreflightCheck() }
        }
        patchRun.startStallWatch()
    }

    /**
     * Puts back the outcome of a run that had already finished when the process was killed.
     * Without it the screen resumes in its in-progress state and only catches up once [WorkInfo]
     * arrives, which is what makes a long-finished run flick past the log screen on the way to
     * the finished one.
     */
    private fun restoreOutcome() {
        val progress = restoredProgress ?: return
        if (!progress.containsKey(KEY_SUCCEEDED)) return

        patcherSucceeded.value = progress.getBoolean(KEY_SUCCEEDED)
        showSuccessScreen = progress.getBoolean(KEY_SUCCESS_SCREEN)
        isPatching = false
        if (patcherSucceeded.value == true) viewModelScope.launch { patchedApp() }
    }

    /**
     * Runs the checks that stand between the screen and the worker, and starts the run when they
     * all pass. Nothing runs while the user answers one, so the screen is held back until it does.
     */
    private suspend fun runPreflightCheck() {
        isPatching = true
        patchRun.resumeBeforeStart()

        if (preflight()) return

        isPatching = false
        patchRun.holdBeforeStart()
    }

    /** The preflight checks themselves. False when one of them put a question on screen. */
    private suspend fun preflight(): Boolean {
        // Checked by name alone: a source that is gone, or one that dropped every patch picked
        // from it, is exactly the case a fallback to the picked names would hide
        val scopedBundles = scopedBundles()
        val missing = input.selectedPatches.mapValues { [uid, patches] ->
            patches - scopedBundles[uid]?.patches?.mapTo(mutableSetOf()) { it.name }.orEmpty()
        }.filterValues { it.isNotEmpty() }
        if (missing.isNotEmpty()) {
            if (!missingPatchesAccepted) {
                missingPatchWarning = MissingPatchWarningState(
                    patchNames = missing.values.flatten().distinct().sorted()
                )
                return false
            }
            runSelection = input.selectedPatches
                .mapValues { [uid, patches] -> patches - missing[uid].orEmpty() }
                .filterValues { it.isNotEmpty() }
            patchRun.setTotalPatches(patchCount)
        }

        patchSourcesForLog = collectSelectedBundleMetadata()

        // Check that all selected bundles are compatible with the patcher bundled in this
        // version of the manager. If a bundle requires a newer patcher, block and ask the user to
        // update the manager app
        val globalBundlesForCheck = patchBundleRepository.awaitSnapshot().enabledInfo
        appliedSelection.keys.forEach { uid ->
            val bundle = globalBundlesForCheck[uid] ?: return@forEach
            if (bundle.requiresNewerPatcher) {
                managerOutdated = Screen.ManagerOutdated(
                    uid = uid,
                    sourceName = bundle.name,
                    patcherVersion = bundle.patcherVersion.orEmpty()
                )
                return false
            }
        }

        // Validate any file-system paths supplied as patch options before handing off to the worker
        val pathFailures = withContext(Dispatchers.IO) {
            validateOptionPaths(appliedOptions.restrictTo(runSelection), globalBundlesForCheck.values, packageName)
        }
        if (pathFailures.isNotEmpty()) {
            inaccessibleOptionPaths = pathFailures
            return false
        }

        val powerManager = app.getSystemService(PowerManager::class.java)
        if (prefs.useExpertMode.get() && !powerManager.isIgnoringBatteryOptimizations(app.packageName) && !prefs.batteryOptimizationRequested.get()) {
            batteryOptimizationDialog = true
            return false
        }

        startWorker(appliedOptions)
        return true
    }

    // Held from the start of the run, while the screen is still up, until the original is saved
    // and an auto-install has its own hold, since both follow the worker that ends its foreground
    private var foregroundHold: ForegroundWork.Hold? = null

    private fun releaseForeground() {
        foregroundHold?.close()
        foregroundHold = null
    }

    private fun startWorker(options: Options) {
        releaseForeground()
        foregroundHold = foregroundWork.hold(
            OngoingContent(
                app.getText(R.string.patcher_notification_title),
                app.getText(R.string.patcher_notification_text)
            )
        )
        // The run writes a new APK over the one read before
        patchedPackageInfo = null
        val workId = launchWorker(options)
        patcherWorkerId = ParcelUuid(workId)
        observeWorker(workId)
    }

    /**
     * Save original APK file for future repatching.
     * Called after successful patching, independent of installation method.
     * For split APK archives: inputFile points to the merged mono-APK already saved to
     * originalApksDir by the worker via onMergedApkReady - this call will detect the
     * existing record and skip re-saving. A mount install keeps the archive instead, which is
     * saved here, as the stock app it restores is installed from the archive's signed splits.
     * An archive with OBB files is saved here as well, since the merged APK lacks the OBB files
     * patches read, so the worker does not keep it.
     * For regular APK files, saves the APK itself, without the native libraries a run strips.
     *
     * Thread-safe: uses mutex to prevent concurrent saves from observeWorker and persistPatchedApp.
     */
    private suspend fun saveOriginalApkIfNeeded() = saveOriginalApkMutex.withLock {
        try {
            // Determine which file to save.
            // For SelectedApp.Local with a split archive: inputFile is updated to the merged
            // mono-APK via setInputFile(merged=true) after prepareIfNeeded() completes, so
            // we always use inputFile here - it already points to the correct file.
            val fileToSave = when (val selected = input.selectedApp) {
                is SelectedApp.Local -> inputFile ?: selected.file
                else -> inputFile
            }

            if (fileToSave == null || !fileToSave.exists()) {
                Log.w(PATCHER_LOG_TAG, "File to save doesn't exist, skipping original APK save")
                return@withLock
            }

            val moveSource = (input.selectedApp as? SelectedApp.Local)?.temporary == true
            val savedFile = originalApkRepository.saveIfNotKept(
                packageName = packageName,
                sourceFile = fileToSave,
                fallbackVersion = input.selectedApp.version ?: "unknown",
                moveSource = moveSource,
                forMount = usingMountInstall
            )

            if (savedFile != null) {
                if (moveSource && !fileToSave.exists()) {
                    inputFile = null
                }
                Log.i(PATCHER_LOG_TAG, "Original APK/archive saved: ${savedFile.name}")
            }
        } catch (e: Exception) {
            // Don't fail patching if save fails
            Log.w(PATCHER_LOG_TAG, "Failed to save original APK", e)
        }
    }

    // The copy this run kept, which a later record of the same build reuses rather than copies again
    private var retainedCopy: File? = null

    /**
     * The build as it is recorded: named by the APK itself, with the selection scoped to the app
     * the run started from.
     */
    private class BuiltApp(
        val packageName: String,
        val version: String,
        val isClone: Boolean,
        val selection: PatchSelection,
        val bundles: Map<Int, PatchBundleInfo.Scoped>,
        val exportData: ApkExportData
    )

    private suspend fun builtApp(packageInfo: PackageInfo): BuiltApp {
        // Scoped to the original package name, so every applied patch is still recognized once
        // the run has built the app under a name of its own
        val bundles = scopedBundles()
        val selection = sanitizeSelection(appliedSelection, bundles)
        val isClone = producedClone(packageInfo.packageName, selection, bundles)
        val exportData = pm.exportData(packageInfo, collectSelectedBundleMetadata(), isClone, version)
        return BuiltApp(
            packageName = packageInfo.packageName,
            version = exportData.appVersion ?: UNSPECIFIED_VERSION,
            isClone = isClone,
            selection = selection,
            bundles = bundles,
            exportData = exportData
        )
    }

    private suspend fun recordBuild(built: BuiltApp, installType: InstallType) {
        retainedCopy = installedAppRepository.recordPatchedBuild(
            apk = retainedCopy?.takeIf { it.exists() } ?: outputFile,
            currentPackageName = built.packageName,
            originalPackageName = packageName,
            isClone = built.isClone,
            version = built.version,
            installType = installType,
            patchSelection = built.selection
        )
    }

    /**
     * Records the finished build as saved right away, so a build the user walks away from is not
     * lost, together with the configuration it was built with.
     */
    private suspend fun recordFinishedBuild() = withContext(NonCancellable + Dispatchers.IO) {
        val packageInfo = patchedApp() ?: run {
            Log.e(PATCHER_LOG_TAG, "Failed to read the patched APK")
            return@withContext
        }
        val built = builtApp(packageInfo)
        withContext(Dispatchers.Main) {
            exportMetadata = built.exportData
        }
        recordBuild(built, InstallType.SAVED)

        // What the user chose to patch with is kept whether the APK is, the two are separate settings
        val options = validatePatchOptions(appliedOptions, built.bundles.values.patchesByName())
        persistConfiguration(
            configurationPackageName = builtConfigurationKey(packageName, built.packageName, built.isClone),
            selection = built.selection,
            options = options,
            bundles = built.bundles
        )
        appliedSelection = built.selection
        appliedOptions = options
    }

    /** Records the build again as what an install or mount made of it. */
    suspend fun persistPatchedApp(
        currentPackageName: String?,
        installType: InstallType
    ): Boolean = withContext(NonCancellable + Dispatchers.IO) {
        // NonCancellable: this body must run to completion even if the caller's scope is
        // canceled mid-way, so the DB row never diverges from the installed APK
        val packageInfo = patchedApp() ?: currentPackageName?.let(pm::getPackageInfo)
        if (packageInfo == null) {
            Log.e(PATCHER_LOG_TAG, "Failed to resolve package info for patched APK")
            return@withContext false
        }

        // This call is safe, it will skip if already saved
        saveOriginalApkIfNeeded()

        recordBuild(builtApp(packageInfo), installType)
        true
    }

    /**
     * Stores the patches and options this run was built with under the install it produced.
     *
     * A configuration describes an install, and every install of an app keeps its own. A run that
     * produced a copy therefore leaves the one it started from untouched: what it writes is a
     * copy, taken at the moment the copy came into being.
     *
     * Only expert mode reads it back, so a run of simple mode leaves it as it is.
     */
    private suspend fun persistConfiguration(
        configurationPackageName: String,
        selection: PatchSelection,
        options: Options,
        bundles: Map<Int, PatchBundleInfo.Scoped>
    ) {
        if (!input.selectedByHand || !prefs.useExpertMode.get()) return

        savedConfiguration.save(
            configurationKey = configurationPackageName,
            selection = selection,
            scope = input.sourceScope,
            options = options,
            // Taken here as well as before patching, because a copy starts out with no snapshot of
            // its own and would flag every patch it was just built with as new
            seenPatches = bundles.values.patchNamesByUid(),
            leftOutPatches = bundles.values.patchesLeftOutByUid(input.allowIncompatible),
            otherBuildPatches = bundles.values.otherBuildPatchesByUid()
        )
    }

    override var downloadProgress by savedStateHandle.saveable(
        key = "downloadProgress",
        stateSaver = autoSaver()
    ) {
        mutableStateOf<Pair<Long, Long?>?>(null)
    }
        private set

    /**
     * True while an APK export is in progress. Observed by UI to disable the save button.
     */
    val isSaving: StateFlow<Boolean>
        field = MutableStateFlow(false)

    fun export(uri: Uri?) = viewModelScope.launch {
        uri?.let { targetUri ->
            if (isSaving.value) return@let
            isSaving.value = true
            try {
                ensureExportMetadata()
                finishExport(app.exportFileTo(outputFile, targetUri))
            } finally {
                isSaving.value = false
            }
        }
    }

    /**
     * Shared post-export logic: shows a message and raises the post-patch prompts on success.
     * The build was already recorded when the run finished, so an export records nothing.
     */
    private suspend fun finishExport(exportSucceeded: Boolean) {
        if (!exportSucceeded) {
            messages.show(R.string.saved_app_export_failed)
            return
        }

        messages.show(R.string.save_apk_success)
        delay(2.seconds)
        postPatchPrompts.trigger()
    }

    fun rejectInteraction() {
        currentActivityRequest?.first?.complete(false)
    }

    fun allowInteraction() {
        currentActivityRequest?.first?.complete(true)
    }

    fun handleActivityResult(result: ActivityResult) {
        launchedActivity?.complete(result)
    }

    private fun launchWorker(options: Options): UUID =
        workerRepository.launchExpedited<PatcherWorker, PatcherWorker.Args>(
            buildWorkerArgs(options)
        )

    private fun buildWorkerArgs(options: Options): PatcherWorker.Args {
        val selectedForRun = when (val selected = input.selectedApp) {
            is SelectedApp.Local -> selected.copy(file = inputFile ?: selected.file)

            else -> selected
        }

        val shouldPreserveInput =
            selectedForRun is SelectedApp.Local && selectedForRun.temporary

        return PatcherWorker.Args(
            selectedForRun,
            outputFile.path,
            runSelection,
            options,
            patchRun.logger,
            onPatchCompleted = { patchRun.onPatchCompleted() },
            onPatchFailed = patchRun::onPatchFailed,
            onPatchingRestarted = { patchRun.onRestart() },
            setInputFile = { file, needsSplit, merged ->
                val previous = inputFile
                val storedFile = when {
                    // The merged APK takes over from the archive the run started from
                    merged || !shouldPreserveInput -> file
                    // Copied on an attempt the system cut short, and still this run's input
                    previous?.exists() == true -> previous
                    else -> withContext(Dispatchers.IO) {
                        File(fs.tempDir, "input-${System.currentTimeMillis()}.apk")
                            .also { file.copyTo(it, overwrite = true) }
                    }
                }
                if (merged && shouldPreserveInput && previous != null && previous != storedFile) {
                    withContext(Dispatchers.IO) { previous.delete() }
                }

                withContext(Dispatchers.Main) { inputFile = storedFile }
                patchRun.updateSplitRequirement(storedFile, needsSplit, merged)
            },
            onProgress = patchRun::onProgress,
            onTaskProgress = patchRun::onTaskProgress,
            patchSources = patchSourcesForLog,
            useMount = usingMountInstall
        )
    }

    private fun observeWorker(id: UUID) {
        observeWorkerJob?.cancel()
        observeWorkerJob = viewModelScope.launch {
            workManager.getWorkInfoByIdFlow(id).collect { workInfo ->
                // An outcome restored after process death was handled already, auto-install and
                // error page included, and a pruned record says nothing new either
                if (workInfo?.state?.isFinished != false && patcherSucceeded.value != null) return@collect

                when (workInfo?.state) {
                    WorkInfo.State.SUCCEEDED -> {
                        patchRun.stopStallWatch()

                        // Save original APK before deleting temporary file (blocking).
                        // Launched independently so cancelling observeWorkerJob (new patch run)
                        // does not interrupt cleanup that is already in progress.
                        viewModelScope.launch(Dispatchers.IO) {
                            try {
                                saveOriginalApkIfNeeded()
                            } finally {
                                // The worker leaves a mount's input in place, while the copy made
                                // of it is what the mount installs from and drops once done
                                if (usingMountInstall) {
                                    (input.selectedApp as? SelectedApp.Local)
                                        ?.takeIf { it.temporary && it.file != inputFile }
                                        ?.file?.delete()
                                }
                                // Before the result shows, which names the app by the APK, and so an
                                // install started from it records over this
                                runCatching { recordFinishedBuild() }
                                    .onFailure { Log.w(PATCHER_LOG_TAG, "Failed to record the patched app", it) }
                                withContext(Dispatchers.Main) {
                                    if (!usingMountInstall) cleanupTemporaryInput()
                                    patchingCompletedAt = System.currentTimeMillis()
                                    patchingCompletedInForeground = patcherSucceeded.subscriptionCount.value > 0
                                    isPatching = false
                                    runReport = patchRun.report()
                                    patcherSucceeded.value = true
                                    scheduleSuccessScreen()
                                    scheduleAutoInstallIfNeeded()
                                }
                            }
                        }
                    }

                    WorkInfo.State.FAILED -> {
                        patchRun.stopStallWatch()
                        releaseForeground()
                        isPatching = false
                        runReport = patchRun.report()
                        patcherSucceeded.value = false
                        showSuccessScreen = true
                        _patchingFailedChannel.trySend(Unit)
                    }

                    WorkInfo.State.RUNNING,
                    WorkInfo.State.ENQUEUED,
                    WorkInfo.State.BLOCKED -> {
                        isPatching = true
                        patcherSucceeded.value = null
                    }
                    WorkInfo.State.CANCELLED -> {
                        releaseForeground()
                        patcherSucceeded.value = null
                    }
                    // Not on record yet, or pruned
                    null -> patcherSucceeded.value = null
                }
            }
        }
    }

    /** What is left of the beat the progress screen holds a finished run for. */
    private val successScreenDelay: Duration
        get() {
            val elapsed = patchingCompletedAt?.let { System.currentTimeMillis() - it } ?: 0L
            return (2000L - elapsed).coerceAtLeast(0L).milliseconds
        }

    private fun scheduleSuccessScreen() = viewModelScope.launch {
        delay(successScreenDelay)
        showSuccessScreen = true
    }

    // An install outlives this screen and reads output.apk until it is done
    private var installStarted = false

    /** An install held back until the user accepts that it lands beside the app rather than on it. */
    private class HeldInstall(val warning: RenameWarning, val start: () -> Unit)

    private var heldInstall by mutableStateOf<HeldInstall?>(null)

    /** What the install waiting on the user would do to the app, null while none is waiting. */
    val heldInstallWarning: RenameWarning? get() = heldInstall?.warning

    // Asked once per run, so a retry after a failed install goes ahead without asking again
    private var renameConfirmed by savedStateHandle.saveable(
        key = "renameConfirmed",
        stateSaver = autoSaver()
    ) {
        mutableStateOf(false)
    }

    /** Whether the user turned the held install down, which leaves the build uninstalled. */
    var renameDeclined by mutableStateOf(false)
        private set

    /** Installs the patched APK, or mounts it, as this run is set up to. */
    fun installPatchedApp() {
        viewModelScope.launch { startInstall(automatic = false) }
    }

    /** Lets the held install go ahead, the rename accepted for the rest of the run. */
    fun confirmRename() {
        val held = heldInstall ?: return
        renameConfirmed = true
        heldInstall = null
        held.start()
    }

    /** Drops the held install, leaving the app as it is. */
    fun declineRename() {
        renameDeclined = true
        heldInstall = null
    }

    // Started by the run itself, an install clears a conflict by itself, since nobody is there
    // to answer for it
    private suspend fun startInstall(automatic: Boolean) {
        installStarted = true
        if (usingMountInstall) {
            installer.installMount(
                outputFile = outputFile,
                inputFile = inputFile,
                inputIsTemporary = inputFileIsDisposable,
                packageName = packageName,
                onPersistApp = ::persistPatchedApp
            )
            return
        }
        val install = {
            installer.install(
                outputFile = outputFile,
                originalPackageName = packageName,
                onPersistApp = ::persistPatchedApp,
                autoUninstallOnConflict = automatic
            )
        }
        // A fresh attempt supersedes whatever the user answered to the previous one
        renameDeclined = false
        val warning = if (renameConfirmed) null else renameWarning()
        if (warning == null) install() else heldInstall = HeldInstall(warning, install)
    }

    private fun scheduleAutoInstallIfNeeded() = viewModelScope.launch {
        // A patch is free to rename the app, and the name it built under is the one being replaced
        val target = patchedApp()?.packageName ?: packageName
        if (!installerManager.autoInstallAllowed(target, mount = usingMountInstall)) {
            releaseForeground()
            return@launch
        }
        autoInstallPending = true
        // Allowed only where no system dialog comes up, so it starts right away, whatever is on
        // screen. What it may still have to ask waits for the success screen. An install the
        // user already started takes its place
        if (installer.installState is InstallState.Ready) startInstall(automatic = true)
        // The installer owns the state from here, and an attempt that ends in nothing must not
        // leave the screen claiming an install forever
        autoInstallPending = false
        releaseForeground()
    }

    private fun initialSplitRequirement(selectedApp: SelectedApp): Boolean =
        when (selectedApp) {
            is SelectedApp.Local -> SplitArchive.isSplitArchive(selectedApp.file)
            else -> false
        }

    private fun sanitizeSelection(
        selection: PatchSelection,
        bundles: Map<Int, PatchBundleInfo.Scoped>
    ): PatchSelection = buildMap {
        selection.forEach { [uid, patches] ->
            val bundle = bundles[uid]
            if (bundle == null) {
                // Keep unknown bundles so applied patches stay visible even if the source is missing.
                if (patches.isNotEmpty()) put(uid, patches.toSet())
                return@forEach
            }

            val valid = bundle.patches.map { it.name }.toSet()
            val kept = patches.filter { it in valid }.toSet()
            if (kept.isNotEmpty()) {
                put(uid, kept)
            } else if (patches.isNotEmpty()) {
                // If everything was filtered out by compatibility, still keep the original set so
                // the app info screen can show the applied bundle/patch names.
                put(uid, patches.toSet())
            }
        }
    }

    /**
     * Immediately cancels the patcher worker.
     * Called when the user confirms cancellation so the worker stops before
     * the ViewModel is cleared, preventing background CPU/RAM usage that causes UI jank.
     */
    fun cancelPatching() {
        patcherWorkerId?.uuid?.let(workManager::cancelWorkById)
    }

    private fun cleanupTemporaryInput() {
        if (input.selectedApp is SelectedApp.Local && input.selectedApp.temporary) {
            // A merged split may already sit with the saved originals, which outlive the run
            if (inputFileIsDisposable) inputFile?.delete()
            inputFile = null
            patchRun.updateSplitRequirement(null)
        }
    }

    /**
     * Stops any patching-completion tone that might still be playing.
     * Called directly from the UI for an instant cutoff on Home tap, and again from
     * [onCleared] as a fallback for every other way of leaving the screen.
     */
    fun stopCompletionSound() {
        PatcherWorker.stopCompletionSound()
    }

    override fun onCleared() {
        patcherWorkerId?.uuid?.let(workManager::cancelWorkById)
        releaseForeground()
        // A mount restores the stock app from the input, and drops it itself once done
        if (!installStarted || !usingMountInstall) cleanupTemporaryInput()
        stopCompletionSound()
        patchRun.stopStallWatch()

        // An install left running is still reading output.apk, which the next run or a restart
        // clears instead
        if (!installStarted) tempDir.deleteRecursively()
    }

    private companion object {
        private const val KEY_PROGRESS = "patch_progress"
        private const val KEY_STEPS = "steps"
        private const val KEY_COMPLETED_PATCHES = "completed_patches"
        private const val KEY_FAILED_PATCH = "failed_patch"
        private const val KEY_SUCCEEDED = "succeeded"
        private const val KEY_SUCCESS_SCREEN = "success_screen"
    }
}
