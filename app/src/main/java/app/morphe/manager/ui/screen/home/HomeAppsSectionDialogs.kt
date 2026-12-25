/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.ui.screen.shared.CategoryDialogs
import app.morphe.manager.ui.screen.shared.CommunityPatchesNoticeDialog
import app.morphe.manager.ui.screen.shared.ConfirmDialog
import app.morphe.manager.ui.screen.shared.DialogHost

/**
 * Dialogs the apps section can raise. Split out so the section itself reads as list and bar
 * only - each one is driven purely by a flag on [state] and closes by clearing it.
 */
@Composable
internal fun HomeAppsSectionDialogs(
    state: HomeAppsSectionState,
    apps: HomeAppListUi,
    appActions: HomeAppActions,
    searchQuery: String,
) {
    DialogHost(visible = state.showHiddenAppsDialog) {
        HiddenAppsDialog(
            hiddenAppItems = apps.hidden,
            onUnhide = appActions.onUnhideApp,
            onUnhideMultiple = { packages ->
                packages.forEach { appActions.onUnhideApp(it) }
            },
            onShowPatches = appActions.onShowPatches,
            onDismiss = { state.showHiddenAppsDialog = false }
        )
    }

    DialogHost(visible = state.showCommunityNotice) {
        // The search that found nothing goes along, as it does once the notice is agreed to
        CommunityPatchesNoticeDialog(onDismiss = { state.showCommunityNotice = false }, search = searchQuery)
    }

    CategoryDialogs(
        state = state.categoryDialogs,
        actions = appActions.categories,
        categories = apps.categoryState.categories,
        nameDescription = R.string.home_category_name_description,
        deleteMessage = R.string.home_category_delete_moves_apps,
        selection = { state.selectedPackages.keys.toSet() },
        onSelectionMoved = state::exitMultiSelect
    )

    DialogHost(visible = state.showPatchSourcesDialog) {
        AppPatchSourcesDialog(
            packages = state.selectedPackages.keys.toSet(),
            // Every tap inside has already been applied, so closing is the end of the task rather
            // than a step back into picking apps for it
            onDismiss = {
                state.showPatchSourcesDialog = false
                state.exitMultiSelect()
            }
        )
    }

    DialogHost(visible = state.showBatchUninstallConfirm) {
        val pendingItems = state.pendingUninstallItems
        ConfirmDialog(
            title = pluralStringResource(
                R.plurals.batch_uninstall_confirm_title,
                pendingItems.size,
                pendingItems.size.toString()
            ),
            message = stringResource(R.string.batch_uninstall_confirm_body),
            primaryText = stringResource(R.string.uninstall),
            onConfirm = {
                appActions.onUninstallMultiple(pendingItems)
                state.exitMultiSelect()
                state.pendingUninstallItems = emptyList()
                state.showBatchUninstallConfirm = false
            },
            onDismiss = { state.showBatchUninstallConfirm = false }
        )
    }
}
