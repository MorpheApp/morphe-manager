/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import app.morphe.manager.R
import app.morphe.manager.domain.apk.KeyConflict

/**
 * Page shown when the installed app keeps the patched APK from being installed over it.
 *
 * @param name The app, shown under its [icon].
 * @param keys The certificates of the two, shown for the user to tell them apart, or null to leave them out.
 * @param tone [SemanticTone.Warning] for a conflict that is an expected step rather than a failure.
 * @param onUninstall Uninstalls the installed app to make way, or null where that cannot, as for a
 * system app, leaving the page to explain the conflict.
 * @param onIgnore Retries the install without uninstalling first, keeping the app data. Pass null
 * unless the device can actually complete such an install, because the platform rejects it
 * wherever the signature verification is intact.
 */
@Composable
fun DialogHostScope.SignatureConflictDialog(
    title: String,
    name: String,
    message: String,
    icon: @Composable () -> Unit,
    onUninstall: (() -> Unit)?,
    onDismiss: () -> Unit,
    onIgnore: (() -> Unit)? = null,
    keys: KeyConflict? = null,
    tone: SemanticTone = SemanticTone.Error
) {
    DialogShell(onDismissRequest = onDismiss) {
        PageScaffold(
            header = null,
            footer = {
                when {
                    // The note is kept close to the button it describes and apart from the uninstall one,
                    // which does erase the app data
                    onIgnore != null -> Column(
                        verticalArrangement = Arrangement.spacedBy(Defaults.SpaceLarge)
                    ) {
                        onUninstall?.let {
                            AppDialogActions(
                                actions = listOf(
                                    DialogAction(
                                        text = stringResource(R.string.uninstall),
                                        onClick = it,
                                        isDestructive = true
                                    )
                                ),
                                layout = DialogButtonLayout.Vertical
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)) {
                            Text(
                                text = stringResource(R.string.install_ignore_signature_description),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth()
                            )
                            AppDialogActions(
                                actions = listOf(
                                    DialogAction(
                                        text = stringResource(R.string.install_ignore_signature),
                                        onClick = onIgnore,
                                        // Leads the page only where there is nothing to uninstall
                                        emphasis = if (onUninstall == null) {
                                            DialogActionEmphasis.Filled
                                        } else {
                                            DialogActionEmphasis.Outlined
                                        }
                                    ),
                                    DialogAction(
                                        text = stringResource(android.R.string.cancel),
                                        onClick = onDismiss
                                    )
                                ),
                                layout = DialogButtonLayout.Vertical
                            )
                        }
                    }

                    onUninstall != null -> AppDialogActions(
                        actions = listOf(
                            DialogAction(
                                text = stringResource(R.string.uninstall),
                                onClick = onUninstall,
                                isDestructive = true
                            ),
                            DialogAction(
                                text = stringResource(android.R.string.cancel),
                                onClick = onDismiss
                            )
                        ),
                        layout = DialogButtonLayout.Vertical
                    )

                    else -> AppDialogButtonRow(
                        primaryText = stringResource(android.R.string.ok),
                        onPrimaryClick = onDismiss
                    )
                }
            }
        ) {
            FailureDetails(
                status = title,
                name = name,
                message = message,
                icon = icon,
                tone = tone,
                iconFraction = AppIconContentFraction,
                details = keys?.let { { KeyComparison(it) } }
            )
        }
    }
}
