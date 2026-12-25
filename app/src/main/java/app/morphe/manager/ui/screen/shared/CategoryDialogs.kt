/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.domain.manager.Category
import app.morphe.manager.ui.viewmodel.CategoryActions
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/** Which of the [CategoryDialogs] is open, held by the state of the list they are about. */
@Stable
class CategoryDialogsState internal constructor() {
    var renaming by mutableStateOf<Category?>(null)
    var deleting by mutableStateOf<Category?>(null)
    var isMovingSelection by mutableStateOf(false)
}

/**
 * The dialogs a list's categories are renamed, deleted and filled from, each carried out by [actions].
 *
 * @param nameDescription Says what the name of a category is for.
 * @param deleteMessage Says where the items of a deleted category go, given the uncategorized bucket.
 * @param selection The items picked in the list, as [actions] know them.
 * @param onSelectionMoved Called once the selection is in another category.
 */
@Composable
internal fun <K> CategoryDialogs(
    state: CategoryDialogsState,
    actions: CategoryActions<K>,
    categories: List<Category>,
    @StringRes nameDescription: Int,
    @StringRes deleteMessage: Int,
    selection: () -> Set<K>,
    onSelectionMoved: () -> Unit
) {
    DialogHost(target = state.renaming) { category ->
        CategoryNameDialog(
            category = category,
            description = nameDescription,
            onDismiss = { state.renaming = null },
            onConfirm = { name ->
                actions.rename(category.id, name)
                state.renaming = null
            }
        )
    }

    DialogHost(target = state.deleting) { category ->
        ConfirmDialog(
            title = stringResource(R.string.home_category_delete_title, category.name),
            message = htmlAnnotatedString(
                stringResource(deleteMessage, stringResource(R.string.home_category_uncategorized))
            ),
            primaryText = stringResource(R.string.delete),
            onDismiss = { state.deleting = null },
            onConfirm = {
                actions.delete(category.id)
                state.deleting = null
            }
        )
    }

    DialogHost(visible = state.isMovingSelection) {
        fun close() {
            state.isMovingSelection = false
            onSelectionMoved()
        }
        MoveToCategoryDialog(
            categories = categories,
            nameDescription = nameDescription,
            onDismiss = { state.isMovingSelection = false },
            onSelect = { categoryId ->
                actions.move(selection(), categoryId)
                close()
            },
            onCreate = { name ->
                actions.moveToNew(selection(), name)
                close()
            }
        )
    }
}

/** Names a category, a new one when [category] is null. */
@Composable
private fun DialogHostScope.CategoryNameDialog(
    category: Category?,
    @StringRes description: Int,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember(category?.id) { mutableStateOf(category?.name.orEmpty()) }
    val trimmed = name.trim()

    TextInputDialog(
        title = stringResource(
            if (category == null) R.string.home_category_new_title
            else R.string.home_category_rename_title
        ),
        description = stringResource(description),
        value = name,
        onValueChange = { name = it },
        label = stringResource(R.string.home_category_name),
        leadingIcon = MaterialSymbols.Rounded.Category,
        confirmText = stringResource(if (category == null) R.string.add else R.string.rename),
        confirmEnabled = trimmed.isNotEmpty(),
        onConfirm = { onConfirm(trimmed) },
        onDismiss = onDismiss
    )
}

/**
 * Bulk destination picker for the multi-select "move to category" action. Offers the
 * uncategorized bucket, every existing [categories] entry, and an inline "Add category"
 * shortcut that opens [CategoryNameDialog] and hands the name to [onCreate].
 * [onSelect] is called with null to clear the assignment.
 */
@Composable
private fun DialogHostScope.MoveToCategoryDialog(
    categories: List<Category>,
    @StringRes nameDescription: Int,
    onDismiss: () -> Unit,
    onSelect: (String?) -> Unit,
    onCreate: (String) -> Unit
) {
    var showCreateDialog by remember { mutableStateOf(false) }

    DialogHost(visible = showCreateDialog) {
        CategoryNameDialog(
            category = null,
            description = nameDescription,
            onDismiss = { showCreateDialog = false },
            onConfirm = { name ->
                showCreateDialog = false
                onCreate(name)
            }
        )
    }

    AppDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.home_category_move_to),
        footer = {
            AppDialogOutlinedButton(
                text = stringResource(R.string.close),
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            )
        }
    ) {
        SettingsGroup {
            SettingsItem(
                onClick = { showCreateDialog = true },
                icon = MaterialSymbols.Rounded.Add,
                title = stringResource(R.string.home_category_add),
                trailingContent = null
            )
            SettingsItem(
                onClick = { onSelect(null) },
                icon = MaterialSymbols.Rounded.Folder_off,
                title = stringResource(R.string.home_category_uncategorized),
                trailingContent = null
            )
            categories.forEach { category ->
                SettingsItem(
                    onClick = { onSelect(category.id) },
                    icon = MaterialSymbols.Rounded.Folder,
                    title = category.name,
                    trailingContent = null
                )
            }
        }
    }
}
