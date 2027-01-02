/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.domain.manager.Category
import app.morphe.manager.ui.model.CategoryTarget
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/**
 * Page of the places the items picked in a list can be moved to: a new category, one of the
 * [categories] or none.
 *
 * @param picked Counts the items.
 * @param nameDescription Says what the name of a category is for.
 * @param onMove Told where the items go.
 */
@Composable
fun MoveToCategoryScreen(
    picked: String,
    categories: List<Category>,
    @StringRes nameDescription: Int,
    onMove: (CategoryTarget) -> Unit,
    onBack: () -> Unit
) {
    var isNamingCategory by rememberSaveable { mutableStateOf(false) }

    HeroScaffold(title = stringResource(R.string.home_category_move_to), subject = picked, onBack = onBack) {
        SettingsGroup {
            SettingsItem(
                onClick = { isNamingCategory = true },
                icon = MaterialSymbols.Rounded.Add,
                title = stringResource(R.string.home_category_add),
                trailingContent = null
            )
            SettingsItem(
                onClick = { onMove(CategoryTarget.Existing(null)) },
                icon = MaterialSymbols.Rounded.Folder_off,
                title = stringResource(R.string.home_category_uncategorized),
                trailingContent = null
            )
            categories.forEach { category ->
                SettingsItem(
                    onClick = { onMove(CategoryTarget.Existing(category.id)) },
                    icon = MaterialSymbols.Rounded.Folder,
                    title = category.name,
                    trailingContent = null
                )
            }
        }
    }

    if (isNamingCategory) {
        CategoryNameDialog(
            category = null,
            description = nameDescription,
            onDismiss = { isNamingCategory = false },
            onConfirm = { onMove(CategoryTarget.New(it)) }
        )
    }
}
