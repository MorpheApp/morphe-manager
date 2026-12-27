/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import app.morphe.manager.ui.model.HomeAppItem
import app.morphe.manager.ui.screen.shared.ScrollTarget
import app.morphe.manager.ui.screen.shared.buildIndexedScrollTargets
import app.morphe.manager.ui.screen.shared.buildScrollTargets

internal fun buildFlatHomeScrollTargets(items: List<HomeAppItem>): List<ScrollTarget> =
    buildIndexedScrollTargets(items) { item -> item.scrollLabelSource() }

/** Counts the category header rows so the targets line up with the rendered list. */
internal fun buildGroupedHomeScrollTargets(groups: List<HomeCategoryGroup>): List<ScrollTarget> =
    buildScrollTargets { emit ->
        var listIndex = 0
        groups.forEach { group ->
            listIndex += 1 // Header row
            if (group.collapsed) return@forEach
            group.items.forEach { item ->
                emit(listIndex, item.scrollLabelSource())
                listIndex += 1
            }
        }
    }

/** Cards after a header that share a screen with it, a low one included. */
private const val CARDS_NEAR_HEADER = 3

/**
 * The list row that brings the first of the apps [ids] in the group [groupKey] into view, together
 * with the group's header when that is near, or null when the group is not listed.
 */
internal fun List<HomeCategoryGroup>.rowOf(groupKey: String, ids: Set<String>): Int? {
    var header = 0
    forEach { group ->
        if (group.selectionKey() == groupKey) {
            val card = if (group.collapsed) -1 else group.items.indexOfFirst { it.id in ids }
            return if (card < CARDS_NEAR_HEADER) header else header + 1 + card
        }
        header += 1 + if (group.collapsed) 0 else group.items.size
    }
    return null
}

private fun HomeAppItem.scrollLabelSource(): String = displayName.ifBlank { packageName }
