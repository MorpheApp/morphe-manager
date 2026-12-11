/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.sources

import androidx.compose.runtime.*
import app.morphe.manager.ui.screen.shared.SelectionState
import app.morphe.manager.ui.screen.shared.rememberSelectionState

/**
 * What the sources page docks over its lower edge: the panel sources are added from, the options
 * the list is arranged by, or a selection of sources and the reorder it leads to. Held by the
 * screen, whose navigation gives way to whichever is up. Only one ever is, as entering one leaves
 * the others.
 */
@Stable
class SourcesPageState internal constructor(
    /** The sources picked, by uid. */
    val selection: SelectionState<Int>
) {
    var isAddingSource by mutableStateOf(false)
        private set

    var isListOptionsOpen by mutableStateOf(false)

    var isSelecting by mutableStateOf(false)
        private set

    var isReordering by mutableStateOf(false)
        private set

    /**
     * Whether the list shows only the sources needing attention, for the one visit an alert opened
     * the page for. Not saved, and dropped once the user leaves the page or picks a filter.
     */
    var isShowingIssues by mutableStateOf(false)
        private set

    /** True while a panel owns the page's lower edge, which the navigation then gives way to. */
    val isFooterBarVisible: Boolean
        get() = isAddingSource || isListOptionsOpen || isSelecting || isReordering

    /** Opens the panel sources are added from, which the options and a selection give way to. */
    fun openAddSource() {
        exitSelection()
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
            isAddingSource = false
        }
        isListOptionsOpen = !isListOptionsOpen
    }

    /** Starts a selection on the source [uid] was long-pressed on. */
    fun startSelection(uid: Int) {
        isAddingSource = false
        isListOptionsOpen = false
        isSelecting = true
        selection.setAll(listOf(uid))
    }

    fun exitSelection() {
        isSelecting = false
        selection.clear()
    }

    /** Leaves the selection for dragging the sources into a new order, which picks none. */
    fun startReorder() {
        exitSelection()
        isReordering = true
    }

    fun exitReorder() {
        isReordering = false
    }

    fun showIssues() {
        exitSelection()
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
    return remember(selection) { SourcesPageState(selection) }
}
