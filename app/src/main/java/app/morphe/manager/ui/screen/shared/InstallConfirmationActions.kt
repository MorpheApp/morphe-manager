/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import app.morphe.manager.R
import app.morphe.manager.ui.viewmodel.InstallViewModel.InstallState

/**
 * Whether this install waits on a system dialog that is no longer on screen. Some systems close
 * that dialog, or never show it, without telling Morphe, and the install would wait on it for good.
 * While the dialog is up it covers this screen, which is then not resumed.
 */
@Composable
fun InstallState.awaitsHiddenConfirmation(): Boolean {
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    return (this as? InstallState.Installing)?.awaitingConfirmation == true &&
            lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
}

/** What a screen offers in place of its footer while [awaitsHiddenConfirmation] holds. */
@Composable
fun InstallConfirmationActions(onReopen: () -> Unit, onCancel: () -> Unit) {
    AppDialogButtonRow(
        primaryText = stringResource(R.string.installer_reopen),
        onPrimaryClick = onReopen,
        secondaryText = stringResource(android.R.string.cancel),
        onSecondaryClick = onCancel,
        modifier = Modifier.fillMaxWidth()
    )
}
