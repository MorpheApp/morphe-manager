/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow

/**
 * Asks for one line of [text], such as a name or a link, confirmed from its button or the
 * keyboard. What the text has to be is up to the caller, through [confirmEnabled].
 *
 * @param confirmText What confirming does, such as "Rename" or "Create".
 * @param error Why the text cannot be used, told under the field.
 * @param supporting Shown under the field, the [error] unless something else is.
 */
@Composable
fun TextInputDialog(
    title: String,
    text: TextFieldState,
    leadingIcon: ImageVector,
    confirmText: String,
    confirmEnabled: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    description: String? = null,
    label: String? = null,
    placeholder: String? = null,
    error: String? = null,
    isError: Boolean = error != null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    supporting: (@Composable () -> Unit)? = error?.let { { Footnote(text = it, tone = SemanticTone.Error) } }
) {
    AppDialog(
        onDismissRequest = onDismiss,
        title = title,
        description = description,
        dismissOnTapBeside = false,
        footer = {
            AppDialogButtonRow(
                primaryText = confirmText,
                onPrimaryClick = onConfirm,
                primaryEnabled = confirmEnabled,
                secondaryText = stringResource(android.R.string.cancel),
                onSecondaryClick = onDismiss
            )
        }
    ) {
        FoldingColumn(spacing = Defaults.SpaceMedium) {
            AppDialogTextField(
                state = text,
                label = label?.let { { Text(it) } },
                placeholder = placeholder?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                leadingIcon = { Icon(leadingIcon, contentDescription = null) },
                isError = isError,
                showClearButton = true,
                keyboardOptions = keyboardOptions.copy(imeAction = ImeAction.Done),
                onDone = { if (confirmEnabled) onConfirm() }
            )
            supporting?.invoke()
        }
    }
}
