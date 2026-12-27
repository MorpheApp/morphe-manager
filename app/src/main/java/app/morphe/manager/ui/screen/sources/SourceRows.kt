/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.sources

import app.morphe.manager.domain.bundles.PatchBundleSource
import app.morphe.manager.ui.model.CategoryGroup
import app.morphe.manager.ui.screen.shared.orderedBy
import app.morphe.manager.ui.viewmodel.SourceListState

/** A row of the sources page's list: the header of a category, or the card of a source. */
internal sealed interface SourceRow {
    data class Header(val group: CategoryGroup<PatchBundleSource>) : SourceRow
    data class Card(val source: PatchBundleSource) : SourceRow

    val key: Any
        get() = when (this) {
            is Header -> "category_${group.category?.id ?: "uncategorized"}"
            is Card -> source.uid
        }
}

/**
 * The rows [arranged] is listed in: under the headers of the user's categories where [isGrouped],
 * all of them open where [expandAll], and only what is being moved while [reorder] is under way.
 */
internal fun SourceListState.rows(
    arranged: List<PatchBundleSource>,
    isGrouped: Boolean,
    expandAll: Boolean,
    reorder: SourceReorder?
): List<SourceRow> = when {
    // The headers alone, so one is dragged past the next rather than past all it holds
    reorder is SourceReorder.Categories -> grouped(arranged, expandAll = false)
        .filter { it.category != null }
        .orderedBy(reorder.order) { it.category?.id }
        .map { SourceRow.Header(it.copy(collapsed = true)) }

    reorder is SourceReorder.Sources -> arranged
        .filter { reorder.uids?.contains(it.uid) != false }
        .map { SourceRow.Card(it) }

    isGrouped -> grouped(arranged, expandAll).flatMap { group ->
        listOf(SourceRow.Header(group)) +
                if (group.collapsed) emptyList() else group.items.map { SourceRow.Card(it) }
    }

    else -> arranged.map { SourceRow.Card(it) }
}
