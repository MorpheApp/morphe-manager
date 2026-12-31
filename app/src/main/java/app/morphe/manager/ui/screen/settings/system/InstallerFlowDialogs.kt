/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.system

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.ui.screen.shared.AskOnScreen
import app.morphe.manager.ui.screen.shared.ConfirmDialog
import app.morphe.manager.ui.screen.shared.DialogHost
import app.morphe.manager.ui.viewmodel.InstallViewModel

/**
 * What an install through [installViewModel] asks the user of its installer: the one to use, how to
 * go on where it is unavailable, and whether a mount may downgrade the app. Called from any screen
 * that triggers an install ([app.morphe.manager.ui.screen.HomeScreen],
 * [app.morphe.manager.ui.screen.PatcherScreen], [SavedApksScreen], etc.).
 */
@Composable
fun InstallerFlowDialogs(
    installViewModel: InstallViewModel
) {
    AskOnScreen(
        subject = installViewModel.unavailableInstaller,
        screen = { request, unavailable ->
            Screen.InstallerUnavailable(request, unavailable.installer, unavailable.reason)
        },
        onAnswer = installViewModel::answerUnavailableInstaller
    )

    DialogHost(target = installViewModel.mountDowngradeDialog) { dialogState ->
        ConfirmDialog(
            title = stringResource(R.string.mount_downgrade_title),
            message = stringResource(
                R.string.mount_downgrade_message,
                dialogState.label,
                dialogState.installedVersion,
                dialogState.stockVersion
            ),
            primaryText = stringResource(R.string.continue_),
            onConfirm = { installViewModel.answerMountDowngrade(proceed = true) },
            onDismiss = { installViewModel.answerMountDowngrade(proceed = false) },
            notice = stringResource(R.string.mount_downgrade_notice)
        )
    }

    DialogHost(visible = installViewModel.showInstallerSelectionDialog) {
        val selected = remember { installViewModel.getPreferredInstallerToken() }
        val options by installViewModel.installerOptions.collectAsStateWithLifecycle()
        InstallerSelectionDialog(
            options = options,
            selected = selected,
            onDismiss = installViewModel::dismissInstallerSelectionDialog,
            onConfirm = installViewModel::proceedWithSelectedInstaller,
            onOpenShizuku = installViewModel::openShizukuApp,
            shizukuStatus = installViewModel.shizukuStatus,
            onRequestShizukuPermission = installViewModel::requestShizukuPermission
        )
    }
}
