/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.patcher

import android.os.Build
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import app.morphe.manager.ui.model.PatcherErrorInfo
import app.morphe.manager.ui.model.PatcherFailure
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.util.*
import app.morphe.patcher.currentPatcherVersion
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/**
 * Ceiling for the label column, past which a translation that runs long would leave its value
 * with nowhere to go. Labels are measured rather than fixed, so this is only ever a backstop.
 */
private const val ErrorInfoLabelMaxFraction = 0.45f

/**
 * Why patching an app or installing it has failed: what the run was made of over the log it left.
 *
 * @param message What the run or the install said of it, empty where that was nothing.
 */
@Composable
fun RunFailureScreen(
    failure: PatcherFailure,
    info: PatcherErrorInfo,
    message: String,
    onBack: () -> Unit
) {
    val errorMessage = message.ifBlank { stringResource(R.string.patcher_unknown_error) }
    val copyToClipboard = rememberCopyToClipboard(stringResource(R.string.patcher_error_copied))

    val diagnostics = diagnosticSections(info)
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

    RunPageScaffold(
        appName = info.appName,
        packageName = info.packageName,
        subtitle = stringResource(
            when (failure) {
                PatcherFailure.PATCHING -> R.string.patcher_failed_dialog_title
                PatcherFailure.INSTALL -> R.string.patcher_install_error_title
            }
        ),
        logExpanded = errorExpanded,
        onCopy = { copyToClipboard(report) },
        onBack = onBack
    ) {
        // Held to part of the room and scrolled within it while the log is open, so a large font
        // cannot leave the log, which is what the page is opened for, a line or two under it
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
            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
 * The diagnostics the page lists and the copy button carries, grouped into the sections the
 * card separates: what was patched, what patched it, and what it ran on.
 */
@Composable
private fun diagnosticSections(info: PatcherErrorInfo): List<List<Pair<String, String>>> {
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

    return remember(info) {
        val stats = context.deviceStats()
        val environment = buildList {
            add(managerLabel to BuildConfig.VERSION_NAME)
            add(patcherLabel to currentPatcherVersion.orEmpty())
            // Stripping silently changes what ends up in the output APK, so a report that
            // leaves it out cannot explain a library that went missing
            info.stripsNativeLibs?.let { strips ->
                add(librariesLabel to if (strips) stripped else kept)
            }
            add(androidLabel to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            add(deviceLabel to "${Build.MANUFACTURER} ${Build.MODEL}")
            add(memoryLabel to (stats?.ram ?: unknown))
            add(storageLabel to (stats?.storage ?: unknown))
        }

        val app = buildList {
            // The label falls back to the package name for an app that is neither installed
            // nor readable, and a field repeating the one below it names nothing
            if (info.appName != info.packageName) add(appLabel to info.appName)
            add(packageLabel to info.packageName)
            add(versionLabel to info.appVersion.ifBlank { unknown })
        }

        val patches = listOf(patchesLabel to info.patchCount.toString()) +
                listOfNotNull(info.failedPatch?.let { failedPatchLabel to it }) +
                info.bundles.map { bundle ->
                    sourceLabel to listOfNotNull(bundle.name, bundle.version).joinToString(" ")
                }

        listOf(app, patches, environment)
    }
}
