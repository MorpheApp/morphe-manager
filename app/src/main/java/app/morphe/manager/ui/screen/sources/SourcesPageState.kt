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
import app.morphe.manager.domain.manager.Category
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
 * What the sources page docks over its lower edge: the panel sources are added from, the options
 * the list is arranged by, a selection of sources and the reorder it leads to, or the same for a
 * category of them. Held by the screen, whose navigation gives way to whichever is up. Only one
 * ever is, as entering one leaves the others.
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

    var isListOptionsOpen by mutableStateOf(false)

    var isSelecting by mutableStateOf(false)
        private set

    var reorder by mutableStateOf<SourceReorder?>(null)
        private set

    /** The category whose actions are open. */
    var activeCategory by mutableStateOf<Category?>(null)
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

    /** True while a panel owns the page's lower edge, which the navigation then gives way to. */
    val isFooterBarVisible: Boolean
        get() = isAddingSource || isListOptionsOpen || isSelecting || activeCategory != null || isReordering

    /** Opens the panel sources are added from, which the options and a selection give way to. */
    fun openAddSource() {
        exitSelection()
        closeCategory()
        isListOptionsOpen = false
        isAddingSource = true
    }

    fun closeAddSource() {
        isAddingSource = false
    }

    /** Opens or closes the options the list is arranged by, which a selection gives way to. */
    fun toggleListOptions() {
        if (!isListOptionsOpen) {
            exitSelection()
            closeCategory()
            isAddingSource = false
        }
        isListOptionsOpen = !isListOptionsOpen
    }

    /** Starts a selection on the source [uid] was long-pressed on. */
    fun startSelection(uid: Int) {
        isAddingSource = false
        isListOptionsOpen = false
        closeCategory()
        isSelecting = true
        selection.setAll(listOf(uid))
    }

    fun exitSelection() {
        isSelecting = false
        selection.clear()
    }

    /** Opens the actions of the [category] long-pressed. */
    fun openCategory(category: Category) {
        isAddingSource = false
        isListOptionsOpen = false
        activeCategory = category
    }

    fun closeCategory() {
        activeCategory = null
    }

    /**
     * Leaves the selection for dragging the sources into a new order, which picks none. Only those
     * of [category] are listed and moved when it is given.
     */
    fun startReorder(category: CategoryGroup<PatchBundleSource>?) {
        exitSelection()
        reorder = SourceReorder.Sources(category)
    }

    /** Leaves the actions of a category for dragging all of them, now in [order], into a new one. */
    fun startCategoryReorder(order: List<String>) {
        closeCategory()
        reorder = SourceReorder.Categories(order)
    }

    fun exitReorder() {
        reorder = null
    }

    fun showIssues() {
        exitSelection()
        closeCategory()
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
