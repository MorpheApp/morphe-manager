/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.patcher

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.data.platform.Filesystem
import app.morphe.manager.domain.selection.RenameWarning
import app.morphe.manager.patcher.patch.PathValidationResult
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.util.*
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import org.koin.compose.koinInject

/**
 * Shown when the finished APK answers to a package name of its own: installing it adds a clone
 * instead of updating the app the run was aimed at, which is a surprise unless cloning was the
 * intent. Offered before the install rather than the run, because only the output carries the name.
 */
@Composable
fun DialogHostScope.RenameWarningDialog(
    warning: RenameWarning,
    onContinue: () -> Unit,
    onDismiss: () -> Unit
) {
    AppDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.patcher_rename_title),
        description = htmlStringResource(R.string.patcher_rename_description, warning.targetPackageName),
        footer = {
            AppDialogButtonRow(
                primaryText = stringResource(R.string.continue_),
                onPrimaryClick = onContinue,
                secondaryText = stringResource(android.R.string.cancel),
                onSecondaryClick = onDismiss
            )
        }
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Defaults.SpaceLarge),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            InfoPanel {
                InfoRow(
                    icon = MaterialSymbols.Rounded.Inventory_2,
                    label = stringResource(R.string.patcher_rename_result_package),
                    value = warning.resultPackageName
                )
            }

            if (warning.replacesExisting) {
                Footnote(
                    text = stringResource(R.string.patcher_rename_replaces),
                    tone = SemanticTone.Warning
                )
            }
        }
    }
}

/**
 * Pre-flight dialog shown when the saved selection names patches that no enabled source offers
 * anymore, such as a patch dropped by an update of its source.
 *
 * The run is held rather than quietly narrowed, because which patches an app was built with is
 * the whole point of a saved selection.
 */
@Composable
fun DialogHostScope.MissingPatchesDialog(
    patchNames: List<String>,
    onContinue: () -> Unit,
    onDismiss: () -> Unit
) {
    AppDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.patcher_missing_patches_title),
        description = stringResource(R.string.patcher_missing_patches_description),
        footer = {
            AppDialogButtonRow(
                primaryText = stringResource(R.string.continue_),
                onPrimaryClick = onContinue,
                secondaryText = stringResource(android.R.string.cancel),
                onSecondaryClick = onDismiss
            )
        }
    ) {
        InfoPanel {
            InfoRow(
                icon = MaterialSymbols.Rounded.Extension_off,
                label = stringResource(R.string.patcher_missing_patches_label),
                value = patchNames.joinToString("\n")
            )
        }
    }
}

/**
 * Pre-flight dialog shown when one or more patch option paths cannot be used for the run.
 *
 * Android permission models:
 *
 *  - Android 11+ (API 30+): MANAGE_EXTERNAL_STORAGE - not a runtime permission.
 *    Must redirect to a dedicated system settings screen. Button opens
 *    ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION; [onRetryAfterPermission]
 *    re-runs validation when the user returns.
 *
 *  - Android 10 and below (API 29-): WRITE_EXTERNAL_STORAGE - standard runtime
 *    permission, requested via the system "Allow / Deny" prompt directly from
 *    within the app. If granted, [onRetryAfterPermission] re-runs validation
 *    immediately. If denied, a warning badge is shown and only Cancel is available.
 *
 * Storage access is not always what is missing: a folder the user picked earlier can simply be
 * gone, or no longer hold what the patch asks for, which [PathValidationResult.Reason] tells apart.
 * Then there is no permission worth asking for, and [onClearPaths] drops the paths instead.
 */
@Composable
fun DialogHostScope.UnusableOptionPathsDialog(
    failures: List<PathValidationResult>,
    onRetryAfterPermission: () -> Unit,
    onDismiss: () -> Unit,
    onClearPaths: () -> Unit
) {
    val context = LocalContext.current
    val fs: Filesystem = koinInject()
    val isApi30Plus = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    // Storage access is worth asking for only while something is actually being kept from the
    // app. Paths that are merely gone stay gone no matter what the user grants
    val storageAccessCanHelp = failures.any {
        it.reason == PathValidationResult.Reason.NotReadable
    }
    val anyRejected = failures.any { it.reason == PathValidationResult.Reason.Rejected }

    // Only used on Android 10 and below where WRITE_EXTERNAL_STORAGE is a
    // standard runtime permission that can be requested inline
    val permissionDenied = remember { mutableStateOf(false) }
    val writeStorageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onRetryAfterPermission()
        } else {
            permissionDenied.value = true
        }
    }

    AppDialog(
        onDismissRequest = onDismiss,
        title = stringResource(
            when {
                storageAccessCanHelp -> R.string.patcher_storage_permission_dialog_title
                anyRejected -> R.string.patcher_option_paths_rejected_title
                else -> R.string.patcher_option_paths_gone_title
            }
        ),
        description = stringResource(
            when {
                !storageAccessCanHelp && anyRejected -> R.string.patcher_option_paths_rejected_description
                !storageAccessCanHelp -> R.string.patcher_option_paths_gone_description
                isApi30Plus -> R.string.patcher_storage_permission_description_api30
                else -> R.string.patcher_storage_permission_description_legacy
            }
        ),
        footer = {
            val clearPaths = DialogAction(
                text = stringResource(R.string.patcher_option_paths_clear),
                onClick = onClearPaths,
                icon = MaterialSymbols.Rounded.Folder_off
            )
            val grant = when {
                // Nothing left to grant, so dropping the paths is the way to go on
                !storageAccessCanHelp -> clearPaths

                // Android 11+ open the dedicated all-files-access settings screen
                isApi30Plus -> DialogAction(
                    text = stringResource(R.string.patcher_storage_permission_open_settings),
                    onClick = {
                        // When the user comes back, onRetryAfterPermission re-runs preflight
                        context.openAllFilesAccessSettings()
                        // Trigger re-validation; if the user actually granted the
                        // permission the patcher will start when they return
                        onRetryAfterPermission()
                    },
                    icon = MaterialSymbols.Rounded.Settings
                )

                // Android 10 and below request WRITE_EXTERNAL_STORAGE inline
                else -> DialogAction(
                    text = stringResource(R.string.patcher_storage_permission_grant),
                    onClick = {
                        permissionDenied.value = false
                        writeStorageLauncher.launch(fs.storagePermissionName)
                    },
                    icon = MaterialSymbols.Rounded.Lock
                )
            }

            val actions = listOfNotNull(
                grant,
                // A path can be gone while storage access is missing as well, so the way out
                // is offered next to the permission button rather than instead of it
                clearPaths.takeIf { storageAccessCanHelp },
                DialogAction(
                    text = stringResource(android.R.string.cancel),
                    onClick = onDismiss,
                    emphasis = DialogActionEmphasis.Outlined
                )
            )
            AppDialogActions(
                actions = actions,
                // Three choices stack, as in the other dialogs that offer as many
                layout = if (actions.size > 2) DialogButtonLayout.Vertical else DialogButtonLayout.Auto
            )
        }
    ) {
        FoldingColumn(spacing = Defaults.SpaceLarge, modifier = Modifier.fillMaxWidth()) {
            // Shown on Android 10 and below after the user taps "Deny" on the
            // WRITE_EXTERNAL_STORAGE prompt. Explains they must either grant the
            // permission or move the files to the private app directory
            FoldingVisibility(visible = permissionDenied.value) {
                Notice(
                    text = stringResource(R.string.patcher_storage_permission_denied_warning),
                    tone = SemanticTone.Error,
                    icon = MaterialSymbols.Rounded.Lock
                )
            }

            // One row per failing path, marked by what is wrong with it
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(CompactCardSpacing)
            ) {
                val colors = MaterialTheme.colorScheme
                failures.forEach { failure ->
                    val [icon, reasonRes] = when (failure.reason) {
                        PathValidationResult.Reason.NotReadable ->
                            MaterialSymbols.Rounded.Lock to R.string.patcher_storage_badge_denied
                        PathValidationResult.Reason.Missing ->
                            MaterialSymbols.Rounded.Folder_off to R.string.patcher_storage_badge_missing
                        PathValidationResult.Reason.Rejected ->
                            MaterialSymbols.Rounded.Error to R.string.patcher_storage_badge_rejected
                    }
                    CompactListCard(onClick = null) {
                        CompactCardIconTile(containerColor = colors.errorContainer, contentColor = colors.onErrorContainer) {
                            Icon(
                                imageVector = icon,
                                contentDescription = stringResource(reasonRes),
                                modifier = Modifier.size(CompactCardGlyphSize)
                            )
                        }
                        CardHeadingText(name = failure.patchName, description = failure.path, modifier = Modifier.weight(1f))
                    }
                }
            }

            // Show hint so user knows the workaround even if they dismiss
            if (storageAccessCanHelp) {
                Footnote(
                    text = stringResource(R.string.patcher_storage_permission_hint),
                    tone = SemanticTone.Warning,
                    icon = MaterialSymbols.Rounded.Folder_off
                )
            }
        }
    }
}

/**
 * Pre-flight dialog shown once when the app is not excluded from battery optimization.
 * Directs the user to the system dialog to grant the exclusion.
 */
@Composable
fun DialogHostScope.BatteryOptimizationDialog(
    onResult: () -> Unit,
) {
    val context = LocalContext.current

    AppDialog(
        onDismissRequest = onResult,
        title = stringResource(R.string.battery_optimization_dialog_title),
        description = stringResource(R.string.battery_optimization_dialog_description),
        footer = {
            AppDialogButtonRow(
                primaryText = stringResource(R.string.allow),
                onPrimaryClick = {
                    context.requestIgnoreBatteryOptimizations()
                    onResult()
                },
                primaryIcon = MaterialSymbols.Rounded.Battery_android_frame_plus,
                secondaryText = stringResource(R.string.battery_optimization_not_now),
                onSecondaryClick = onResult
            )
        }
    )
}
