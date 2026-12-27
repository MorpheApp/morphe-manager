/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import androidx.compose.runtime.Stable
import app.morphe.manager.domain.manager.CategoryStore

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

    /** Puts [items] in a category, or in none when [categoryId] is null. */
    fun move(items: Set<K>, categoryId: String?) = store.assign(items.mapTo(mutableSetOf(), key), categoryId)

    /** Puts [items] in a new category called [name], unless that is blank. */
    fun moveToNew(items: Set<K>, name: String) {
        store.create(name)?.let { move(items, it) }
    }
}
