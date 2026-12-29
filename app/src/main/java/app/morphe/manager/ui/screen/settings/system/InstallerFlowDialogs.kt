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
import app.morphe.manager.ui.screen.shared.ConfirmDialog
import app.morphe.manager.ui.screen.shared.DialogHost
import app.morphe.manager.ui.viewmodel.InstallViewModel

/**
 * Renders the installer-selection, installer-unavailable and mount downgrade dialogs driven by
 * [InstallViewModel] state. Called from any screen that triggers an install
 * ([app.morphe.manager.ui.screen.HomeScreen], [app.morphe.manager.ui.screen.PatcherScreen],
 * [ApkManagementPage], etc.).
 *
 * Lives in this package because the two dialogs it composes are defined here.
 */
@Composable
fun InstallerFlowDialogs(
    installViewModel: InstallViewModel
) {
    DialogHost(target = installViewModel.installerUnavailableDialog) { dialogState ->
        InstallerUnavailableDialog(
            state = dialogState,
            shizukuStatus = installViewModel.shizukuStatus,
            onOpenApp = installViewModel::openInstallerApp,
            onRetry = installViewModel::retryWithPreferredInstaller,
            onChooseAnother = installViewModel::chooseAnotherInstaller,
            onDismiss = installViewModel::dismissInstallerUnavailableDialog
        )
    }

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
