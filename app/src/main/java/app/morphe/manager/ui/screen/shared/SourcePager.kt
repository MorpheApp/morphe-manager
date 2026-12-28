/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The sources a dialog has a page for, turned to by a [SourceTabRow] or a swipe across the
 * [SourcePager]. Each source keeps its own scroll, whichever page a search leaves it on.
 */
@Stable
class SourcePagerState internal constructor(
    internal val pager: PagerState,
    private val listStates: MutableMap<Int, LazyListState>,
    private val scope: CoroutineScope,
    uids: State<List<Int>>
) {
    internal val uids by uids

    /**
     * The page in view, or -1 without any. The pager settles its own page as the count changes, so
     * a frame can arrive holding an index past the last one.
     */
    val openIndex: Int get() = pager.currentPage.coerceAtMost(uids.lastIndex)

    /** The page last come to rest on, which leaves out the ones a swipe passes over. */
    val settledIndex: Int get() = pager.settledPage

    internal fun listStateOf(uid: Int) = listStates.getOrPut(uid) { LazyListState() }

    fun open(index: Int) {
        scope.launch { pager.animateScrollToPage(index) }
    }
}

/**
 * Pages for the sources [uids], which a search may narrow. The open page is held to its source
 * rather than to its index, and gives way to the first one left when a search drops that source.
 */
@Composable
fun rememberSourcePagerState(uids: List<Int>): SourcePagerState {
    val currentUids = rememberUpdatedState(uids)
    val pager = rememberPagerState { currentUids.value.size }
    val scope = rememberCoroutineScope()
    val listStates = rememberSaveable(saver = ListStatesSaver) { mutableMapOf() }

    // One collector outlives every change: an effect keyed on the search would be torn down by the
    // next keystroke, leaving the pager halfway between two sources
    LaunchedEffect(pager) {
        // Only the settled page counts, so pages a swipe passes over are not a choice
        var openUid: Int? = null
        launch {
            snapshotFlow { pager.settledPage }.collect { page ->
                currentUids.value.getOrNull(page)?.let { openUid = it }
            }
        }
        snapshotFlow { currentUids.value }.collect { shown ->
            val target = shown.indexOf(openUid ?: return@collect)
            if (target == pager.currentPage) return@collect
            if (target >= 0) {
                // The same source at a new index, so it must not appear to move
                pager.scrollToPage(target)
            } else if (shown.isNotEmpty()) {
                // The open source lost every row: follow to one that kept some
                pager.animateScrollToPage(0)
            }
        }
    }

    return remember(pager, listStates, scope) { SourcePagerState(pager, listStates, scope, currentUids) }
}

private val ListStatesSaver = listSaver<MutableMap<Int, LazyListState>, Int>(
    save = { states ->
        states.flatMap { [uid, state] ->
            listOf(uid, state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset)
        }
    },
    restore = { saved ->
        saved.chunked(3).associateTo(mutableMapOf()) { [uid, index, offset] -> uid to LazyListState(index, offset) }
    }
)

/**
 * The pages of [state], each a lazy list scrolled by the state it is handed, such as a
 * [DialogLazyList] without its indicators. The pager clips a page to its own bounds, so one set of
 * indicators is drawn over all of them, out at the dialog's edge.
 */
@Composable
fun SourcePager(
    state: SourcePagerState,
    modifier: Modifier = Modifier,
    page: @Composable (index: Int, listState: LazyListState, modifier: Modifier) -> Unit
) {
    // A remote stays on its source's page, the tabs being the way to the others
    val pageFocus = rememberPagerPageFocus()
    val backdrop = rememberGlassBackdrop()
    Box(modifier = modifier) {
        HorizontalPager(state = state.pager, modifier = Modifier.fillMaxSize().backdropSource(backdrop)) { index ->
            val uid = state.uids.getOrNull(index) ?: return@HorizontalPager
            page(index, state.listStateOf(uid), pageFocus.fillMaxSize())
        }
        state.uids.getOrNull(state.openIndex)?.let {
            DialogScrollIndicators(listState = state.listStateOf(it), backdrop = backdrop)
        }
    }
}
