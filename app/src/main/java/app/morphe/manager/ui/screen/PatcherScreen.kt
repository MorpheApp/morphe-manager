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
import app.morphe.manager.ui.model.InstallState
import app.morphe.manager.ui.model.PatchedApp
import app.morphe.manager.ui.model.PatcherFailure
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
 * @param onManagerOutdated Gives way to the page on the manager's update, which a newer source waits for.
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
    onManagerOutdated: (Screen.ManagerOutdated) -> Unit,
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
            onManagerOutdated = onManagerOutdated,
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
    onManagerOutdated: (Screen.ManagerOutdated) -> Unit,
    prefs: PreferencesManager
) {
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    val usingMountInstall = patcherViewModel.usingMountInstall

    val patcherSucceeded by patcherViewModel.patcherSucceeded.collectAsStateWithLifecycle()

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

    fun showFailure(failure: PatcherFailure) {
        scope.launch { onOpen(patcherViewModel.failurePage(failure)) }
    }

    // A failed run opens its error once. The event is not heard again by a recreated screen, so
    // the way back from the error, a rotation or a font change leaves it closed
    EventEffect(flow = patcherViewModel.patchingFailedEvent) { showFailure(PatcherFailure.PATCHING) }

    // Taken over only while patching, as back left to the navigation shows under the gesture where it leads
    BackHandler(enabled = patcherViewModel.isPatching) {
        if (patcherViewModel.isPatching) {
            // Show cancel dialog if patching is in progress
            showCancelDialog = true
        } else {
            // Allow normal back navigation if patching is complete or failed by the end of the gesture
            onBack()
        }
    }

    val exportApk = rememberDocumentSaver(APK_MIMETYPE, patcherViewModel::export)

    // Post-patch prompts follow a successful install
    val installState = installViewModel.installState
    // The installer reports the app it installed even after the state has moved on
    val installedPackageName by remember { derivedStateOf { installViewModel.installedPackageName } }
    val targetInstalledPackage = installedPackageName ?: patcherViewModel.packageName
    val patchedApp = PatchedApp(
        packageName = targetInstalledPackage,
        originalPackageName = patcherViewModel.packageName,
        name = patcherViewModel.exportMetadata?.appName ?: targetInstalledPackage
    )

    // Re-signing drops the verified web links of the original publisher, worth a word once installed
    val appLinksStatus = patcherViewModel.appLinksStatus
    val ignoredAppLinksPackages by prefs.ignoredAppLinksPackages.getAsState()
    val linksOpenInBrowser = appLinksStatus?.opensInBrowser == true &&
            targetInstalledPackage !in ignoredAppLinksPackages

    // Named on the success screen so the finished app says what the install method left out
    val excludedPatches by patcherViewModel.excludedPatches.collectAsStateWithLifecycle()
    val foreignFormFactor by patcherViewModel.foreignFormFactor.collectAsStateWithLifecycle()

    LaunchedEffect(installState, targetInstalledPackage) {
        if (installState is InstallState.Installed) {
            patcherViewModel.postPatchPrompts.trigger()
            patcherViewModel.refreshAppLinks(targetInstalledPackage)
        }
    }

    val expectedConflict = patcherViewModel.expectedConflict
    AskOnScreen(
        subject = expectedConflict.takeIf { installPromptsShown },
        screen = { request, conflict -> Screen.InstallConflict(request, patchedApp, conflict, isExpected = true) },
        onAnswer = installViewModel::answerConflict
    )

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
    patcherViewModel.activityPromptDialog?.let { title ->
        ConfirmDialog(
            title = title,
            message = stringResource(R.string.plugin_activity_dialog_body),
            dismissOnTapBeside = false,
            primaryText = stringResource(R.string.continue_),
            isPrimaryDestructive = false,
            onConfirm = patcherViewModel::allowInteraction,
            onDismiss = patcherViewModel::rejectInteraction
        )
    }

    // What the run logged, opened from the result that says how it went
    val runReport = patcherViewModel.runReport
    val showReport: () -> Unit = {
        runReport?.let { onOpen(Screen.RunReport(patcherViewModel.packageName, patchedApp.name, it)) }
    }

    // Cancel patching confirmation dialog
    if (showCancelDialog) {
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
    patcherViewModel.missingPatchWarning?.let { warning ->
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
    patcherViewModel.inaccessibleOptionPaths?.let { failures ->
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

    // Set when a bundle's Patcher-Version is newer than what the manager ships
    val managerOutdated = patcherViewModel.managerOutdated
    LaunchedEffect(managerOutdated) { managerOutdated?.let(onManagerOutdated) }

    // Battery optimization pre-flight dialog.
    // Shown once when the app is not excluded from battery optimization
    if (patcherViewModel.batteryOptimizationDialog) {
        BatteryOptimizationDialog(
            onResult = patcherViewModel::onBatteryOptimizationDialogResult
        )
    }

    // Where the finished APK will actually install, when that is not what the run was aimed at.
    // A build that answers to a package name of its own installs beside the app instead of
    // updating it, so every install path waits on this until the user has been told once
    patcherViewModel.heldInstallWarning?.takeIf { installPromptsShown }?.let { warning ->
        RenameWarningDialog(
            warning = warning,
            onContinue = patcherViewModel::confirmRename,
            onDismiss = patcherViewModel::declineRename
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
            installState is InstallState.Ready &&
            // Auto-install stops at the rename warning, so the screen must
            // not go on claiming install the user has yet to allow
            patcherViewModel.heldInstallWarning == null && !patcherViewModel.renameDeclined
    // The state the result screen and the way back to it are drawn from answers two things the
    // installer's own does not: an auto-install is under way before it is reported, and a
    // conflict asked about on a page of its own is not a screen state at all
    val shownInstallState = when {
        autoInstallUnderWay -> InstallState.Installing()
        expectedConflict != null -> InstallState.Ready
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
                            onShowInstallError = { showFailure(PatcherFailure.INSTALL) },
                            onReopenInstaller = installViewModel::reopenInstaller,
                            onCancelInstall = installViewModel::cancelAwaitingInstall
                        ),
                        excludedPatches = excludedPatches,
                        warningCount = runReport?.warnings?.size,
                        onReportClick = showReport,
                        foreignFormFactor = foreignFormFactor,
                        onConfigureAppLinks = { onOpen(Screen.AppLinks(patchedApp)) }.takeIf { linksOpenInBrowser },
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
                        onErrorClick = { showFailure(PatcherFailure.PATCHING) },
                        warningCount = runReport?.warnings?.size,
                        onReportClick = showReport,
                        // Simple mode keeps no selection of its own to return to
                        onChangePatchesClick = onChangePatches.takeIf { useExpertMode },
                        onGamesClick = onOpenGames
                    )
                }
            }
        }
    }
}
