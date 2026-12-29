/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.patcher

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.morphe.manager.BuildConfig
import app.morphe.manager.R
import app.morphe.manager.data.platform.Filesystem
import app.morphe.manager.domain.selection.RenameWarning
import app.morphe.manager.patcher.patch.PathValidationResult
import app.morphe.manager.ui.model.PatcherErrorInfo
import app.morphe.manager.ui.screen.home.ManagerChangelogDialog
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.util.*
import app.morphe.patcher.currentPatcherVersion
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import com.composables.icons.materialsymbols.roundedfilled.Content_copy
import org.koin.compose.koinInject

/**
 * Ceiling for the label column, past which a translation that runs long would leave its value
 * with nowhere to go. Labels are measured rather than fixed, so this is only ever a backstop.
 */
private const val ErrorInfoLabelMaxFraction = 0.45f

/** Share of the error dialog's height the diagnostics may take before they scroll. */
private const val DiagnosticsMaxHeightFraction = 0.5f

/**
 * Shown when a patch bundle requires a newer version of morphe-patcher than the one
 * bundled in this version of the manager. The update button hands over to the in-app
 * update dialog, the same one the home banner opens.
 */
@Composable
fun DialogHostScope.IncompatiblePatcherVersionDialog(
    bundleUid: Int,
    bundleName: String,
    requiredVersion: String,
    onDismiss: () -> Unit,
) {
    val showManagerUpdate = rememberSaveable { mutableStateOf(false) }

    if (showManagerUpdate.value) {
        // Takes this dialog's place rather than stacking on it, and closing it closes both,
        // since patching with this bundle stays blocked until the update is installed
        ManagerChangelogDialog(
            onDismiss = onDismiss,
            expectsUpdate = true
        )
        return
    }

    val source = rememberSourcesByUid()[bundleUid]
    ListDialog(
        onDismissRequest = onDismiss,
        accentColor = source?.let { rememberBundleAccent(it) },
        header = null,
        footer = {
            AppDialogActions(
                actions = listOf(
                    DialogAction(
                        text = stringResource(R.string.sources_management_outdated_manager_badge),
                        onClick = { showManagerUpdate.value = true },
                        icon = MaterialSymbols.Rounded.System_update
                    ),
                    DialogAction(
                        text = stringResource(R.string.close),
                        onClick = onDismiss
                    )
                ),
                layout = DialogButtonLayout.Vertical
            )
        }
    ) {
        FailureDetails(
            status = stringResource(R.string.patcher_incompatible_patcher_title),
            name = bundleName,
            message = htmlAnnotatedString(
                stringResource(
                    R.string.patcher_incompatible_patcher_description,
                    bundleName,
                    requiredVersion
                )
            ),
            icon = {
                if (source != null) {
                    BundleIcon(bundle = source, modifier = Modifier.fillMaxSize())
                } else {
                    IconDisc(MaterialSymbols.Rounded.Extension)
                }
            }
        )
    }
}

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
        description = htmlAnnotatedString(
            stringResource(
                R.string.patcher_rename_description,
                warning.targetPackageName
            )
        ),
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

/**
 * Full-screen error dialog shown when patching or installing the patched app fails.
 */
@Composable
fun DialogHostScope.PatcherErrorDialog(
    title: String,
    errorMessage: String,
    errorInfo: PatcherErrorInfo?,
    onDismiss: () -> Unit
) {
    val copyToClipboard = rememberCopyToClipboard(stringResource(R.string.patcher_error_copied))

    val diagnostics = diagnosticSections(errorInfo)
    // The log alone rarely identifies a failure, so the clipboard carries the diagnostics too
    val report = remember(diagnostics, errorMessage) {
        buildString {
            diagnostics.flatten().forEach { [label, value] -> appendLine("$label: $value") }
            appendLine()
            append(errorMessage)
        }
    }

    val diagnosticsExpanded = remember { MutableTransitionState(true) }
    val errorExpanded = remember { MutableTransitionState(true) }
    // Kept out of the cards, so folding one does not lose how far it was scrolled
    val diagnosticsScrollState = rememberScrollState()
    val errorScrollState = rememberScrollState()

    AppDialog(
        onDismissRequest = onDismiss,
        accentColor = rememberAppColor(errorInfo?.packageName),
        title = title,
        scrollable = false,
        footer = {
            AppDialogButtonRow(
                primaryText = stringResource(android.R.string.copy),
                onPrimaryClick = { copyToClipboard(report) },
                primaryIcon = MaterialSymbols.RoundedFilled.Content_copy,
                secondaryText = stringResource(R.string.close),
                onSecondaryClick = onDismiss
            )
        }
    ) {
        FoldingCardStack(
            fillExpanded = errorExpanded,
            upperShare = DiagnosticsMaxHeightFraction,
            modifier = Modifier.fillMaxSize()
        ) {
            // Held to part of the room and scrolled within it while the log is open, so a
            // large font cannot leave the log, which is what the dialog is opened for, a line
            // or two under it
            FoldingSectionCard(
                title = stringResource(R.string.patcher_error_dialog_diagnostics),
                icon = MaterialSymbols.Rounded.Info,
                expandedState = diagnosticsExpanded
            ) {
                Box(
                    modifier = Modifier
                        .verticalScrollFade(diagnosticsScrollState)
                        .verticalScroll(diagnosticsScrollState)
                ) {
                    DiagnosticsContent(diagnostics)
                }
            }

            // Error log card
            FoldingSectionCard(
                title = stringResource(R.string.patcher_error_log),
                icon = MaterialSymbols.Rounded.Bug_report,
                expandedState = errorExpanded,
                trailing = {
                    StatusBadge(
                        text = stringResource(R.string.patcher_error_technical),
                        tone = SemanticTone.Error
                    )
                },
                wrapTrailing = true
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScrollFade(errorScrollState)
                        .verticalScroll(errorScrollState)
                        .padding(horizontal = Defaults.SpaceLarge, vertical = Defaults.SpaceExtraSmall),
                ) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 16.sp
                    )
                }
            }
        }
    }
}

/**
 * The diagnostics rows. The label column is measured from the labels themselves, so the values
 * line up under each other in every language instead of under a width guessed from English.
 */
@Composable
private fun DiagnosticsContent(sections: List<List<Pair<String, String>>>) {
    val bodySmall = MaterialTheme.typography.bodySmall
    val textStyle = remember(bodySmall) { bodySmall.copy(fontFamily = FontFamily.Monospace) }
    val widest = rememberLabelWidths(sections.flatten().map { it.first }, textStyle).maxOrNull() ?: 0.dp

    BoxWithConstraints {
        val available = maxWidth - Defaults.SpaceLarge * 2 - Defaults.SpaceSmall
        val labelWidth = widest.coerceAtMost(available * ErrorInfoLabelMaxFraction)

        // The rows sit tight against each other, so the block keeps its distance from the
        // header above it and the card edge below rather than every row paying for it
        Column(modifier = Modifier.padding(vertical = Defaults.SpaceExtraSmall)) {
            sections.forEachIndexed { index, section ->
                if (index > 0) SettingsDivider()

                section.forEach { [label, value] ->
                    ErrorInfoRow(
                        label = label,
                        value = value,
                        labelWidth = labelWidth,
                        textStyle = textStyle
                    )
                }
            }
        }
    }
}

@Composable
private fun ErrorInfoRow(
    label: String,
    value: String,
    labelWidth: Dp,
    textStyle: TextStyle
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Defaults.SpaceLarge, vertical = 1.dp),
        horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)
    ) {
        Text(
            text = label,
            style = textStyle,
            color = dialogSecondaryTextColor(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(labelWidth)
        )
        Text(
            text = value,
            style = textStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

/**
 * The diagnostics the dialog lists and the copy button carries, grouped into the sections the
 * card separates: what was patched, what patched it, and what it ran on.
 */
@Composable
private fun diagnosticSections(errorInfo: PatcherErrorInfo?): List<List<Pair<String, String>>> {
    val context = LocalContext.current
    val appLabel = stringResource(R.string.patcher_field_app)
    val packageLabel = stringResource(R.string.patcher_field_package)
    val versionLabel = stringResource(R.string.version)
    val patchesLabel = stringResource(R.string.patches)
    val failedPatchLabel = stringResource(R.string.patcher_field_failed_patch)
    val sourceLabel = stringResource(R.string.patcher_field_source)
    val managerLabel = stringResource(R.string.patcher_field_manager)
    val patcherLabel = stringResource(R.string.settings_section_patcher)
    val librariesLabel = stringResource(R.string.patcher_field_libraries)
    val androidLabel = stringResource(R.string.patcher_field_android)
    val deviceLabel = stringResource(R.string.patcher_field_device)
    val memoryLabel = stringResource(R.string.patcher_field_memory)
    val storageLabel = stringResource(R.string.patcher_field_storage)
    val unknown = stringResource(R.string.patcher_field_value_unknown)
    val stripped = stringResource(R.string.patcher_field_value_stripped)
    val kept = stringResource(R.string.patcher_field_value_kept)

    return remember(errorInfo) {
        val stats = context.deviceStats()
        val environment = buildList {
            add(managerLabel to BuildConfig.VERSION_NAME)
            add(patcherLabel to currentPatcherVersion.orEmpty())
            // Stripping silently changes what ends up in the output APK, so a report that
            // leaves it out cannot explain a library that went missing
            errorInfo?.stripsNativeLibs?.let { strips ->
                add(librariesLabel to if (strips) stripped else kept)
            }
            add(androidLabel to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            add(deviceLabel to "${Build.MANUFACTURER} ${Build.MODEL}")
            add(memoryLabel to (stats?.ram ?: unknown))
            add(storageLabel to (stats?.storage ?: unknown))
        }

        val app = errorInfo?.let { info ->
            buildList {
                // The label falls back to the package name for an app that is neither installed
                // nor readable, and a field repeating the one below it names nothing
                if (info.appName != info.packageName) add(appLabel to info.appName)
                add(packageLabel to info.packageName)
                add(versionLabel to info.appVersion.ifBlank { unknown })
            }
        }

        val patches = errorInfo?.let { info ->
            listOf(patchesLabel to info.patchCount.toString()) +
                    listOfNotNull(info.failedPatch?.let { failedPatchLabel to it }) +
                    info.bundles.map { bundle ->
                        sourceLabel to listOfNotNull(bundle.name, bundle.version).joinToString(" ")
                    }
        }

        listOfNotNull(app, patches, environment)
    }
}

