/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.domain.installer.shareApks
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.ui.model.InstallConflictReason
import app.morphe.manager.ui.model.PatchedApp
import app.morphe.manager.ui.model.PatcherErrorInfo
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.ui.screen.patcher.*
import app.morphe.manager.ui.screen.settings.system.InstallerFlowDialogs
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.InstallViewModel
import app.morphe.manager.ui.viewmodel.PatcherViewModel
import app.morphe.manager.util.APK_MIMETYPE
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import kotlin.time.Duration.Companion.milliseconds

/**
 * Patcher screen with progress tracking.
 * Shows patching progress, handles installation with pre-conflict detection, and provides export functionality.
 *
 * @param background The background of the app, which moves along with the run.
 * @param onOpen Opens a screen the result leads to.
 * @param onChangePatches Goes back to the selection a failed run was started from.
 * @param onOpenGames Opens the mini-games, null where they are turned off.
 * @param onUpdateManager Leaves for the manager's update, which a run with a newer source waits for.
 */
@Composable
fun PatcherScreen(
    patcherViewModel: PatcherViewModel,
    installViewModel: InstallViewModel,
    background: PatchingBackground,
    onOpen: (Screen) -> Unit,
    onBack: () -> Unit,
    onChangePatches: () -> Unit,
    onStartTour: () -> Unit,
    onDeclineTour: () -> Unit,
    onOpenGames: (() -> Unit)?,
    onUpdateManager: () -> Unit,
    prefs: PreferencesManager = koinInject()
) {
    // Worn by everything the screen shows, its dialogs included, down to the install button
    ProvideAccent(rememberAppColor(patcherViewModel.packageName)) {
        PatcherScreenContent(
            patcherViewModel = patcherViewModel,
            installViewModel = installViewModel,
            background = background,
            onOpen = onOpen,
            onBack = onBack,
            onChangePatches = onChangePatches,
            onStartTour = onStartTour,
            onDeclineTour = onDeclineTour,
            onOpenGames = onOpenGames,
            onUpdateManager = onUpdateManager,
            prefs = prefs
        )
    }
}

@Composable
private fun PatcherScreenContent(
    patcherViewModel: PatcherViewModel,
    installViewModel: InstallViewModel,
    background: PatchingBackground,
    onOpen: (Screen) -> Unit,
    onBack: () -> Unit,
    onChangePatches: () -> Unit,
    onStartTour: () -> Unit,
    onDeclineTour: () -> Unit,
    onOpenGames: (() -> Unit)?,
    onUpdateManager: () -> Unit,
    prefs: PreferencesManager
) {
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    val usingMountInstall = patcherViewModel.usingMountInstall

    val patcherSucceeded by patcherViewModel.patcherSucceeded.collectAsStateWithLifecycle()

    // The error dialog open, if any, kept through a rotation or a font change
    var shownFailure by rememberSaveable { mutableStateOf<PatcherFailure?>(null) }
    var errorInfo by remember { mutableStateOf<PatcherErrorInfo?>(null) }
    var showCancelDialog by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val isSaving by patcherViewModel.isSaving.collectAsStateWithLifecycle()

    val showLongStepWarning by patcherViewModel.showLongStepWarning.collectAsStateWithLifecycle()
    val showSuccessScreen = patcherViewModel.showSuccessScreen

    // Whatever an install has to ask waits for the success screen, the one place an install
    // started by the user comes from as well, rather than popping up over the logs
    val installPromptsShown = showSuccessScreen

    val reduceMotion = rememberAccessibilityEnabled()
    val displayProgress = rememberDisplayedPatchProgress(
        run = patcherViewModel.patchRun,
        succeeded = patcherSucceeded
    )

    PatchingBackgroundSpeedEffect(
        background = background,
        active = patcherSucceeded == null,
        progress = { displayProgress.target }
    )

    // The buzz marks the moment the run ends, so a screen composed again after it, by a rotation
    // or on the way back from the games, stays quiet while the completion effect is restored
    var completionFelt by rememberSaveable { mutableStateOf(false) }

    // Patching finished - the speed resets first, then the completion effect fires
    LaunchedEffect(patcherSucceeded) {
        if (patcherSucceeded == true && patcherViewModel.patchingCompletedInForeground) {
            delay(300.milliseconds) // small pause so speed resets before effect fires
            background.completed = true
            // Haptic feedback
            if (!completionFelt) {
                completionFelt = true
                haptics.performHapticFeedback(HapticFeedbackType.VirtualKey)
            }
        }
    }

    val unknownErrorText = stringResource(R.string.patcher_unknown_error)

    // A failed run opens the error dialog once. The event is not heard again by a recreated
    // screen, so a rotation or a font change leaves a dismissed dialog closed
    EventEffect(flow = patcherViewModel.patchingFailedEvent) {
        errorInfo = patcherViewModel.buildErrorInfo()
        shownFailure = PatcherFailure.PATCHING
    }

    // The diagnostics are not kept through a recreated screen, so a dialog left open reads them again
    LaunchedEffect(shownFailure) {
        if (shownFailure != null && errorInfo == null) errorInfo = patcherViewModel.buildErrorInfo()
    }

    BackHandler {
        if (patcherViewModel.isPatching) {
            // Show cancel dialog if patching is in progress
            showCancelDialog = true
        } else {
            // Allow normal back navigation if patching is complete or failed
            onBack()
        }
    }

    val exportApk = rememberDocumentSaver(APK_MIMETYPE, patcherViewModel::export)

    // Post-patch prompts follow a successful install
    val installState = installViewModel.installState
    // Conflict is expected when patching from installed (non-root): handled via dialog instead of UI state.
    // Only one with the installed app itself that an uninstall here clears, as the dialog speaks of it
    val autoHandleConflict = patcherViewModel.patchedFromInstalledDevice && !usingMountInstall &&
            (installState as? InstallViewModel.InstallState.Conflict)
                ?.let {
                    it.canUninstall && it.permissionHolders.isEmpty() && it.reason == InstallConflictReason.DIFFERENT_KEY
                } != false
    // The installer reports the app it installed even after the state has moved on
    val installedPackageName by remember { derivedStateOf { installViewModel.installedPackageName } }
    val targetInstalledPackage = installedPackageName ?: patcherViewModel.packageName
    val appName = patcherViewModel.exportMetadata?.appName ?: targetInstalledPackage

    // Re-signing drops the verified web links of the original publisher, worth a word once installed
    val appLinksStatus = patcherViewModel.appLinksStatus
    val ignoredAppLinksPackages by prefs.ignoredAppLinksPackages.getAsState()
    val linksOpenInBrowser = appLinksStatus?.opensInBrowser == true &&
            targetInstalledPackage !in ignoredAppLinksPackages

    val showInstalledSourceConflictDialog = remember { mutableStateOf(false) }

    // Named on the success screen so the finished app says what the install method left out
    val excludedPatches by patcherViewModel.excludedPatches.collectAsStateWithLifecycle()
    val foreignFormFactor by patcherViewModel.foreignFormFactor.collectAsStateWithLifecycle()

    LaunchedEffect(installState, targetInstalledPackage) {
        if (installState is InstallViewModel.InstallState.Installed) {
            patcherViewModel.postPatchPrompts.trigger()
            patcherViewModel.refreshAppLinks(targetInstalledPackage)
        }
        if (installState is InstallViewModel.InstallState.Conflict && autoHandleConflict) {
            showInstalledSourceConflictDialog.value = true
        }
    }

    val openAppLinks = {
        val app = PatchedApp(
            packageName = targetInstalledPackage,
            originalPackageName = patcherViewModel.packageName,
            name = appName
        )
        onOpen(Screen.AppLinks(app))
    }

    DialogHost(visible = showInstalledSourceConflictDialog.value && installPromptsShown) {
        val conflict = installState as? InstallViewModel.InstallState.Conflict

        SignatureConflictDialog(
            title = stringResource(R.string.patcher_installed_conflict_title),
            name = appName,
            message = stringResource(R.string.patcher_installed_conflict_body),
            icon = {
                AppIcon(
                    packageInfo = patcherViewModel.patchedPackageInfo,
                    packageName = targetInstalledPackage,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize()
                )
            },
            tone = SemanticTone.Warning,
            onUninstall = {
                showInstalledSourceConflictDialog.value = false
                conflict?.let {
                    installViewModel.requestUninstall(it.packageName, installAfterUninstall = true)
                }
            },
            onDismiss = {
                showInstalledSourceConflictDialog.value = false
                installViewModel.resetInstallState()
            },
            onIgnore = if (conflict?.canIgnoreSignatureMismatch == true) {
                {
                    showInstalledSourceConflictDialog.value = false
                    installViewModel.installIgnoringSignatureMismatch()
                }
            } else {
                null
            }
        )
    }

    if (installPromptsShown) {
        PostPatchPromptDialogs(
            prompts = patcherViewModel.postPatchPrompts,
            onStartTour = onStartTour,
            onDeclineTour = onDeclineTour,
            onLeave = onBack
        )
    }

    // Activity launcher for handling plugin activities or external installs
    val activityLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
        onResult = patcherViewModel::handleActivityResult
    )
    EventEffect(flow = patcherViewModel.launchActivityFlow) { intent ->
        activityLauncher.launch(intent)
    }

    // Activity prompt dialog
    DialogHost(target = patcherViewModel.activityPromptDialog) { title ->
        ConfirmDialog(
            title = title,
            message = stringResource(R.string.plugin_activity_dialog_body),
            primaryText = stringResource(R.string.continue_),
            isPrimaryDestructive = false,
            onConfirm = patcherViewModel::allowInteraction,
            onDismiss = patcherViewModel::rejectInteraction
        )
    }

    // What the run logged, opened from the result that says how it went
    val runReport = patcherViewModel.runReport
    var showReport by rememberSaveable { mutableStateOf(false) }
    DialogHost(visible = showReport && runReport != null) {
        runReport?.let { report ->
            PatchRunReportDialog(
                appName = appName,
                packageName = patcherViewModel.packageName,
                report = report,
                onDismiss = { showReport = false }
            )
        }
    }

    // Cancel patching confirmation dialog
    DialogHost(visible = showCancelDialog) {
        ConfirmDialog(
            title = stringResource(R.string.patcher_stop_title),
            message = stringResource(R.string.patcher_stop_discards),
            primaryText = stringResource(R.string.stop),
            // Cancel would read as cancelling the patching itself
            secondaryText = stringResource(R.string.patcher_keep_patching),
            onConfirm = {
                showCancelDialog = false
                patcherViewModel.cancelPatching()
                onBack()
            },
            onDismiss = { showCancelDialog = false }
        )
    }

    // Missing patches pre-flight dialog
    // Shown when the saved selection names patches the sources no longer offer
    DialogHost(target = patcherViewModel.missingPatchWarning) { warning ->
        MissingPatchesDialog(
            patchNames = warning.patchNames,
            onContinue = patcherViewModel::continueWithoutMissingPatches,
            onDismiss = {
                patcherViewModel.dismissMissingPatchWarning()
                onBack()
            }
        )
    }

    // Option path pre-flight dialog
    // Shown when a patch option points at a path that is gone or cannot be read
    DialogHost(target = patcherViewModel.inaccessibleOptionPaths) { failures ->
        UnusableOptionPathsDialog(
            failures = failures,
            onRetryAfterPermission = patcherViewModel::retryAfterPermission,
            onClearPaths = patcherViewModel::clearInaccessibleOptionPaths,
            onDismiss = {
                patcherViewModel.dismissInaccessibleOptionPathsError()
                onBack()
            }
        )
    }

    // Patcher version incompatibility pre-flight dialog.
    // Shown when a bundle's Patcher-Version is newer than what the manager ships
    DialogHost(target = patcherViewModel.incompatiblePatcherVersion) { state ->
        IncompatiblePatcherVersionDialog(
            bundleUid = state.bundleUid,
            bundleName = state.bundleName,
            requiredVersion = state.requiredVersion,
            onUpdate = onUpdateManager,
            onDismiss = {
                patcherViewModel.dismissIncompatiblePatcherVersion()
                onBack()
            }
        )
    }

    // Battery optimization pre-flight dialog.
    // Shown once when the app is not excluded from battery optimization
    DialogHost(visible = patcherViewModel.batteryOptimizationDialog) {
        BatteryOptimizationDialog(
            onResult = patcherViewModel::onBatteryOptimizationDialogResult
        )
    }

    // Where the finished APK will actually install, when that is not what the run was aimed at.
    // A build that answers to a package name of its own installs beside the app instead of
    // updating it, so every install path waits on this until the user has been told once
    DialogHost(target = patcherViewModel.heldInstallWarning?.takeIf { installPromptsShown }) { warning ->
        RenameWarningDialog(
            warning = warning,
            onContinue = patcherViewModel::confirmRename,
            onDismiss = patcherViewModel::declineRename
        )
    }

    // Error dialog, for a failed run and a failed install alike
    DialogHost(target = shownFailure) { failure ->
        val errorMessage = when (failure) {
            PatcherFailure.PATCHING -> patcherViewModel.failureDetails
            PatcherFailure.INSTALL -> (installState as? InstallViewModel.InstallState.Error)?.message.orEmpty()
        }
        PatcherErrorDialog(
            title = stringResource(
                when (failure) {
                    PatcherFailure.PATCHING -> R.string.patcher_failed_dialog_title
                    PatcherFailure.INSTALL -> R.string.patcher_install_error_title
                }
            ),
            packageName = patcherViewModel.packageName,
            errorMessage = errorMessage.ifBlank { unknownErrorText },
            errorInfo = errorInfo,
            onDismiss = { shownFailure = null }
        )
    }

    if (installPromptsShown) InstallerFlowDialogs(installViewModel)

    val patchSources by patcherViewModel.patchSources.collectAsStateWithLifecycle()
    val patchedAppSummary = PatchedAppSummary(
        // The build as it stands until it is installed, then the app it became
        packageName = targetInstalledPackage,
        packageInfo = patcherViewModel.patchedPackageInfo.takeIf { installedPackageName == null },
        version = patcherViewModel.version,
        patchCount = patcherViewModel.patchCount,
        sources = patchSources
    )

    val autoInstallUnderWay = patcherViewModel.autoInstallPending &&
            patcherSucceeded == true &&
            installState is InstallViewModel.InstallState.Ready &&
            // Auto-install stops at the rename warning, so the screen must
            // not go on claiming install the user has yet to allow
            patcherViewModel.heldInstallWarning == null && !patcherViewModel.renameDeclined
    // The state the result screen and the way back to it are drawn from answers two things the
    // installer's own does not: an auto-install is under way before it is reported, and a
    // conflict this run resolves by dialog is not a screen state at all
    val shownInstallState = when {
        autoInstallUnderWay -> InstallViewModel.InstallState.Installing()
        installState is InstallViewModel.InstallState.Conflict && autoHandleConflict ->
            InstallViewModel.InstallState.Ready
        else -> installState
    }

    // Main content
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        val useExpertMode by prefs.useExpertMode.getAsState()

        AnimatedContent(
            targetState = if (showSuccessScreen) PatcherState.of(patcherSucceeded) else PatcherState.IN_PROGRESS,
            transitionSpec = if (reduceMotion) {
                { EnterTransition.None togetherWith ExitTransition.None }
            } else {
                Animations.fadeCrossfade(800)
            },
            label = "patcher_state_animation"
        ) { patcherState ->
            when (patcherState) {
                PatcherState.IN_PROGRESS -> {
                    if (useExpertMode) {
                        ExpertPatchingInProgress(
                            progress = { displayProgress.value },
                            patchProgress = patcherViewModel.patchRun,
                            packageName = patcherViewModel.packageName,
                            patcherSucceeded = patcherSucceeded,
                            onCancelClick = { showCancelDialog = true },
                            onGamesClick = onOpenGames
                        )
                    } else {
                        SimplePatchingInProgress(
                            progress = { displayProgress.value },
                            patchProgress = patcherViewModel.patchRun,
                            showLongStepWarning = showLongStepWarning,
                            onCancelClick = { showCancelDialog = true },
                            onGamesClick = onOpenGames
                        )
                    }
                }

                PatcherState.SUCCESS -> {
                    PatchingSuccess(
                        summary = patchedAppSummary,
                        installState = shownInstallState,
                        installedPackageName = installedPackageName,
                        usingMountInstall = usingMountInstall,
                        installActions = InstallResultActions(
                            onInstall = patcherViewModel::installPatchedApp,
                            onUninstall = { packageName ->
                                installViewModel.requestUninstall(packageName, installAfterUninstall = true)
                            },
                            onIgnoreSignatureMismatch = installViewModel::installIgnoringSignatureMismatch,
                            onOpen = installViewModel::openApp,
                            onShowInstallError = {
                                scope.launch {
                                    // A run that patched fine has not collected these yet
                                    if (errorInfo == null) errorInfo = patcherViewModel.buildErrorInfo()
                                    shownFailure = PatcherFailure.INSTALL
                                }
                            },
                            onReopenInstaller = installViewModel::reopenInstaller,
                            onCancelInstall = installViewModel::cancelAwaitingInstall
                        ),
                        excludedPatches = excludedPatches,
                        warningCount = runReport?.warnings?.size,
                        onReportClick = { showReport = true },
                        foreignFormFactor = foreignFormFactor,
                        onConfigureAppLinks = openAppLinks.takeIf { linksOpenInBrowser },
                        onHomeClick = onBack,
                        onSaveClick = {
                            if (!isSaving) {
                                exportApk(patcherViewModel.exportFileName)
                            }
                        },
                        onShareClick = {
                            scope.launch {
                                // Shared under the name a save would give it, not the working one
                                val name = patcherViewModel.resolvedExportFileName()
                                context.shareApks(listOf(patcherViewModel.outputFile)) { name }
                            }
                        },
                        isSaving = isSaving,
                        onGamesClick = onOpenGames
                    )
                }

                PatcherState.FAILED -> {
                    PatchingFailed(
                        summary = patchedAppSummary,
                        errorMessage = patcherViewModel.failureMessage,
                        failedPatch = patcherViewModel.failedPatch,
                        onHomeClick = onBack,
                        onErrorClick = { shownFailure = PatcherFailure.PATCHING },
                        warningCount = runReport?.warnings?.size,
                        onReportClick = { showReport = true },
                        // Simple mode keeps no selection of its own to return to
                        onChangePatchesClick = onChangePatches.takeIf { useExpertMode },
                        onGamesClick = onOpenGames
                    )
                }
            }
        }
    }
}
