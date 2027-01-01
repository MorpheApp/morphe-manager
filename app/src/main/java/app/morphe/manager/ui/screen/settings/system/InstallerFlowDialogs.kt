/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.system

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.ui.screen.shared.AskOnScreen
import app.morphe.manager.ui.screen.shared.ConfirmDialog
import app.morphe.manager.ui.screen.shared.rememberAppColor
import app.morphe.manager.ui.viewmodel.InstallViewModel

/**
 * What an install through [installViewModel] asks the user of its installer: the one to use, how to
 * go on where it is unavailable, and whether a mount may downgrade the app. Called once for each
 * installer: on the screen that has it to itself ([app.morphe.manager.ui.screen.HomeScreen],
 * [app.morphe.manager.ui.screen.PatcherScreen], [SavedApksScreen], etc.), or over all of them for the
 * one the pages of the apps share.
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

    AskOnScreen(
        subject = installViewModel.installerChoiceFor,
        screen = { request, packageName -> Screen.InstallerChoice(request, packageName) },
        onAnswer = installViewModel::answerInstallerChoice
    )

    installViewModel.mountDowngradeDialog?.let { dialogState ->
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
            accentColor = rememberAppColor(dialogState.packageName),
            notice = stringResource(R.string.mount_downgrade_notice)
        )
    }
}
