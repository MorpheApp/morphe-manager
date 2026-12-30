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
import app.morphe.manager.ui.screen.shared.ConfirmItem
import app.morphe.manager.ui.screen.shared.DialogHost
import app.morphe.manager.util.withVersionPrefix
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Android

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

    DialogHost(target = state.pendingHideItem) { item ->
        HideAppDialog(
            item = item,
            onDismiss = { state.pendingHideItem = null },
            onHide = {
                appActions.onHideApp(item.id)
                state.pendingHideItem = null
            }
        )
    }

    DialogHost(target = state.patchSourcesFor) { packages ->
        AppPatchSourcesDialog(
            packages = packages,
            // Every tap inside has already been applied, so closing is the end of the task rather
            // than a step back into picking apps for it
            onDismiss = {
                state.patchSourcesFor = null
                state.exitMultiSelect()
            }
        )
    }

    DialogHost(target = state.pendingDeleteItems) { pendingItems ->
        ConfirmDialog(
            title = pluralStringResource(
                R.plurals.batch_delete_confirm_title,
                pendingItems.size,
                pendingItems.size.toString()
            ),
            message = stringResource(R.string.batch_delete_confirm_body),
            primaryText = stringResource(R.string.delete),
            onConfirm = {
                appActions.onDeleteMultiple(pendingItems)
                state.exitMultiSelect()
                state.pendingDeleteItems = null
            },
            onDismiss = { state.pendingDeleteItems = null },
            items = pendingItems.map { item ->
                ConfirmItem(
                    icon = MaterialSymbols.Rounded.Android,
                    text = listOfNotNull(item.displayName, item.nameSuffix).joinToString(" "),
                    detail = item.version.takeIf { it.isNotBlank() }?.withVersionPrefix()
                )
            },
            itemsTitle = stringResource(R.string.home_app_info_remove_app_warning),
            notice = stringResource(R.string.home_app_info_delete_preservation_note)
        )
    }
}
