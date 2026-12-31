/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.system

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.ui.model.SavedSelection
import app.morphe.manager.ui.model.SourcePatchEntries
import app.morphe.manager.ui.screen.shared.AppIcon
import app.morphe.manager.ui.screen.shared.PatchListScaffold
import app.morphe.manager.ui.screen.shared.rememberAppColor
import app.morphe.manager.ui.viewmodel.SettingsViewModel
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Checklist
import org.koin.androidx.compose.koinViewModel

/** The patches and options one [selection] of an app saves, by the source they come from. */
@Composable
fun SavedPatchesScreen(
    selection: SavedSelection,
    onBack: () -> Unit,
    viewModel: SettingsViewModel = koinViewModel()
) {
    // Null until read, which reads as loading rather than as nothing saved
    val sources by produceState<List<SourcePatchEntries>?>(null, selection) {
        value = viewModel.loadSavedPatches(selection)
    }

    PatchListScaffold(
        appName = selection.appName,
        icon = { modifier ->
            AppIcon(packageName = selection.packageName, contentDescription = null, modifier = modifier)
        },
        accentColor = rememberAppColor(selection.packageName),
        sources = sources,
        listTitle = stringResource(R.string.settings_system_selected_patches_section),
        listIcon = MaterialSymbols.Rounded.Checklist,
        onBack = onBack,
        subtitle = (selection as? SavedSelection.Set)?.name
    )
}
