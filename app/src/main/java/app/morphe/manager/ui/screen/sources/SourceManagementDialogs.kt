/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.sources

import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.domain.bundles.RemoteUrlCheck
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.ui.screen.shared.TextInputDialog
import app.morphe.manager.util.REMOTE_URL_PLACEHOLDER
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Edit
import com.composables.icons.materialsymbols.rounded.Link

/**
 * Asks what a source is called in place of [initialValue].
 *
 * @param isTaken Whether another source has been given that name already.
 */
@Composable
fun RenameSourceDialog(
    initialValue: String,
    isTaken: (String) -> Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val text = rememberTextFieldState(initialValue)
    val name = text.text.trim().toString()
    val clashes = name.isNotEmpty() && isTaken(name)

    // Left empty, the source goes back to its own name
    TextInputDialog(
        title = stringResource(R.string.sources_dialog_display_name),
        description = stringResource(R.string.sources_dialog_rename),
        text = text,
        placeholder = stringResource(R.string.patch_option_enter_value),
        leadingIcon = MaterialSymbols.Rounded.Edit,
        error = stringResource(R.string.sources_dialog_duplicate_name_error).takeIf { clashes },
        confirmText = stringResource(R.string.rename),
        confirmEnabled = !clashes,
        onConfirm = { onConfirm(name) },
        onDismiss = onDismiss
    )
}

/**
 * Asks for the link a source downloads from in place of [initialValue], checked as it is typed the
 * way adding a source checks it, see [PatchBundleRepository.changeRemoteLink].
 */
@Composable
fun ChangeSourceLinkDialog(
    initialValue: String,
    onCheckUrl: (String) -> RemoteUrlCheck,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val text = rememberTextFieldState(initialValue)
    val url = text.text.trim().toString()
    val check = remember(url) { url.takeIf { it.isNotEmpty() }?.let(onCheckUrl) }

    TextInputDialog(
        title = stringResource(R.string.sources_dialog_remote_url),
        description = stringResource(R.string.sources_dialog_change_url),
        text = text,
        placeholder = REMOTE_URL_PLACEHOLDER,
        leadingIcon = MaterialSymbols.Rounded.Link,
        isError = check is RemoteUrlCheck.Rejected,
        keyboardOptions = RemoteUrlKeyboardOptions,
        confirmText = stringResource(R.string.save),
        confirmEnabled = check is RemoteUrlCheck.Accepted,
        onConfirm = { onConfirm(url) },
        onDismiss = onDismiss,
        supporting = { RemoteUrlCheckHint(check = check, showHint = false) }
    )
}
