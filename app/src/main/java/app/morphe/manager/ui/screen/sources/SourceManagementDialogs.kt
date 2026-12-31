/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.sources

import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.domain.bundles.RemoteUrlCheck
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.ui.screen.shared.DialogHostScope
import app.morphe.manager.ui.screen.shared.TextInputDialog
import app.morphe.manager.util.REMOTE_URL_PLACEHOLDER
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Edit
import com.composables.icons.materialsymbols.rounded.Link

/**
 * Dialog for renaming a bundle.
 */
@Composable
fun DialogHostScope.RenameBundleDialog(
    initialValue: String,
    onDismissRequest: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var textValue by remember { mutableStateOf(initialValue) }

    // Left empty, the source goes back to its own name
    TextInputDialog(
        title = stringResource(R.string.sources_dialog_display_name),
        description = stringResource(R.string.sources_dialog_rename),
        value = textValue,
        onValueChange = { textValue = it },
        placeholder = stringResource(R.string.patch_option_enter_value),
        leadingIcon = MaterialSymbols.Rounded.Edit,
        confirmText = stringResource(R.string.rename),
        confirmEnabled = true,
        onConfirm = { onConfirm(textValue) },
        onDismiss = onDismissRequest
    )
}

/**
 * Dialog for changing the link a source downloads from, checked as it is typed the way adding a
 * source checks it, see [PatchBundleRepository.changeRemoteLink].
 */
@Composable
fun DialogHostScope.ChangeSourceLinkDialog(
    initialValue: String,
    onCheckUrl: (String) -> RemoteUrlCheck,
    onDismissRequest: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var textValue by remember { mutableStateOf(initialValue) }
    val check = remember(textValue) { textValue.trim().takeIf { it.isNotEmpty() }?.let(onCheckUrl) }

    TextInputDialog(
        title = stringResource(R.string.sources_dialog_remote_url),
        description = stringResource(R.string.sources_dialog_change_url),
        value = textValue,
        onValueChange = { textValue = it },
        placeholder = REMOTE_URL_PLACEHOLDER,
        leadingIcon = MaterialSymbols.Rounded.Link,
        isError = check is RemoteUrlCheck.Rejected,
        keyboardOptions = RemoteUrlKeyboardOptions,
        confirmText = stringResource(R.string.save),
        confirmEnabled = check is RemoteUrlCheck.Accepted,
        onConfirm = { onConfirm(textValue.trim()) },
        onDismiss = onDismissRequest,
        supporting = { RemoteUrlCheckHint(check = check, showHint = false) }
    )
}
