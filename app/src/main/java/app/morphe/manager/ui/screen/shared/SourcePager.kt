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

/** One source's list: its scroll, and where a search in it leads back to. */
internal class SourceList(val scroll: LazyListState = LazyListState(), val detour: SearchDetour = SearchDetour())

/**
 * The sources a screen has a page for, turned to by a [SourceTabRow] or a swipe across the
 * [SourcePager]. Each source keeps its own scroll.
 */
@Stable
class SourcePagerState internal constructor(
    internal val pager: PagerState,
    private val lists: MutableMap<Int, SourceList>,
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

    internal fun listStateOf(uid: Int) = lists.getOrPut(uid) { SourceList() }.scroll

    /** Repositions every source's list, the ones out of view included, see [RepositionOnNewRows]. */
    internal fun reposition(change: RowsChange) = lists.values.forEach { it.detour.reposition(it.scroll, change) }

    fun open(index: Int) {
        scope.launch { pager.animateScrollToPage(index) }
    }
}

/**
 * Pages for the sources [uids], which a search may narrow. The open page is held to its source
 * rather than to its index. A search that drops that source shows the first one left in its place,
 * and leads back to it once it finds it again or is over, unless another page was turned to.
 *
 * @param query What the rows of every page are searched by, see [RepositionOnNewRows].
 * @param order What else they are filtered, sorted and grouped by.
 */
@Composable
fun rememberSourcePagerState(uids: List<Int>, query: String = "", order: Any? = null): SourcePagerState {
    val currentUids = rememberUpdatedState(uids)
    val pager = rememberPagerState { currentUids.value.size }
    val scope = rememberCoroutineScope()
    val lists = rememberSaveable(saver = SourceListsSaver) { mutableMapOf() }
    var openUid by rememberSaveable { mutableStateOf<Int?>(null) }
    // Shown in place of the open source while a search leaves that one without rows
    var standIn by rememberSaveable { mutableStateOf<Int?>(null) }

    // One collector outlives every change: an effect keyed on the search would be torn down by the
    // next keystroke, leaving the pager halfway between two sources
    LaunchedEffect(pager) {
        var lastShown = emptyList<Int>()
        snapshotFlow { currentUids.value to pager.settledPage }.collect { [shown, page] ->
            if (openUid == null || shown == lastShown) {
                lastShown = shown
                // Only the settled page counts, so pages a swipe passes over are not a choice
                val settled = shown.getOrNull(page)
                if (settled != null && settled != standIn) {
                    openUid = settled
                    standIn = null
                }
                return@collect
            }
            lastShown = shown

            val lastStandIn = standIn
            standIn = when {
                openUid in shown -> null
                lastStandIn in shown -> lastStandIn
                else -> shown.firstOrNull()
            }
            val target = shown.indexOf(standIn ?: openUid)
            if (target < 0 || target == pager.currentPage) return@collect
            // A move of its own, as a swipe that takes the pager over cancels it
            launch {
                // Only a source taking the place of another is seen to move in
                if (standIn == null || standIn == lastStandIn) pager.scrollToPage(target)
                else pager.animateScrollToPage(target)
            }.join()
        }
    }

    val state = remember(pager, lists, scope) { SourcePagerState(pager, lists, scope, currentUids) }
    OnRowsChange(query, order) { state.reposition(it) }
    return state
}

private val SourceListsSaver = listSaver<MutableMap<Int, SourceList>, Int>(
    save = { lists ->
        lists.flatMap { [uid, list] ->
            listOf(
                uid,
                list.scroll.firstVisibleItemIndex,
                list.scroll.firstVisibleItemScrollOffset,
                list.detour.index,
                list.detour.offset
            )
        }
    },
    restore = { saved ->
        saved.chunked(5).associateTo(mutableMapOf()) { [uid, index, offset, leftIndex, leftOffset] ->
            uid to SourceList(LazyListState(index, offset), SearchDetour(leftIndex, leftOffset))
        }
    }
)

/**
 * The pages of [state], each a lazy list scrolled by the state it is handed, such as a
 * [PageLazyList] without its indicators. The pager clips a page to its own bounds, so one set of
 * indicators is drawn over all of them, out at the screen's edge.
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
            PageScrollIndicators(listState = state.listStateOf(it), backdrop = backdrop)
        }
    }
}
