/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import androidx.compose.runtime.Stable
import app.morphe.manager.domain.manager.CategoryStore
import app.morphe.manager.ui.model.CategoryTarget

/**
 * What the user does to the categories of one list, kept in [store]. The screens know the items of
 * the list by [K], and [key] gives the text the store has them under.
 */
@Stable
class CategoryActions<K> internal constructor(
    private val store: CategoryStore,
    private val key: (K) -> String
) {
    fun rename(categoryId: String, name: String) = store.rename(categoryId, name)

    fun delete(categoryId: String) = store.delete(categoryId)

    fun saveOrder(categoryIds: List<String>) = store.saveOrder(categoryIds)

    /** Folds or unfolds a category, or the uncategorized items when [categoryId] is null. */
    fun toggleCollapsed(categoryId: String?) = store.toggleCollapsed(categoryId)

    /** Puts [items] where the [target] says, or leaves them where they are when that is a new category without a name. */
    fun move(items: Set<K>, target: CategoryTarget) {
        val categoryId = when (target) {
            is CategoryTarget.Existing -> target.id
            is CategoryTarget.New -> store.create(target.name) ?: return
        }
        store.assign(items.mapTo(mutableSetOf(), key), categoryId)
    }
}
