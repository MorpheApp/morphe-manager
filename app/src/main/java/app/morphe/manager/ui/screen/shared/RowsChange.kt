/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/** How a page comes to show other rows, which decides where its list goes on from. */
internal enum class RowsChange {
    /** A search narrows the rows there were. */
    SEARCH_BEGUN,

    /** Another query takes the place of the last one. */
    NEW_QUERY,

    /** The search is over, which brings the rows it narrowed back as they were. */
    SEARCH_ENDED,

    /** The rows are filtered, sorted or grouped another way. */
    NEW_ORDER
}

/**
 * Calls [onChange] in the pass that brings another [query], which is empty while nothing is searched
 * for, or another [order], what else the rows are filtered, sorted and grouped by.
 */
@Composable
internal fun OnRowsChange(query: String, order: Any?, onChange: (RowsChange) -> Unit) {
    OnValueChange(query to order) { [lastQuery, lastOrder] ->
        onChange(
            when {
                order != lastOrder -> RowsChange.NEW_ORDER
                lastQuery.isEmpty() -> RowsChange.SEARCH_BEGUN
                query.isEmpty() -> RowsChange.SEARCH_ENDED
                else -> RowsChange.NEW_QUERY
            }
        )
    }
}

/**
 * The place a list was left at for a search, which is only a detour: once it ends, the list is back
 * where it was. Rows in a new order leave no such place, so they start over.
 */
internal class SearchDetour(index: Int = 0, offset: Int = 0) {
    var index = index
        private set
    var offset = offset
        private set

    /**
     * Takes [list] to where it goes on from after a [change]. Left to itself it holds on to whichever
     * row led it, which other rows leave somewhere in the middle.
     */
    fun reposition(list: LazyListState, change: RowsChange) {
        when (change) {
            RowsChange.SEARCH_BEGUN -> leaveAt(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
            RowsChange.NEW_ORDER -> leaveAt(0, 0)
            RowsChange.NEW_QUERY -> Unit
            RowsChange.SEARCH_ENDED -> return list.requestScrollToItem(index, offset)
        }
        list.requestScrollToItem(0)
    }

    private fun leaveAt(index: Int, offset: Int) {
        this.index = index
        this.offset = offset
    }

    companion object {
        val Saver = listSaver<SearchDetour, Int>(
            save = { listOf(it.index, it.offset) },
            restore = { [index, offset] -> SearchDetour(index, offset) }
        )
    }
}

/** A [SearchDetour] kept with its page, so a search still leads back after a trip to another screen. */
@Composable
internal fun rememberSearchDetour() = rememberSaveable(saver = SearchDetour.Saver) { SearchDetour() }

/**
 * Starts the list of [state] over from its top once its rows are searched by another [query] or come
 * in another [order], and takes it back to where it stood once the search is over, see [SearchDetour].
 * Requested in the pass that brings the change, so the list is laid out there at once rather than a
 * frame later.
 *
 * @param query What the rows are searched by, empty while they are not.
 * @param order What else they are filtered, sorted and grouped by.
 * @param detour Shared by the calls a list with orders under rules of their own takes.
 * @param enabled Off for a change that leaves the list where it is, such as an order saved by dragging.
 */
@Composable
internal fun RepositionOnNewRows(
    state: LazyListState,
    query: String = "",
    order: Any? = null,
    detour: SearchDetour = rememberSearchDetour(),
    enabled: Boolean = true
) {
    OnRowsChange(query, order) { change -> if (enabled) detour.reposition(state, change) }
}

/** How long the content has to settle once a search is over, well past what its rows take to unfold. */
private val UnfoldTimeout = 1.seconds

/**
 * [RepositionOnNewRows] for content laid out in full. It scrolls no further than it reaches, and the
 * rows a search folded away take a while to unfold, so the way back follows them down, unless the
 * user scrolls on meanwhile.
 */
@Composable
internal fun RepositionOnNewRows(state: ScrollState, query: String) {
    var place by rememberSaveable { mutableIntStateOf(0) }
    // Before what the search leaves is laid out, which cuts the scroll down to its height
    OnValueChange(query) { last -> if (last.isEmpty()) place = state.value }

    val currentQuery by rememberUpdatedState(query)
    LaunchedEffect(state) {
        snapshotFlow { currentQuery }.drop(1).collectLatest { shownQuery ->
            val target = if (shownQuery.isEmpty()) place else 0
            state.scrollTo(target)
            withTimeoutOrNull(UnfoldTimeout) {
                snapshotFlow { state.maxValue to state.isScrollInProgress }
                    .takeWhile { [_, isScrolling] -> !isScrolling }
                    .collect { state.scrollTo(target) }
            }
        }
    }
}
