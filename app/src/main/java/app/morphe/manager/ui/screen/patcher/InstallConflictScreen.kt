/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.patcher

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import app.morphe.manager.R
import app.morphe.manager.ui.model.ConflictAnswer
import app.morphe.manager.ui.model.InstallState
import app.morphe.manager.ui.model.PatchedApp
import app.morphe.manager.ui.screen.shared.*

/**
 * Page shown when the installed app keeps the patched APK from being installed over it.
 *
 * @param isExpected Whether the [app] was patched from the one installed, which makes the conflict an
 *   expected step rather than a failure.
 * @param onAnswer Told what the user picks to do about it.
 */
@Composable
fun InstallConflictScreen(
    app: PatchedApp,
    conflict: InstallState.Conflict,
    isExpected: Boolean,
    onAnswer: (ConflictAnswer) -> Unit,
    onBack: () -> Unit
) {
    // Null where the app in the way is not for the user to uninstall, which leaves the page to explain it
    val onUninstall = { onAnswer(ConflictAnswer.UNINSTALL) }.takeIf { conflict.canUninstall }
    // Only where the device can complete such an install, as the platform rejects it wherever the
    // signature verification is intact
    val onIgnore = { onAnswer(ConflictAnswer.IGNORE_SIGNATURE) }.takeIf { conflict.canIgnoreSignatureMismatch }

    PageScaffold(
        header = null,
        accentColor = rememberAppColor(app.originalPackageName),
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
                                    onClick = onBack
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
                            onClick = onBack
                        )
                    ),
                    layout = DialogButtonLayout.Vertical
                )

                else -> AppDialogButtonRow(
                    primaryText = stringResource(android.R.string.ok),
                    onPrimaryClick = onBack
                )
            }
        }
    ) {
        FailureDetails(
            status = stringResource(
                if (isExpected) R.string.patcher_installed_conflict_title else R.string.patcher_conflict_title
            ),
            name = app.name,
            message = if (isExpected) {
                stringResource(R.string.patcher_installed_conflict_body)
            } else {
                conflict.hint.text(LocalResources.current)
            },
            icon = {
                AppIcon(
                    packageName = app.packageName,
                    storePackageName = app.originalPackageName,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize()
                )
            },
            tone = if (isExpected) SemanticTone.Warning else SemanticTone.Error,
            iconFraction = AppIconContentFraction,
            // The two keys are bound to differ where the app was patched from the one installed
            details = conflict.keys?.takeUnless { isExpected }?.let { { KeyComparison(it) } }
        )
    }
}
