/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.system

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import app.morphe.manager.R
import app.morphe.manager.domain.manager.SettingsSection
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.ImportExportViewModel
import app.morphe.manager.util.JSON_MIMETYPE
import app.morphe.manager.util.TEXT_MIMETYPE
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Key
import org.koin.androidx.compose.koinViewModel

/**
 * Page saving the parts of the settings picked on it to a file, which closes once they are.
 *
 * @param onOpenSigningKey Opens the page of the one thing the file leaves out.
 */
@Composable
fun SettingsExportScreen(
    onOpenSigningKey: () -> Unit,
    onBack: () -> Unit,
    viewModel: ImportExportViewModel = koinViewModel()
) {
    val save = rememberDocumentSaver(JSON_MIMETYPE) { uri ->
        viewModel.exportManagerSettings(uri, onExported = onBack)
    }

    SettingsTransferPage(
        title = stringResource(R.string.settings_system_export_manager_settings_title),
        viewModel = viewModel,
        onExport = { save("morphe_manager_settings.json") },
        onOpenSigningKey = onOpenSigningKey,
        onBack = onBack
    )
}

/**
 * Page bringing the parts of the settings picked on it back from a file, which closes once they are.
 *
 * @param onOpenSigningKey See [SettingsExportScreen].
 */
@Composable
fun SettingsImportScreen(
    onOpenSigningKey: () -> Unit,
    onBack: () -> Unit,
    viewModel: ImportExportViewModel = koinViewModel()
) {
    // Replace and Merge only differ for sources and patch selections, so the mode is asked only
    // when one of them is taken
    var pendingUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    val pickFile = rememberAdaptiveFilePicker(
        mimeTypes = arrayOf(JSON_MIMETYPE, TEXT_MIMETYPE),
        customPickerMimeTypes = arrayOf(JSON_MIMETYPE),
        onResult = { uri ->
            uri ?: return@rememberAdaptiveFilePicker
            val sections = viewModel.settingsSections
            if (SettingsSection.SOURCES in sections || SettingsSection.PATCH_SELECTIONS in sections) {
                pendingUri = uri
            } else {
                viewModel.importManagerSettings(uri, onImported = onBack)
            }
        }
    )

    SettingsTransferPage(
        title = stringResource(R.string.settings_system_import_manager_settings_mode_title),
        viewModel = viewModel,
        onImport = pickFile,
        onOpenSigningKey = onOpenSigningKey,
        onBack = onBack
    )

    pendingUri?.let { uri ->
        ImportModeDialog(
            titleRes = R.string.settings_system_import_manager_settings_mode_title,
            descriptionRes = R.string.settings_system_import_manager_settings_mode_description,
            onDismiss = { pendingUri = null },
            onSelect = { mode ->
                pendingUri = null
                viewModel.importManagerSettings(uri, mode, onImported = onBack)
            }
        )
    }
}

/** The parts of the settings a file moves, picked before the one transfer the page offers. */
@Composable
private fun SettingsTransferPage(
    title: String,
    viewModel: ImportExportViewModel,
    onOpenSigningKey: () -> Unit,
    onBack: () -> Unit,
    onImport: (() -> Unit)? = null,
    onExport: (() -> Unit)? = null
) {
    val selected = viewModel.settingsSections

    SubpageScaffold(
        title = title,
        onBack = onBack,
        footer = { ImportExportFooter(onImport, onExport, enabled = selected.isNotEmpty()) }
    ) {
        SettingsGroup {
            SettingsSection.entries.forEach { section ->
                val isSelected = section in selected
                RadioSelectionCard(
                    selected = isSelected,
                    onSelect = { viewModel.toggleSettingsSection(section) },
                    title = stringResource(section.titleRes),
                    description = stringResource(section.descriptionRes),
                    role = Role.Checkbox,
                    leadingContent = { SelectionCheckIndicator(ToggleableState(isSelected)) }
                )
            }
        }
        // No settings backup carries the key, and a move to a new phone with only this file would
        // otherwise look like a complete one
        SettingsGroup {
            SettingsItem(
                title = stringResource(R.string.settings_system_signing_key),
                subtitle = stringResource(R.string.settings_system_backup_signing_key_note),
                icon = MaterialSymbols.Rounded.Key,
                onClick = onOpenSigningKey
            )
        }
    }
}

// Named after the places these settings live, so a section reads the same here as where it is set
private val SettingsSection.titleRes: Int
    get() = when (this) {
        SettingsSection.APPEARANCE -> R.string.appearance
        SettingsSection.HOME -> R.string.settings_appearance_home_screen
        SettingsSection.PATCHING -> R.string.settings_system_backup_patching
        SettingsSection.UPDATES -> R.string.settings_section_updates
        SettingsSection.SOURCES -> R.string.sources
        SettingsSection.PATCH_SELECTIONS -> R.string.settings_system_patch_selections_title
    }

private val SettingsSection.descriptionRes: Int
    get() = when (this) {
        SettingsSection.APPEARANCE -> R.string.settings_system_backup_appearance_description
        SettingsSection.HOME -> R.string.settings_system_backup_home_description
        SettingsSection.PATCHING -> R.string.settings_system_backup_patching_description
        SettingsSection.UPDATES -> R.string.settings_system_backup_updates_description
        SettingsSection.SOURCES -> R.string.settings_system_backup_sources_description
        SettingsSection.PATCH_SELECTIONS -> R.string.settings_system_backup_patch_selections_description
    }
