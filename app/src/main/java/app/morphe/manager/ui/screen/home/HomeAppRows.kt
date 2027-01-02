/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.domain.manager.HomeAppCategoryViewMode
import app.morphe.manager.ui.model.HomeAppItem
import app.morphe.manager.ui.model.LeftOutApp
import app.morphe.manager.ui.screen.shared.orderedBy
import app.morphe.manager.ui.screen.sources.appMatchesQuery

/** What the apps page lists of a [HomeAppListUi], read alike by its header, its list and the bar under it. */
@Immutable
internal data class HomeAppRows(
    /** The cards the search and the filter leave. */
    val items: List<HomeAppItem>,
    /** The hidden apps a search turns up, which nothing else shows. */
    val hidden: List<HomeAppItem>,
    /** The apps left out of their sources that a search turns up. */
    val leftOut: List<LeftOutApp>,
    /** The groups [items] stand in, none in a flat list. */
    val groups: List<HomeCategoryGroup>,
    /** The cards being dragged into a new order, none while they are not. */
    val reordered: List<HomeAppItem>,
    /**
     * The group holding all that is picked, with every card of it. A selection spread over several
     * groups has none, as one in a flat list does.
     */
    val selectionGroup: HomeCategoryGroup?
) {
    /** What "select all" reaches: the cards listed, those of the [selectionGroup] alone where there is one. */
    val selectable: List<HomeAppItem>
        get() {
            val group = selectionGroup ?: return items
            val ids = group.items.mapTo(HashSet()) { it.id }
            return items.filter { it.id in ids }
        }
}

/** The [HomeAppRows] of [apps] searched by [query], as the selection and the reorder in [state] have them. */
@Composable
internal fun rememberHomeAppRows(apps: HomeAppListUi, state: HomeAppsSectionState, query: String): HomeAppRows {
    val filterMode = apps.filterMode
    val isSearching = query.isNotBlank()
    val uncategorizedTitle = stringResource(R.string.home_category_uncategorized)

    val items = remember(apps.visible, query, filterMode) {
        apps.visible.filter { filterMode.matches(it) && it.matches(query) }
    }
    val hidden = remember(apps.hidden, query, filterMode) {
        if (!isSearching) emptyList() else apps.hidden.filter { filterMode.matches(it) && it.matches(query) }
    }
    // None of the statuses a filter goes by is theirs
    val leftOut = remember(apps.leftOut, query, filterMode) {
        if (!isSearching || filterMode.isActive) emptyList()
        else apps.leftOut.filter { appMatchesQuery(it.packageName, it.displayName, query) }
    }

    val groups = remember(items, apps.categoryViewMode, apps.categoryState, apps.sourceGroups, uncategorizedTitle) {
        apps.groupsOf(items, uncategorizedTitle, expandAll = isSearching || filterMode.isActive)
    }
    val arrangedGroups = remember(groups, state.groupOrder) {
        state.groupOrder?.let { order -> groups.orderedBy(order) { it.id } } ?: groups
    }

    val itemsById = remember(apps.visible) { apps.visible.associateBy { it.id } }
    val reorderedIds = if (state.isReorderMode) state.reorderedIds else emptyList()
    val reordered = remember(itemsById, reorderedIds) { reorderedIds.mapNotNull(itemsById::get) }

    // Of every card rather than those a filter leaves, as a reorder moves them all
    val hasSelection = state.selectedPackages.isNotEmpty
    val wholeGroups = remember(hasSelection, apps, uncategorizedTitle) {
        if (!hasSelection) return@remember emptyList()
        apps.groupsOf(apps.visible, uncategorizedTitle, expandAll = true)
            .map { group -> group to group.items.mapTo(HashSet()) { it.id } }
    }
    val selectionGroup by remember(wholeGroups) {
        derivedStateOf {
            val picked = state.selectedPackages.keys
            if (picked.isEmpty()) return@derivedStateOf null
            val holding = wholeGroups.filter { [_, ids] -> ids.containsAll(picked) }
            // An app can stand in several groups, of which the one it was picked in counts
            (holding.firstOrNull { [group, _] -> group.key == state.pickedGroupKey } ?: holding.firstOrNull())?.first
        }
    }

    return HomeAppRows(items, hidden, leftOut, arrangedGroups, reordered, selectionGroup)
}

/** Whether [query] finds this card, by the package a copy is installed under too, which alone tells it from its app. */
private fun HomeAppItem.matches(query: String): Boolean =
    appMatchesQuery(packageName, displayName, query) || id.contains(query, ignoreCase = true)

/** [items] in the groups this list is shown in, none in a flat one. [expandAll] keeps every group open. */
private fun HomeAppListUi.groupsOf(
    items: List<HomeAppItem>,
    uncategorizedTitle: String,
    expandAll: Boolean
): List<HomeCategoryGroup> = when (categoryViewMode) {
    HomeAppCategoryViewMode.ALL_APPS -> emptyList()
    HomeAppCategoryViewMode.CUSTOM -> buildHomeCategoryGroups(
        items = items,
        categoryState = categoryState,
        uncategorizedTitle = uncategorizedTitle,
        ignoreCollapsed = expandAll
    )
    HomeAppCategoryViewMode.SOURCES -> buildHomeSourceGroups(
        items = items,
        sourceGroups = sourceGroups,
        uncategorizedTitle = uncategorizedTitle,
        uncategorizedCollapsed = categoryState.uncategorizedCollapsed,
        ignoreCollapsed = expandAll
    )
}
