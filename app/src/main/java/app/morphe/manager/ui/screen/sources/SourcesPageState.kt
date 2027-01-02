/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.sources

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import app.morphe.manager.domain.bundles.PatchBundleSource
import app.morphe.manager.ui.model.CategoryGroup
import app.morphe.manager.ui.screen.shared.CategoryDialogsState
import app.morphe.manager.ui.screen.shared.SelectionState
import app.morphe.manager.ui.screen.shared.rememberSelectionState

/** What is being dragged into a new order on the sources page. */
sealed interface SourceReorder {
    /** The sources of [category] among themselves, or all of them when it is null. */
    class Sources(val category: CategoryGroup<PatchBundleSource>?) : SourceReorder {
        val uids: Set<Int>? = category?.items?.mapTo(mutableSetOf()) { it.uid }
    }

    /** The categories, by id, in the [order] they are dragged into so far. */
    class Categories(val order: List<String>) : SourceReorder
}

/**
 * What the sources page is taken up with: the panel sources are added from, a selection of sources, or
 * a reorder of them or of their categories. Held by the screen, whose navigation gives way to whichever
 * is up. Only one ever is, as entering one leaves the others.
 */
@Stable
class SourcesPageState internal constructor(
    /** The sources picked, by uid. */
    val selection: SelectionState<Int>,
    val listState: LazyListState,
    addingSource: MutableState<Boolean>,
    showingIssues: MutableState<Boolean>
) {
    /** Whether the add panel is open. Kept while the picker it opens for files covers the page. */
    var isAddingSource by addingSource
        private set

    val isSelecting: Boolean
        get() = selection.isActive

    var reorder by mutableStateOf<SourceReorder?>(null)
        private set

    val categoryDialogs = CategoryDialogsState()

    val isReordering: Boolean
        get() = reorder != null

    /**
     * Whether the list shows only the sources needing attention, for the one visit an alert opened
     * the page for. Kept while a screen the page opened covers it, and dropped once the user turns to
     * another page or picks a filter.
     */
    var isShowingIssues by showingIssues
        private set

    /** True while any of these is up, which the navigation gives way to. */
    val isEditing: Boolean
        get() = isAddingSource || isSelecting || isReordering

    /** Opens the panel sources are added from, which a selection gives way to. */
    fun openAddSource() {
        selection.end()
        isAddingSource = true
    }

    fun closeAddSource() {
        isAddingSource = false
    }

    /** Starts a selection on the source [uid] was long-pressed on. */
    fun startSelection(uid: Int) {
        isAddingSource = false
        selection.pick(uid)
    }

    /**
     * Leaves the selection for dragging the sources into a new order, which picks none. Only those
     * of [category] are listed and moved when it is given.
     */
    fun startReorder(category: CategoryGroup<PatchBundleSource>?) {
        selection.end()
        reorder = SourceReorder.Sources(category)
    }

    /** Starts dragging the categories, by id and now in [order], into a new one. */
    fun startCategoryReorder(order: List<String>) {
        isAddingSource = false
        reorder = SourceReorder.Categories(order)
    }

    fun exitReorder() {
        reorder = null
    }

    fun showIssues() {
        selection.end()
        exitReorder()
        isShowingIssues = true
    }

    fun stopShowingIssues() {
        isShowingIssues = false
    }
}

@Composable
fun rememberSourcesPageState(): SourcesPageState {
    val selection = rememberSelectionState<Int>()
    val listState = rememberLazyListState()
    val addingSource = rememberSaveable { mutableStateOf(false) }
    val showingIssues = rememberSaveable { mutableStateOf(false) }
    return remember(selection, listState, addingSource, showingIssues) {
        SourcesPageState(selection, listState, addingSource, showingIssues)
    }
}
