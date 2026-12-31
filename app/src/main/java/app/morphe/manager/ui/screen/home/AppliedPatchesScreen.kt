/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.ui.model.PatchedApp
import app.morphe.manager.ui.screen.shared.PatchListScaffold
import app.morphe.manager.ui.screen.shared.PatchedAppIcon
import app.morphe.manager.ui.screen.shared.rememberAppColor
import app.morphe.manager.ui.viewmodel.AppliedPatchesViewModel
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Done_all
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/** The patches that went into an [app] with their options, by the source they came from. */
@Composable
fun AppliedPatchesScreen(
    app: PatchedApp,
    onBack: () -> Unit,
    viewModel: AppliedPatchesViewModel = koinViewModel { parametersOf(app.packageName) }
) {
    val sources by viewModel.sources.collectAsStateWithLifecycle()

    PatchListScaffold(
        appName = app.name,
        icon = { modifier -> PatchedAppIcon(app, modifier) },
        accentColor = rememberAppColor(app.originalPackageName),
        sources = sources,
        listTitle = stringResource(R.string.home_app_info_applied_patches),
        listIcon = MaterialSymbols.Rounded.Done_all,
        onBack = onBack
    )
}
