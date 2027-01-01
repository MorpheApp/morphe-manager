/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.app.Application
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.morphe.manager.R
import app.morphe.manager.data.room.apps.installed.InstallType
import app.morphe.manager.domain.apk.AppDataResolver
import app.morphe.manager.domain.apk.LocalApkSources
import app.morphe.manager.domain.apk.PM
import app.morphe.manager.domain.apk.PackageOwner
import app.morphe.manager.domain.installer.*
import app.morphe.manager.domain.manager.AfterPatching
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.domain.repository.InstalledAppRepository
import app.morphe.manager.domain.repository.OriginalApkRepository
import app.morphe.manager.notification.OngoingContent
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.service.ForegroundWork
import app.morphe.manager.ui.model.ConflictAnswer
import app.morphe.manager.ui.model.InstallConflictReason
import app.morphe.manager.ui.model.InstallState
import app.morphe.manager.ui.model.UnavailableInstallerAnswer
import app.morphe.manager.ui.model.installConflictReason
import app.morphe.manager.util.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.io.File
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** What a running mount install is doing, in the words its button shows. */
@get:StringRes
val MountStage.labelRes: Int
    get() = when (this) {
        MountStage.RESTORING_STOCK -> R.string.mount_stage_restoring_stock
        MountStage.COPYING -> R.string.mount_stage_copying
        MountStage.MOUNTING -> R.string.mounting_ellipsis
    }

/**
 * Centralized view model for all installation operations, mounting/unmounting and exporting.
 * Handles installation with support for multiple installers (Standard, Shizuku, Dhizuku, Root, External).
 */
class InstallViewModel(
    private val app: Application,
    private val messages: UserMessages,
    private val pm: PM,
    private val rootInstaller: RootInstaller,
    private val sessionInstaller: SessionInstaller,
    private val installerManager: InstallerManager,
    private val apkInstaller: ApkInstaller,
    private val prefs: PreferencesManager,
    private val appDataResolver: AppDataResolver,
    private val localApkSources: LocalApkSources,
    private val originalApkRepository: OriginalApkRepository,
    private val installedAppRepository: InstalledAppRepository,
    private val applicationScope: AppCoroutineScope,
    private val foregroundWork: ForegroundWork
) : ViewModel() {
    /** The [installer] an install was to go through, and the [reason] it cannot, where that is known. */
    data class UnavailableInstaller(
        val installer: InstallerManager.Entry,
        @StringRes val reason: Int?
    )

    /**
     * A mount install about to put back an older stock version of [label] than the one installed.
     * Android keeps the app data across the downgrade, which an app that migrated it when updating
     * may no longer open. [proceed] starts the same install again with the downgrade allowed.
     */
    data class MountDowngradeState(
        val packageName: String,
        val label: String,
        val installedVersion: String,
        val stockVersion: String,
        val proceed: () -> Unit
    )

    /**
     * Mount operation state.
     */
    enum class MountOperation { UNMOUNTING, MOUNTING }

    private data class MountStockCandidate(
        val file: File,
        val info: PackageInfo
    )

    private data class MountInstallInputs(
        val patchedInfo: PackageInfo,
        val installedInfo: PackageInfo?,
        val stockFiles: List<File>
    )

    var installState by mutableStateOf<InstallState>(InstallState.Ready)
        private set

    var installedPackageName by mutableStateOf<String?>(null)
        private set

    /** Set while the user is asked how to go on without the installer picked, see [answerUnavailableInstaller]. */
    var unavailableInstaller by mutableStateOf<UnavailableInstaller?>(null)
        private set

    /** The app the user is asked to pick an installer for, null while they are not, see [answerInstallerChoice]. */
    var installerChoiceFor by mutableStateOf<String?>(null)
        private set

    /** A mount install stopped until the user allows the stock app it restores to be older. */
    var mountDowngradeDialog by mutableStateOf<MountDowngradeState?>(null)
        private set

    /** Whether the installer asks the user something of its own, which the install waits on. */
    val asksUser: Boolean
        get() = unavailableInstaller != null || installerChoiceFor != null || mountDowngradeDialog != null

    /** Installs one after another through this installer, see [InstallQueue]. */
    val installQueue = InstallQueue(this, viewModelScope, app, messages)

    private var oneTimeInstallerToken: InstallerManager.Token? = null
    private var selectedInstallerToken: InstallerManager.Token? = null
    private var pendingInstallToken: InstallerManager.Token? = null
    private var pendingAutoUninstallOnConflict: Boolean = false
    private var pendingAllowSignatureMismatch: Boolean = false

    var mountOperation: MountOperation? by mutableStateOf(null)
        private set

    // The install being started, which only reports Installing once its checks have run
    private var installStart: Job? = null

    // Store pending install params for retry
    private var pendingInstallFile: File? = null
    private var pendingOriginalPackageName: String? = null
    private var pendingPersistCallback: (suspend (String, InstallType) -> Boolean)? = null

    // Track current installation type for proper persistence
    var currentInstallType: InstallType = InstallType.DEFAULT
        private set

    /**
     * Launches install work that must outlive the screen. The system keeps installing after the
     * user walks away, and a result left unrecorded shows the app as never patched.
     */
    private fun launchDetached(block: suspend CoroutineScope.() -> Unit): Job =
        applicationScope.launch(Dispatchers.Main.immediate, block = block)

    /**
     * [launchDetached] for the install itself, held in the foreground as [title] for as long as
     * it runs, since the system ends a process left without one once the user walks away.
     */
    private fun launchInstall(@StringRes title: Int, block: suspend CoroutineScope.() -> Unit): Job {
        // Taken here rather than in the coroutine, while the screen that started it is still up
        val hold = foregroundWork.hold(OngoingContent(app.getText(title)))
        return launchDetached { hold.use { block() } }
    }

    /** Reads the installers before the page offering them is opened, so that it opens with its list. */
    private fun readInstallersAhead(): Job = viewModelScope.launch { installerManager.preferredEntries.first() }

    /** Brings back the system dialog an [InstallState.Installing.awaitingConfirmation] install waits on. */
    fun reopenInstaller() = sessionInstaller.reopenConfirmation()

    /** Gives up on an [InstallState.Installing.awaitingConfirmation] install, as dismissing its dialog would. */
    fun cancelAwaitingInstall() = sessionInstaller.cancelConfirmation()

    /**
     * Start installation process using user's preferred installer or prompt for selection.
     *
     * @param allowSignatureMismatch Skips the signature pre-check and lets the platform decide,
     * for rooted devices where a module removes the signature verification.
     */
    fun install(
        outputFile: File,
        originalPackageName: String,
        onPersistApp: suspend (String, InstallType) -> Boolean,
        autoUninstallOnConflict: Boolean = false,
        allowSignatureMismatch: Boolean = false
    ) {
        // A second tap lands before the first one's checks report Installing
        if (installState is InstallState.Installing || installStart?.isActive == true) return

        // Picked for this install alone, so whatever it stops at, the next one asks again
        val pickedInstaller = oneTimeInstallerToken
        oneTimeInstallerToken = null

        // Store for potential retry
        pendingInstallFile = outputFile
        pendingOriginalPackageName = originalPackageName
        pendingPersistCallback = onPersistApp
        pendingInstallToken = pickedInstaller ?: installerManager.getPreferredToken()
        pendingAutoUninstallOnConflict = autoUninstallOnConflict
        pendingAllowSignatureMismatch = allowSignatureMismatch

        installStart = launchInstall(R.string.installing_ellipsis) {
            // With an installer picked there is nothing to read first, so an install gone on with is
            // never Ready in between, which the queue takes for the user backing out
            if (pickedInstaller == null && prefs.afterPatching.get() == AfterPatching.ASK_INSTALLER) {
                // The page reads them again itself, so those known are enough to open it at once
                if (installerManager.knownEntries == null) {
                    // Only the wait is bounded, as a check for root can't be canceled midway
                    val read = readInstallersAhead()
                    withTimeoutOrNull(INSTALLERS_READ_WAIT) { read.join() }
                }
                installerChoiceFor = originalPackageName
                return@launchInstall
            }

            installState = InstallState.Installing()

            try {
                // APK metadata reads parse the archive on disk; keep them off the main thread
                val [packageInfo, existingInfo] = withContext(Dispatchers.IO) {
                    val pi = pm.requirePackageInfo(outputFile, PackageManager.GET_META_DATA or PackageManager.GET_PERMISSIONS)
                    pi to pm.getPackageInfo(pi.packageName)
                }

                val targetPackageName = packageInfo.packageName

                // Check version - can't downgrade
                if (existingInfo != null && pm.getVersionCode(packageInfo) < pm.getVersionCode(existingInfo)) {
                    Log.i(TAG, "Version downgrade detected - showing conflict")
                    installState = conflictState(targetPackageName)
                    return@launchInstall
                }
                // Check signature mismatch before launching the installer - avoids
                // INSTALL_FAILED_UPDATE_INCOMPATIBLE from the system PackageInstaller. A copy in
                // another profile or the archive blocks the install as much as one installed here
                if (!allowSignatureMismatch) {
                    val mismatch = withContext(Dispatchers.IO) {
                        pm.hasSignatureMismatch(targetPackageName, outputFile)
                    }
                    if (mismatch) {
                        if (!tryAutoUninstallSignatureConflict(targetPackageName)) {
                            Log.i(TAG, "Signature mismatch detected for $targetPackageName - showing conflict")
                            installState = signatureConflictState(targetPackageName)
                            return@launchInstall
                        }
                    }
                    // Apps of the original developer can hold permissions it declares, which only one signer may
                    val holders = withContext(Dispatchers.IO) { pm.foreignPermissionHolders(packageInfo, outputFile) }
                    permissionConflictState(holders)?.let { conflict ->
                        Log.i(TAG, "Permissions of $targetPackageName are held by ${holders.map { it.packageName }}")
                        installState = conflict
                        return@launchInstall
                    }
                }

                // Plan resolution probes installer availability on disk; keep off main
                val resolved = withContext(Dispatchers.IO) {
                    selectedInstallerToken = pickedInstaller
                    installerManager.resolvePlanWithStatus(
                        outputFile,
                        targetPackageName,
                        tokenOverride = selectedInstallerToken
                    )
                }

                Log.d(TAG, "Resolved plan: ${resolved.plan::class.java.simpleName}")

                // Check if installer is unavailable
                if (resolved.preferredUnavailable) {
                    val actualToken = selectedInstallerToken ?: resolved.preferredToken
                    when (actualToken) {
                        InstallerManager.Token.Shizuku,
                        InstallerManager.Token.ShizukuPlayStore,
                        InstallerManager.Token.Dhizuku,
                        InstallerManager.Token.Root,
                        InstallerManager.Token.RootPlayStore -> {
                            val installer = installerManager.describeEntry(actualToken)
                            Log.d(TAG, "${installer.label} unavailable, asking how to go on")
                            unavailableInstaller = UnavailableInstaller(installer, resolved.unavailabilityReason)
                            readInstallersAhead()
                            installState = InstallState.Ready
                            selectedInstallerToken = null
                            return@launchInstall
                        }
                        else -> {
                            // For other installers, proceed with fallback
                            selectedInstallerToken = null
                        }
                    }
                }

                // Execute the installation plan
                executeInstallPlan(resolved.plan, outputFile, onPersistApp)

            } catch (e: Exception) {
                Log.e(TAG, "Install failed", e)
                handleInstallError(
                    app.getString(
                        R.string.install_app_fail,
                        e.simpleMessage() ?: e.javaClass.simpleName
                    )
                )
            }
        }
    }

    /**
     * Installs [outputFile] through [plan] and moves to the state its result calls for. The install
     * itself is the same for every caller, see [ApkInstaller].
     */
    private suspend fun executeInstallPlan(
        plan: InstallerManager.InstallPlan,
        outputFile: File,
        onPersistApp: suspend (String, InstallType) -> Boolean
    ) {
        currentInstallType = plan.installType
        pendingInstallToken = plan.token
        val targetPackageName = readPackageName(outputFile)
        val external = plan as? InstallerManager.InstallPlan.External
        external?.let { messages.show(R.string.installer_external_launched, it.installerLabel) }

        val result = try {
            coroutineScope {
                // Only a session waits on a dialog it can lose, the others report their state alone
                val confirmation = launch {
                    sessionInstaller.awaitingConfirmation.collect {
                        installState = InstallState.Installing(awaitingConfirmation = it)
                    }
                }
                apkInstaller.install(plan, outputFile, targetPackageName).also { confirmation.cancel() }
            }
        } catch (_: InstallCancelledException) {
            installState = InstallState.Ready
            return
        }

        when (result) {
            InstallResult.Success -> {
                val recorded = onPersistApp(targetPackageName, plan.installType)
                handleInstallSuccess(targetPackageName, recorded)
                external?.let { messages.show(R.string.installer_external_success, it.installerLabel) }
            }
            is InstallResult.Conflict -> handleConflict(targetPackageName, result.message)
            is InstallResult.Failure -> when {
                result.message.isSignatureRejection() -> handleConflict(targetPackageName, result.message)
                plan.token.usesPrivilegedService -> handleInstallError(formatSilentInstallError(plan.token, result.message))
                else -> handleInstallError(
                    app.getString(R.string.install_app_fail, result.message ?: app.getString(R.string.patcher_unknown_error))
                )
            }
            is InstallResult.Unconfirmed -> handleInstallError(
                app.getString(R.string.installer_external_timeout, result.installerLabel)
            )
        }
    }

    /** Package name [apk] installs as. */
    private suspend fun readPackageName(apk: File): String = withContext(Dispatchers.IO) {
        pm.requirePackageInfo(apk).packageName
    }

    /**
     * Install with root/mount.
     */
    fun installMount(
        outputFile: File,
        inputFile: File?,
        inputIsTemporary: Boolean,
        packageName: String,
        onPersistApp: suspend (String, InstallType) -> Boolean,
        waitForStockInstall: Boolean = false,
        allowDowngrade: Boolean = false
    ) {
        if (installState is InstallState.Installing) return

        // Leaving the screen must not stop the install between writing the module and
        // recording it, or the app runs a build the record does not know
        launchInstall(R.string.mounting_ellipsis) {
            currentInstallType = InstallType.MOUNT
            installState = InstallState.Installing()
            var recorded = false
            var recordCreated = false
            // Until the new module is staged, a failure leaves the one already there untouched
            val hadModule = runCatching { rootInstaller.hasModuleCopies(packageName) }.getOrDefault(false)
            var moduleStaged = false

            try {
                val inputs = withContext(Dispatchers.IO) {
                    val patchedInfo = pm.requirePackageInfo(outputFile)
                    val savedOriginal = originalApkRepository.get(packageName)?.filePath?.let(::File)

                    MountInstallInputs(
                        patchedInfo = patchedInfo,
                        installedInfo = pm.getPackageInfo(packageName),
                        stockFiles = listOfNotNull(inputFile, savedOriginal).filter { it.exists() }.distinct()
                    )
                }

                val packageInfo = inputs.patchedInfo
                var stockInfo = inputs.installedInfo
                val label = with(pm) { packageInfo.label() }
                val patchedVersion = packageInfo.versionName?.takeUnless { it.isBlank() } ?: "unknown"
                // Bind mount only replaces the APK file, so matching versionName is enough;
                // versionCodes routinely differ across split-APK variants of the same release.
                fun PackageInfo.matchesPatched() =
                    packageName == this.packageName &&
                            versionName == patchedVersion

                // Either file can be a split archive, read through its base module, so they are
                // only read when the installed app does not already match or does not read as stock
                suspend fun findRestorableStock() = withContext(Dispatchers.IO) {
                    inputs.stockFiles.firstNotNullOfOrNull { file ->
                        rootInstaller.readStockInfo(file)
                            ?.takeIf { it.matchesPatched() }
                            ?.let { MountStockCandidate(file, it) }
                    }
                }
                val restorableStock = if (stockInfo?.matchesPatched() == true) null else findRestorableStock()

                // Only worth waiting for when nothing here can restore the stock app, since the
                // install below reinstalls a matching one and waits for it on its own
                if (waitForStockInstall && restorableStock == null && stockInfo != null && !stockInfo.matchesPatched()) {
                    stockInfo = waitForInstalledStockVersion(
                        packageName = packageName,
                        versionName = patchedVersion
                    ) ?: stockInfo
                }

                val stockMatchesPatched = stockInfo?.matchesPatched() == true

                val stockCandidate = restorableStock.takeUnless { stockMatchesPatched }

                // Check version mismatch for mount
                val stockVersion = stockInfo?.versionName
                if (stockInfo != null && !stockMatchesPatched && stockCandidate == null) {
                    handleInstallError(
                        app.getString(
                            R.string.mount_version_mismatch_message,
                            patchedVersion,
                            stockVersion ?: "unknown"
                        )
                    )
                    return@launchInstall
                }

                // Check for base APK - app must be installed for mount
                if (stockInfo == null) {
                    if (stockCandidate == null || packageInfo.splitNames.isNotEmpty()) {
                        handleInstallError(app.getString(R.string.installer_hint_generic))
                        return@launchInstall
                    }
                }

                // The stock app is installed again with downgrades allowed, so an older one only goes
                // over a newer install once the user agrees to it
                val retry = {
                    installMount(
                        outputFile, inputFile, inputIsTemporary, packageName, onPersistApp,
                        waitForStockInstall, allowDowngrade = true
                    )
                }
                if (!allowDowngrade && stopsForDowngrade(label, stockInfo, stockCandidate?.info, retry)) {
                    return@launchInstall
                }

                // Install as root. The build is recorded once the module is staged, and before it
                // is switched in, so the record never trails what the module mounts at boot
                rootInstaller.install(
                    outputFile,
                    stockCandidate?.file,
                    packageName,
                    patchedVersion,
                    label,
                    repairStock = { findRestorableStock()?.file },
                    onStage = { installState = InstallState.Installing(it) },
                    onStaged = {
                        val hadRecord = installedAppRepository.get(packageName) != null
                        recorded = onPersistApp(packageInfo.packageName, InstallType.MOUNT)
                        recordCreated = recorded && !hadRecord
                        moduleStaged = true
                    }
                )

                // Mount
                installState = InstallState.Installing(MountStage.MOUNTING)
                rootInstaller.mount(packageName)

                // Drop only caller-owned temporary inputs; persistent saved originals must survive
                // for future root mount updates.
                if (inputIsTemporary) inputFile?.delete()

                // Success
                handleInstallSuccess(packageName, recorded)

            } catch (e: Exception) {
                Log.e(TAG, "Mount install failed", e)
                handleInstallError(mountFailureMessage(e))

                // The previous module still mounts its own build at the next boot, or stays unmounted
                // when the installed app no longer matches it
                if (moduleStaged || !hadModule) {
                    try {
                        rootInstaller.uninstall(packageName)
                    } catch (_: Exception) {}
                }

                // The module is gone, so a record this attempt created would describe nothing,
                // while one that was already there keeps the saved build to install again
                if (recordCreated) {
                    try {
                        installedAppRepository.get(packageName)?.let { installedAppRepository.delete(it) }
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to remove the record of the failed mount", e)
                    }
                }
            }
        }
    }

    /**
     * Puts a mount another version replaced back from the copies its root module keeps, for an app
     * whose saved builds are gone, see [RootInstaller.restoreFromModule].
     */
    fun restoreMountFromModule(packageName: String, version: String, allowDowngrade: Boolean = false) {
        if (installState is InstallState.Installing) return

        launchInstall(R.string.mounting_ellipsis) {
            currentInstallType = InstallType.MOUNT
            installState = InstallState.Installing()
            try {
                if (!allowDowngrade) {
                    val installed = withContext(Dispatchers.IO) { pm.getPackageInfo(packageName) }
                    val stock = rootInstaller.moduleStockInfo(packageName)
                    val label = installed?.let { with(pm) { it.label() } } ?: packageName
                    val retry = { restoreMountFromModule(packageName, version, allowDowngrade = true) }
                    if (stopsForDowngrade(label, installed, stock, retry)) return@launchInstall
                }
                rootInstaller.restoreFromModule(packageName, version) { installState = InstallState.Installing(it) }
                installState = InstallState.Installing(MountStage.MOUNTING)
                rootInstaller.mount(packageName)
                handleInstallSuccess(packageName)
            } catch (e: Exception) {
                // The module is kept, as it holds the only copies to try again from
                Log.e(TAG, "Mount restore failed", e)
                handleInstallError(mountFailureMessage(e))
            }
        }
    }

    /**
     * Whether a mount install stops at [mountDowngradeDialog], as [stock] it installs with downgrades
     * allowed is older than the [installed] app. The install ends Ready, and [retry] starts it again
     * once the user agrees, rather than holding its foreground work while the dialog waits.
     */
    private fun stopsForDowngrade(
        label: String,
        installed: PackageInfo?,
        stock: PackageInfo?,
        retry: () -> Unit
    ): Boolean {
        if (installed == null || stock == null || pm.getVersionCode(stock) >= pm.getVersionCode(installed)) return false
        Log.i(TAG, "Mount restores an older stock version of ${installed.packageName} - asking first")
        mountDowngradeDialog = MountDowngradeState(
            packageName = installed.packageName,
            label = label,
            installedVersion = installed.versionName ?: "unknown",
            stockVersion = stock.versionName ?: "unknown",
            proceed = retry
        )
        installState = InstallState.Ready
        return true
    }

    /** Answers [mountDowngradeDialog], starting the mount install again when [proceed]. */
    fun answerMountDowngrade(proceed: Boolean) {
        val dialog = mountDowngradeDialog ?: return
        // Started before the dialog goes, so the install queue never sees a Ready without it
        if (proceed) dialog.proceed()
        mountDowngradeDialog = null
    }

    private fun mountFailureMessage(e: Exception): String = when (e) {
        is StockAppInstallException -> app.getString(R.string.mount_stock_restore_failed_message)
        is StockApkMismatchException -> app.getString(R.string.mount_stock_mismatch_message)
        else -> app.getString(R.string.install_app_fail, e.simpleMessage() ?: e.javaClass.simpleName)
    }

    fun installSavedMount(
        outputFile: File,
        packageName: String,
        onPersistApp: suspend (String, InstallType) -> Boolean
    ) = installMount(
        outputFile = outputFile,
        inputFile = null,
        inputIsTemporary = false,
        packageName = packageName,
        onPersistApp = onPersistApp,
        waitForStockInstall = true
    )

    /**
     * Mount app (for root installer).
     */
    fun mount(packageName: String, version: String) = viewModelScope.launch {
        if (!stockMatchesMount(packageName, version)) return@launch
        runMountOperation(R.string.failed_to_mount, "Failed to mount") { mountStep(packageName) }
    }

    /**
     * Unmount app (for root installer).
     */
    fun unmount(packageName: String) = viewModelScope.launch {
        runMountOperation(R.string.failed_to_unmount, "Failed to unmount") { unmountStep(packageName) }
    }

    /**
     * Remount app (unmount then mount).
     */
    fun remount(packageName: String, version: String) = viewModelScope.launch {
        if (!stockMatchesMount(packageName, version)) return@launch
        runMountOperation(R.string.failed_to_mount, "Failed to remount") {
            unmountStep(packageName)
            mountStep(packageName)
        }
    }

    /**
     * Whether the installed stock app is the [version] a mount was built for, reporting the
     * mismatch otherwise, as a mount over another version would not run.
     */
    private suspend fun stockMatchesMount(packageName: String, version: String): Boolean {
        val stockVersion = getInstalledStockVersion(packageName, version)
        if (stockVersion == null || stockVersion == version) return true
        handleInstallError(app.getString(R.string.mount_version_mismatch_message, version, stockVersion))
        return false
    }

    private suspend fun runMountOperation(
        @StringRes failureMessage: Int,
        logMessage: String,
        steps: suspend () -> Unit
    ) {
        try {
            steps()
        } catch (e: Exception) {
            messages.show(failureMessage, e.simpleMessage())
            Log.e(TAG, logMessage, e)
        } finally {
            mountOperation = null
        }
    }

    private suspend fun mountStep(packageName: String) {
        mountOperation = MountOperation.MOUNTING
        messages.show(R.string.mounting_ellipsis)
        rootInstaller.mount(packageName)
        messages.show(R.string.mounted)
    }

    private suspend fun unmountStep(packageName: String) {
        mountOperation = MountOperation.UNMOUNTING
        messages.show(R.string.unmounting_ellipsis)
        rootInstaller.unmount(packageName)
        messages.show(R.string.unmounted)
    }

    /**
     * Goes on with the install the [unavailableInstaller] stopped, or leaves it at that for null. A retry
     * goes through that same installer. A choice of another offers every installer in its place, the
     * standard one among them, for this install alone.
     */
    fun answerUnavailableInstaller(answer: UnavailableInstallerAnswer?) {
        val unavailable = unavailableInstaller ?: return
        unavailableInstaller = null
        when (answer) {
            UnavailableInstallerAnswer.RETRY -> {
                oneTimeInstallerToken = unavailable.installer.token
                retryPendingInstall()
            }
            UnavailableInstallerAnswer.CHOOSE_ANOTHER -> installerChoiceFor = pendingOriginalPackageName
            null -> Unit
        }
    }

    /** Goes on with the install through [installer], picked for it alone, or leaves it at that for null. */
    fun answerInstallerChoice(installer: InstallerManager.Token?) {
        installerChoiceFor = null
        if (installer == null) return
        oneTimeInstallerToken = installer
        retryPendingInstall()
    }

    /**
     * Settles the conflict the install stopped at, or leaves the installed app as it is for null. Asked
     * about once, so an uninstall given up on leaves the install to be started again.
     */
    fun answerConflict(answer: ConflictAnswer?) {
        val conflict = installState as? InstallState.Conflict
        resetInstallState()
        when (answer) {
            ConflictAnswer.UNINSTALL -> conflict?.let { requestUninstall(it.packageName, installAfterUninstall = true) }
            ConflictAnswer.IGNORE_SIGNATURE -> installIgnoringSignatureMismatch()
            null -> Unit
        }
    }

    /**
     * Launches system uninstall UI for [packageName] and suspends until the user confirms.
     * Resets [installState] to [InstallState.Ready] after successful uninstall, or retries
     * the pending install request when [installAfterUninstall] is true.
     */
    fun requestUninstall(packageName: String, installAfterUninstall: Boolean = false) {
        // Shown again as it was when uninstall does not go through
        val earlierState = installState
        viewModelScope.launch {
            try {
                uninstallForPendingInstall(packageName, installAfterUninstall, earlierState)
                if (installAfterUninstall) {
                    // The app is gone, so its signature has nothing left to conflict with
                    if (!retryPendingInstall(allowSignatureMismatch = false, afterConflict = true)) {
                        Log.w(TAG, "Cannot restart install after uninstall: pending install data missing")
                        installState = InstallState.Ready
                    }
                } else {
                    installState = InstallState.Ready
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // User dismissed the dialog - keep current state, while a refusal is reported
                if (e !is UninstallCancelledException) messages.show(R.string.uninstall_app_fail, e.simpleMessage())
                if (installAfterUninstall) installState = earlierState
            }
        }
    }

    /**
     * Retry the pending install with the signature check skipped, keeping the app data in place.
     * This only completes on devices where a root module patches the platform signature
     * verification; anywhere else the platform rejects the install and the conflict comes back.
     */
    fun installIgnoringSignatureMismatch() {
        val originalPkg = pendingOriginalPackageName ?: return
        Log.i(TAG, "Retrying install of $originalPkg with the signature check skipped")
        retryPendingInstall(allowSignatureMismatch = true, afterConflict = true)
    }

    /**
     * Starts the install the pending fields hold once more, or returns false when none is held.
     *
     * @param afterConflict Leaves the conflict the install stopped at and puts back the installer
     * it was started with.
     */
    private fun retryPendingInstall(
        allowSignatureMismatch: Boolean = pendingAllowSignatureMismatch,
        afterConflict: Boolean = false
    ): Boolean {
        val file = pendingInstallFile ?: return false
        val originalPkg = pendingOriginalPackageName ?: return false
        val callback = pendingPersistCallback ?: return false

        if (afterConflict) {
            pendingInstallToken?.let { oneTimeInstallerToken = it }
            installState = InstallState.Ready
        }
        install(file, originalPkg, callback, pendingAutoUninstallOnConflict, allowSignatureMismatch)
        return true
    }

    /** @param earlierState What the install goes back to once a silent uninstall has failed, which leaves it to the system. */
    private suspend fun uninstallForPendingInstall(
        packageName: String,
        installAfterUninstall: Boolean,
        earlierState: InstallState
    ) {
        // Removed outside the manager since the conflict came up, the retry rebuilds what is left of it
        if (installAfterUninstall && withContext(Dispatchers.IO) { pm.packageOwner(packageName) } != PackageOwner.USER) return
        val silentUninstall = if (installAfterUninstall) silentUninstallForPendingInstall() else null
        if (silentUninstall != null) {
            installState = InstallState.Installing()
            when (val result = silentUninstall(packageName)) {
                UninstallResult.Success -> {
                    if (waitUntilPackageRemoved(packageName)) {
                        return
                    }
                    Log.w(TAG, "Silent uninstall reported success but $packageName is still installed")
                    installState = earlierState
                }
                is UninstallResult.Failure -> {
                    if (withContext(Dispatchers.IO) { pm.getPackageInfo(packageName) == null }) {
                        return
                    }
                    Log.w(TAG, "Silent uninstall failed for $packageName: ${result.message}")
                    installState = earlierState
                }
            }
        }

        sessionInstaller.uninstall(packageName)
    }

    private suspend fun tryAutoUninstallSignatureConflict(packageName: String): Boolean {
        if (!pendingAutoUninstallOnConflict) return false
        if (!prefs.autoUninstallWithShizuku.get()) return false
        val silentUninstall = silentUninstallForPendingInstall() ?: return false
        // Only a package held by this user is removed by an uninstall here
        if (withContext(Dispatchers.IO) { pm.packageOwner(packageName) } != PackageOwner.USER) return false

        Log.i(TAG, "Auto-uninstalling $packageName before auto-install")
        return when (val result = silentUninstall(packageName)) {
            UninstallResult.Success -> {
                val removed = waitUntilPackageRemoved(packageName)
                if (!removed) {
                    Log.w(TAG, "Auto-uninstall reported success but $packageName is still installed")
                }
                removed
            }
            is UninstallResult.Failure -> {
                Log.w(TAG, "Auto-uninstall failed for $packageName: ${result.message}")
                false
            }
        }
    }

    private suspend fun waitUntilPackageRemoved(packageName: String): Boolean {
        val timeoutAt = SystemClock.uptimeMillis() + UNINSTALL_VERIFY_TIMEOUT_MS
        while (SystemClock.uptimeMillis() < timeoutAt) {
            if (withContext(Dispatchers.IO) { pm.getPackageInfo(packageName) == null }) {
                return true
            }
            delay(UNINSTALL_VERIFY_POLL_MS.milliseconds)
        }
        return withContext(Dispatchers.IO) { pm.getPackageInfo(packageName) == null }
    }

    /** Uninstalls without asking through the installer of the pending install, null where that one can't. */
    private suspend fun silentUninstallForPendingInstall(): (suspend (String) -> UninstallResult)? {
        val token = pendingInstallToken
            ?: oneTimeInstallerToken
            ?: selectedInstallerToken
            ?: installerManager.getPreferredToken()

        return withContext(Dispatchers.IO) {
            when {
                token.usesShizuku && sessionInstaller.shizukuAvailability().available ->
                    sessionInstaller::uninstallShizuku
                token == InstallerManager.Token.Dhizuku && sessionInstaller.dhizukuStatus().availability.available ->
                    sessionInstaller::uninstallDhizuku
                else -> null
            }
        }
    }

    /**
     * Resets install state back to [InstallState.Ready].
     * Used when the user leaves a conflict or an error without taking action.
     */
    fun resetInstallState() {
        installState = InstallState.Ready
    }

    fun openApp() {
        installedPackageName?.let { pm.launch(it) }
    }

    fun mountsByDefault(): Boolean = installerManager.mountsByDefault()

    private suspend fun getInstalledStockVersion(packageName: String, expectedVersion: String): String? {
        val currentVersion = withContext(Dispatchers.IO) {
            pm.getPackageInfo(packageName)?.versionName
        }
        if (currentVersion == null || currentVersion == expectedVersion) return currentVersion

        return waitForInstalledStockVersion(packageName, expectedVersion)?.versionName ?: currentVersion
    }

    private suspend fun waitForInstalledStockVersion(
        packageName: String,
        versionName: String
    ): PackageInfo? {
        var matchingInfo: PackageInfo? = null
        withTimeoutOrNull(STOCK_INSTALL_SETTLE_TIMEOUT) {
            while (matchingInfo == null) {
                val info = withContext(Dispatchers.IO) { pm.getPackageInfo(packageName) }
                if (info?.versionName == versionName) {
                    matchingInfo = info
                } else {
                    delay(STOCK_INSTALL_SETTLE_POLL)
                }
            }
        }
        return matchingInfo
    }

    /** Reports [packageName] as installed, and tells the user when no record of it was [recorded]. */
    private fun handleInstallSuccess(packageName: String, recorded: Boolean = true) {
        selectedInstallerToken = null
        installedPackageName = packageName
        appDataResolver.invalidate(packageName)
        installState = InstallState.Installed(packageName)
        if (!recorded) messages.show(R.string.install_app_not_recorded, long = true)
    }

    private fun handleInstallError(message: String) {
        selectedInstallerToken = null
        installState = InstallState.Error(message)
    }

    /** Says why an install through Shizuku or Dhizuku, whichever [token] is, failed with [message]. */
    private fun formatSilentInstallError(token: InstallerManager.Token, message: String?): String {
        val isDhizuku = token == InstallerManager.Token.Dhizuku
        val raw = message?.takeIf { it.isNotBlank() }
        val lower = raw.orEmpty().lowercase()
        val summary = when {
            "permission" in lower || "denied" in lower ->
                app.getString(
                    if (isDhizuku) R.string.installer_dhizuku_error_permission
                    else R.string.installer_shizuku_error_permission
                )
            "timed out" in lower || "timeout" in lower ->
                app.getString(
                    if (isDhizuku) R.string.installer_dhizuku_error_timeout
                    else R.string.installer_shizuku_error_timeout
                )
            "downgrade" in lower ->
                app.getString(R.string.installer_shizuku_error_downgrade)
            "update_incompatible" in lower ||
                    "signatures do not match" in lower ||
                    "signature" in lower ->
                app.getString(R.string.installer_shizuku_error_signature)
            "invalid_apk" in lower ||
                    "parse_error" in lower ||
                    "failed to parse" in lower ->
                app.getString(R.string.installer_shizuku_error_invalid_apk)
            // Advises on the limits put on installs over ADB, which Dhizuku is not
            !isDhizuku && ("user_restricted" in lower ||
                    "failed_user" in lower ||
                    "profile" in lower) ->
                app.getString(R.string.installer_shizuku_error_user_profile)
            else -> raw ?: app.getString(R.string.patcher_unknown_error)
        }

        return if (raw != null && raw != summary) {
            app.getString(
                if (isDhizuku) R.string.installer_dhizuku_install_fail_with_details
                else R.string.installer_shizuku_install_fail_with_details,
                summary, raw
            )
        } else {
            app.getString(
                if (isDhizuku) R.string.installer_dhizuku_install_fail
                else R.string.installer_shizuku_install_fail,
                summary
            )
        }
    }

    private suspend fun handleConflict(targetPackageName: String, conflictMessage: String?) {
        Log.i(TAG, "Signature conflict for $targetPackageName")
        val permissionConflict = if (conflictMessage.isPermissionRejection()) permissionConflictState(conflictMessage) else null
        if (permissionConflict != null) {
            installState = permissionConflict
        } else if (withContext(Dispatchers.IO) { pm.packageOwner(targetPackageName) } != null) {
            installState = signatureConflictState(targetPackageName)
        } else if (conflictMessage.isCertificateRejection()) {
            // The system compared it with a copy it doesn't show here, which another user or profile holds
            installState = InstallState.Conflict(targetPackageName, owner = PackageOwner.ELSEWHERE)
        } else {
            // A package the system does not know at all - not a real signature conflict (e.g. renamed package)
            handleInstallError(app.getString(R.string.install_app_fail, conflictMessage ?: app.getString(R.string.patcher_unknown_error)))
        }
    }

    /**
     * Conflict state for [packageName], offering the signature bypass only when the certificates
     * are the actual blocker, the device has root, and the current attempt did not already skip
     * the check. Reading the signatures beats parsing installer output, because the platform
     * reports downgrades and certificate mismatches through the same conflict status.
     */
    private suspend fun signatureConflictState(packageName: String): InstallState.Conflict {
        val outputFile = pendingInstallFile
        val canIgnore = !pendingAllowSignatureMismatch && outputFile != null &&
                withContext(Dispatchers.IO) {
                    rootInstaller.hasRootAccess() && pm.hasSignatureMismatch(packageName, outputFile)
                }

        return conflictState(packageName, canIgnore)
    }

    /**
     * Conflict over permissions [holders] hold, or null when there are none. It names the first holder
     * this user can uninstall, so each uninstall and the retry after it move on to the next.
     */
    private suspend fun permissionConflictState(holders: List<PackageInfo>): InstallState.Conflict? {
        if (holders.isEmpty()) return null
        val owned = withContext(Dispatchers.IO) {
            holders.map { it to (pm.packageOwner(it.packageName) ?: PackageOwner.USER) }
        }
        val [next, owner] = owned.firstOrNull { [_, owner] -> owner == PackageOwner.USER } ?: owned.first()
        val labels = withContext(Dispatchers.IO) { owned.map { [info, _] -> with(pm) { info.label() } } }
        return InstallState.Conflict(next.packageName, owner = owner, permissionHolders = labels)
    }

    /**
     * [permissionConflictState] for the pending APK the system turned down with [message], down to the
     * one holder the message names for a permission group, which [PM.foreignPermissionHolders] leaves out.
     */
    private suspend fun permissionConflictState(message: String?): InstallState.Conflict? {
        val apk = pendingInstallFile ?: return null
        val holders = withContext(Dispatchers.IO) {
            val info = pm.getPackageInfo(apk, PackageManager.GET_PERMISSIONS) ?: return@withContext emptyList()
            pm.foreignPermissionHolders(info, apk).ifEmpty {
                listOfNotNull(message?.let(OWNED_BY::find)?.groupValues?.get(1)?.let(pm::getKnownPackageInfo))
            }
        }
        return permissionConflictState(holders)
    }

    private suspend fun conflictState(packageName: String, canIgnoreSignatureMismatch: Boolean = false) =
        withContext(Dispatchers.IO) {
            val apk = pendingInstallFile
            val keys = apk?.let { pm.keyConflict(packageName, it) }
            InstallState.Conflict(
                packageName,
                canIgnoreSignatureMismatch,
                owner = pm.packageOwner(packageName) ?: PackageOwner.USER,
                reason = apk?.let { conflictReason(packageName, it, keysDiffer = keys != null) }
                    ?: InstallConflictReason.DIFFERENT_KEY,
                keys = keys
            )
        }

    private suspend fun conflictReason(packageName: String, apk: File, keysDiffer: Boolean): InstallConflictReason {
        val installedInfo = pm.getPackageInfo(packageName)
        val apkInfo = pm.getPackageInfo(apk)
        return installConflictReason(
            keysDiffer = keysDiffer,
            olderThanInstalled = installedInfo != null && apkInfo != null &&
                    pm.getVersionCode(apkInfo) < pm.getVersionCode(installedInfo),
            installedIsPatched = keysDiffer && localApkSources.isPatchedInstall(packageName)
        )
    }

    /**
     * True for package manager output meaning the install was rejected over differing certificates, of
     * the installed app or of an app holding permissions the patched app declares.
     */
    private fun String?.isSignatureRejection() = isCertificateRejection() || isPermissionRejection()

    private fun String?.isCertificateRejection(): Boolean {
        val text = this?.lowercase() ?: return false
        return "update_incompatible" in text || "signatures do not match" in text
    }

    private fun String?.isPermissionRejection() = this?.contains("DUPLICATE_PERMISSION", ignoreCase = true) == true

    companion object {
        private const val TAG = "Morphe Install"

        // How the system names the app holding the permission or group an install redeclares
        private val OWNED_BY = Regex("""already owned by ([\w.]+)""")
        private const val UNINSTALL_VERIFY_TIMEOUT_MS = 10_000L
        private const val UNINSTALL_VERIFY_POLL_MS = 250L
        private val STOCK_INSTALL_SETTLE_TIMEOUT = 30.seconds
        private val STOCK_INSTALL_SETTLE_POLL = 1.seconds

        // Past this a tap on Install looks ignored
        private val INSTALLERS_READ_WAIT = 300.milliseconds
    }
}
