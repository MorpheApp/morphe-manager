/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.system

import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.ui.screen.shared.*
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/**
 * Asks for the alias and password that open a keystore being imported.
 *
 * @param refused The alias and password it did not open with, told for as long as they are the ones typed.
 */
@Composable
fun KeystoreCredentialsDialog(
    refused: Pair<String, String>?,
    onDismiss: () -> Unit,
    onSubmit: (alias: String, keyPassword: String) -> Unit
) {
    val alias = rememberTextFieldState()
    val pass = rememberTextFieldState()
    val isRefused = refused == alias.text.toString() to pass.text.toString()

    AppDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.settings_system_import_keystore_dialog_title),
        description = stringResource(R.string.settings_system_import_keystore_dialog_description),
        dismissOnTapBeside = false,
        footer = {
            AppDialogButtonRow(
                primaryText = stringResource(R.string.import_),
                onPrimaryClick = { onSubmit(alias.text.toString(), pass.text.toString()) },
                secondaryText = stringResource(android.R.string.cancel),
                onSecondaryClick = onDismiss
            )
        }
    ) {
        FoldingColumn(spacing = Defaults.SpaceMedium) {
            AppDialogTextField(
                state = alias,
                label = {
                    Text(stringResource(R.string.settings_system_import_keystore_dialog_alias_field))
                },
                leadingIcon = {
                    Icon(
                        imageVector = MaterialSymbols.Rounded.Person,
                        contentDescription = null
                    )
                },
                isError = isRefused,
                showClearButton = true
            )

            AppDialogPasswordField(
                state = pass,
                label = {
                    Text(stringResource(R.string.settings_system_import_keystore_dialog_password_field))
                },
                leadingIcon = {
                    Icon(
                        imageVector = MaterialSymbols.Rounded.Key,
                        contentDescription = null
                    )
                },
                isError = isRefused
            )

            FoldingVisibility(visible = isRefused) {
                Footnote(
                    text = stringResource(R.string.settings_system_import_keystore_wrong_credentials),
                    tone = SemanticTone.Error
                )
            }
        }
    }
}
