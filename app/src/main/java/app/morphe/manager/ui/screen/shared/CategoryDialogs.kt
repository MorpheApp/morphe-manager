/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.domain.manager.Category
import app.morphe.manager.ui.model.navigation.Screen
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
 * What can be done with a group of a list from its [CategoryHeader]. Its place is the user's to
 * change in any grouping, and its name or whether it is there only for a [category] of theirs.
 *
 * @param onReorder Goes on to drag the groups into order, see [ListReorder].
 */
@Composable
internal fun groupActions(
    category: Category?,
    dialogs: CategoryDialogsState,
    onReorder: () -> Unit
): List<SelectionAction> {
    val reorder = SelectionAction(
        icon = MaterialSymbols.Rounded.Reorder,
        label = stringResource(R.string.reorder_list),
        onClick = onReorder
    )
    if (category == null) return listOf(reorder)
    return listOf(
        SelectionAction(
            icon = MaterialSymbols.Rounded.Edit,
            label = stringResource(R.string.rename),
            onClick = { dialogs.renaming = category }
        ),
        reorder,
        SelectionAction(
            icon = MaterialSymbols.Rounded.Delete,
            label = stringResource(R.string.delete),
            onClick = { dialogs.deleting = category },
            tone = ActionTone.Destructive
        )
    )
}

/**
 * Asks what is needed to rename, delete or fill the categories of a list, each carried out by
 * [actions]. Where the selection goes is picked on a page of its own, see [MoveToCategoryScreen].
 *
 * @param nameDescription Says what the name of a category is for.
 * @param counted Counts items of the list.
 * @param deleteMessage Says where the items of a deleted category go, given the uncategorized bucket.
 * @param selection The items picked in the list, as [actions] know them.
 * @param onSelectionMoved Called once the selection is in another category.
 */
@Composable
internal fun <K> CategoryDialogs(
    state: CategoryDialogsState,
    actions: CategoryActions<K>,
    categories: List<Category>,
    @PluralsRes counted: Int,
    @StringRes nameDescription: Int,
    @StringRes deleteMessage: Int,
    selection: () -> Set<K>,
    onSelectionMoved: () -> Unit
) {
    state.renaming?.let { category ->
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

    state.deleting?.let { category ->
        ConfirmDialog(
            title = stringResource(R.string.home_category_delete_title, category.name),
            message = htmlStringResource(deleteMessage, stringResource(R.string.home_category_uncategorized)),
            primaryText = stringResource(R.string.delete),
            onDismiss = { state.deleting = null },
            onConfirm = {
                actions.delete(category.id)
                state.deleting = null
            }
        )
    }

    AskOnScreen(
        subject = categories.takeIf { state.isMovingSelection },
        screen = { request, offered ->
            Screen.MoveToCategory(request, selection().size, counted, offered, nameDescription)
        },
        onAnswer = { target ->
            state.isMovingSelection = false
            if (target != null) {
                actions.move(selection(), target)
                onSelectionMoved()
            }
        }
    )
}

/** Names a category, a new one when [category] is null. */
@Composable
internal fun CategoryNameDialog(
    category: Category?,
    @StringRes description: Int,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val name = rememberTextFieldState(category?.name.orEmpty())
    val trimmed = name.text.trim().toString()

    TextInputDialog(
        title = stringResource(
            if (category == null) R.string.home_category_new_title
            else R.string.home_category_rename_title
        ),
        description = stringResource(description),
        text = name,
        label = stringResource(R.string.home_category_name),
        leadingIcon = MaterialSymbols.Rounded.Category,
        confirmText = stringResource(if (category == null) R.string.add else R.string.rename),
        confirmEnabled = trimmed.isNotEmpty(),
        onConfirm = { onConfirm(trimmed) },
        onDismiss = onDismiss
    )
}
