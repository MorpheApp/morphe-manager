/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import app.morphe.manager.domain.manager.Category
import app.morphe.manager.domain.manager.CategoryState

/** The [items] of a list in one [category] of the user's, or the uncategorized ones when it is null. */
data class CategoryGroup<T>(
    val category: Category?,
    val items: List<T>,
    val collapsed: Boolean
)

/**
 * Buckets this list by the category [state] has the [key] of each item in, with the uncategorized
 * ones last. [expandAll] is used by the search and filter flows to force every group open so
 * matches are visible; empty categories are then dropped too.
 */
fun <T> List<T>.groupedByCategory(
    state: CategoryState,
    expandAll: Boolean,
    key: (T) -> String
): List<CategoryGroup<T>> {
    val byCategory = groupBy { state.assignments[key(it)] }
    val groups = state.categories.map { category ->
        CategoryGroup(category, byCategory[category.id].orEmpty(), !expandAll && category.collapsed)
    }.filterNot { expandAll && it.items.isEmpty() }
    // The store holds no assignment to a category it lacks, so whatever is left has none
    val uncategorized = byCategory[null]?.let { CategoryGroup(null, it, !expandAll && state.uncategorizedCollapsed) }
    return groups + listOfNotNull(uncategorized)
}
