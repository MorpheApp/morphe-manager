/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.domain.manager.HomeAppCategoryViewMode
import app.morphe.manager.domain.manager.HomeAppSortMode
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.ui.screen.shared.ActionTone
import app.morphe.manager.ui.screen.shared.CategoryActionBar
import app.morphe.manager.ui.screen.shared.ListOptionSection
import app.morphe.manager.ui.screen.shared.ListReorder
import app.morphe.manager.ui.screen.shared.SelectionAction
import app.morphe.manager.ui.screen.shared.SelectionBar
import app.morphe.manager.ui.screen.shared.autoMirrored
import app.morphe.manager.ui.screen.shared.listOptionSection
import app.morphe.manager.ui.screen.shared.orderedBy
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import org.koin.compose.koinInject

/**
 * The reorder under way on the apps page, of its cards or of their groups, with the ways out of it
 * the header offers in place of its own controls. Null while neither is dragged.
 */
internal fun HomeAppsSectionState.listReorder(apps: HomeAppListUi, appActions: HomeAppActions): ListReorder? {
    groupOrder?.let { order ->
        return ListReorder(
            onDone = {
                if (apps.categoryViewMode == HomeAppCategoryViewMode.SOURCES) {
                    appActions.onSaveSourceGroupOrder(apps.sourceGroups.orderedBy(order) { it.groupId }.map { it.uid })
                } else {
                    appActions.categories.saveOrder(order)
                }
                exitGroupReorder()
            },
            onCancel = ::exitGroupReorder
        )
    }
    if (!isReorderMode) return null

    val sourceUid = reorderScopeGroup?.sourceUid
    val cancel = { exitReorder(apps.visible.map { it.id }) }
    return ListReorder(
        onDone = {
            if (sourceUid != null) {
                appActions.onSaveSourceOrder(sourceUid, reorderedIds)
            } else {
                appActions.onSaveOrder(localOrder)
            }
            exitReorder()
        },
        onReset = {
            if (sourceUid != null) appActions.onResetSourceOrder(sourceUid) else appActions.onResetOrder()
            cancel()
        },
        onCancel = cancel,
        groupTitle = reorderScopeGroup?.title
    )
}

/** What can be done with all the apps picked on the page at once. */
@Composable
internal fun HomeSelectionBar(state: HomeAppsSectionState, apps: HomeAppListUi, appActions: HomeAppActions) {
    val selection = state.selectedPackages
    val pickedIds = selection.keys.toSet()
    val picked = apps.visible.filter { it.id in pickedIds }
    // Reinstalling and deleting each reach only the picked apps they apply to. Apps that were never
    // patched here have nothing Morphe can delete, so they sit that one out
    val reinstallable = picked.filter { it.canReinstall }
    val deletable = picked.filter { it.installedApp != null }
    val messages = koinInject<UserMessages>()

    SelectionBar(
        selection = selection,
        actions = listOf(
            SelectionAction(
                icon = if (apps.batchQueuePending) {
                    MaterialSymbols.Rounded.Playlist_add.autoMirrored
                } else {
                    MaterialSymbols.Rounded.Auto_fix_high
                },
                label = stringResource(if (apps.batchQueuePending) R.string.batch_queue_add_action else R.string.patch),
                onClick = selection.ending { appActions.onPatchMultiple(picked) },
                tone = ActionTone.Accent
            ),
            SelectionAction(
                icon = MaterialSymbols.Rounded.Folder_code,
                label = stringResource(R.string.sources),
                // By the app rather than the card, as sources know a clone by the app it was copied from
                onClick = selection.ending {
                    appActions.onShowPatchSources(picked.mapTo(mutableSetOf()) { it.packageName })
                }
            ),
            SelectionAction(
                icon = MaterialSymbols.Rounded.Visibility_off,
                label = stringResource(R.string.hide),
                onClick = messages.confirming(
                    done = appsHiddenMessage(picked),
                    action = selection.ending { appActions.onHideMultiple(pickedIds) }
                )
            )
        ),
        more = listOfNotNull(
            SelectionAction(
                icon = MaterialSymbols.Rounded.Folder_open,
                label = stringResource(R.string.home_category_move_to),
                onClick = { state.categoryDialogs.isMovingSelection = true }
            ).takeIf { apps.categoryViewMode == HomeAppCategoryViewMode.CUSTOM },
            SelectionAction(
                icon = MaterialSymbols.Rounded.Install_mobile,
                label = stringResource(R.string.reinstall),
                onClick = selection.ending { appActions.onReinstallMultiple(reinstallable) },
                enabled = reinstallable.isNotEmpty()
            ),
            SelectionAction(
                icon = MaterialSymbols.Rounded.Delete,
                label = stringResource(R.string.delete),
                onClick = { state.pendingDeleteItems = deletable },
                enabled = deletable.isNotEmpty(),
                tone = ActionTone.Destructive
            )
        )
    )
}

/** The actions of the group whose header was long-pressed, a category or a source. */
@Composable
internal fun HomeGroupBar(state: HomeAppsSectionState, apps: HomeAppListUi, onReorder: () -> Unit) {
    val category = apps.categoryState.categories.find { it.id == state.activeCategoryId }
    val source = apps.sourceGroups.find { it.uid == state.activeSourceUid }
    CategoryActionBar(
        activeCategoryTitle = category?.name ?: source?.name,
        visible = state.isCategoryBarVisible,
        onRename = {
            state.categoryDialogs.renaming = category
            state.closeCategoryBar()
        },
        onDelete = {
            state.categoryDialogs.deleting = category
            state.closeCategoryBar()
        },
        onEnterReorder = onReorder,
        onClose = state::closeCategoryBar,
        showEditActions = state.activeSourceUid == null
    )
}

/** How the home list is sorted, filtered and grouped, as its options panel offers it. */
@Composable
internal fun homeListOptions(apps: HomeAppListUi, appActions: HomeAppActions): List<ListOptionSection<*>> = listOf(
    listOptionSection(
        R.string.sort, MaterialSymbols.Rounded.Sort.autoMirrored, apps.sortMode, HomeAppSortMode.RECOMMENDED,
        appActions.onSortModeChange
    ),
    listOptionSection(
        R.string.filter, MaterialSymbols.Rounded.Filter_list, apps.filterMode, HomeAppFilterMode.ALL,
        appActions.onFilterModeChange
    ),
    listOptionSection(
        R.string.group, MaterialSymbols.Rounded.Category, apps.categoryViewMode, HomeAppCategoryViewMode.ALL_APPS,
        appActions.onCategoryViewModeChange
    )
)
