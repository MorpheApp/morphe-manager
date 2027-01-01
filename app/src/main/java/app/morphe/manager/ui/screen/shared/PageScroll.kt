/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density

/** Gap between the cards of a page's list, see [CompactCardSpacing] for compact ones. */
val CardSpacing = Defaults.SpaceMedium

/**
 * The scroll of the list a [PageScaffold]'s bars float over, which the list hands over as it shows,
 * see [TrackPageScroll]. A pager hands over the open page's list, which takes over from the page
 * left. The scaffold cannot know it otherwise, as its content builds the list.
 */
@Stable
class PageScroll {
    private var source by mutableStateOf<ScrollableState?>(null)

    /**
     * How far the list runs on under the header, see [hiddenAtStart]. None while no list is handed
     * over, such as while one loads, so the header rests bare until there is something under it.
     */
    val scrolledPast: Float get() = source?.hiddenAtStart() ?: 0f

    /** Whether the list rests at its start, as one still loading does. */
    val atStart: Boolean get() = source?.canScrollBackward != true

    /** Whether the list rests at neither end, see [ScrollableState.isMidway]. */
    val isMidway: Boolean get() = source?.isMidway == true

    internal fun track(state: ScrollableState) {
        source = state
    }

    internal fun release(state: ScrollableState) {
        if (source === state) source = null
    }
}

/** The scroll of the [PageScaffold] this is drawn in, null outside of one. */
val LocalPageScroll = staticCompositionLocalOf<PageScroll?> { null }

/** Hands [state], the scroll of a page's list, to the bars floating over it. */
@Composable
fun TrackPageScroll(state: ScrollableState) {
    val scroll = LocalPageScroll.current ?: return
    DisposableEffect(scroll, state) {
        scroll.track(state)
        onDispose { scroll.release(state) }
    }
}

/**
 * The lazy list of a page, running on under its bars and fading at whichever end has more to show,
 * with [PageScrollIndicators] over it.
 *
 * @param query What the rows are searched by, see [RepositionOnNewRows].
 * @param order What else they are filtered, sorted and grouped by.
 * @param showIndicators Off for a page of a [SourcePager], which draws them over all its pages.
 * @param empty What stands in for the rows while there are none, such as an [EmptyState]. It keeps
 *   to the middle of the room that whatever heads the list leaves.
 */
@Composable
fun PageLazyList(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    query: String = "",
    order: Any? = null,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    userScrollEnabled: Boolean = true,
    showIndicators: Boolean = true,
    empty: (@Composable () -> Unit)? = null,
    content: LazyListScope.() -> Unit
) {
    val rowResizing = remember { ListRowResizing() }
    val backdrop = rememberGlassBackdrop()
    RepositionOnNewRows(state, query, order)

    Box(modifier = modifier.fillMaxSize()) {
        CompositionLocalProvider(
            LocalListRowResizing provides rowResizing,
            LocalRowsFadeIn provides rememberLoadLasts()
        ) {
            LazyColumn(
                state = state,
                modifier = Modifier
                    .fillMaxSize()
                    .backdropSource(backdrop)
                    .verticalScrollFade(state),
                contentPadding = rememberListPadding(),
                verticalArrangement = if (empty == null) verticalArrangement else LastInMiddle(verticalArrangement),
                userScrollEnabled = userScrollEnabled
            ) {
                content()
                if (empty != null) {
                    item(key = EMPTY_LIST_KEY) {
                        Box(modifier = Modifier.animatedListItem(this)) { empty() }
                    }
                }
            }
        }

        if (showIndicators) PageScrollIndicators(listState = state, backdrop = backdrop)
    }
}

private const val EMPTY_LIST_KEY = "empty_list"

/** Keeps to [rows] but for the last one, which goes to the middle of the room the others leave. */
private data class LastInMiddle(private val rows: Arrangement.Vertical) : Arrangement.Vertical by rows {
    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        with(rows) { arrange(totalSize, sizes, outPositions) }
        val last = sizes.lastIndex
        outPositions[last] += (totalSize - outPositions[last] - sizes[last]) / 2
    }
}

/**
 * [PageLazyList] for content laid out in full rather than row by row, such as a few sections of
 * details that are never long enough to need a lazy list. It fills the page, so an arrangement
 * around the center holds short content there.
 *
 * @param query What the content is searched by, see [RepositionOnNewRows].
 */
@Composable
fun PageScrollColumn(
    modifier: Modifier = Modifier,
    state: ScrollState = rememberScrollState(),
    query: String = "",
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    content: @Composable ColumnScope.() -> Unit
) {
    val backdrop = rememberGlassBackdrop()
    RepositionOnNewRows(state, query)

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .backdropSource(backdrop)
                .verticalScrollFade(state)
                .verticalScroll(state)
                .padding(LocalPageInsets.current.contentPadding),
            verticalArrangement = verticalArrangement,
            horizontalAlignment = horizontalAlignment,
            content = content
        )

        PageScrollIndicators(scrollState = state, backdrop = backdrop)
    }
}

/**
 * The [ListScrollbar] and [ScrollToTopButton] of a page's list, clear of the bars floating over it,
 * which follow its scroll from here on.
 *
 * @param backdrop The list, which the button blurs.
 * @param alphabetTargets Rows the scrollbar jumps between by letter while [alphabetMode] is on.
 * @param scrollToTop Off while the rows' trailing edge holds drag handles, see [ScrollToTopButton].
 */
@Composable
fun BoxScope.PageScrollIndicators(
    listState: LazyListState,
    backdrop: GlassBackdrop,
    alphabetTargets: List<ScrollTarget> = emptyList(),
    alphabetMode: Boolean = false,
    scrollToTop: Boolean = true
) {
    TrackPageScroll(listState)
    val insets = LocalPageInsets.current
    ListScrollbar(
        listState = listState,
        modifier = Modifier.padding(insets.scrollbarPadding),
        alphabetTargets = alphabetTargets,
        alphabetMode = alphabetMode
    )
    ScrollToTopButton(listState = listState, backdrop = backdrop, enabled = scrollToTop, extraBottomPadding = insets.bottom)
}

/** [PageScrollIndicators] for content laid out in full, see [PageScrollColumn]. */
@Composable
fun BoxScope.PageScrollIndicators(scrollState: ScrollState, backdrop: GlassBackdrop) {
    TrackPageScroll(scrollState)
    val insets = LocalPageInsets.current
    ListScrollbar(scrollState = scrollState, modifier = Modifier.padding(insets.scrollbarPadding))
    ScrollToTopButton(scrollState = scrollState, backdrop = backdrop, extraBottomPadding = insets.bottom)
}

/**
 * The [content] of a page in place of [PageLoading] once it is read, see [rememberLoadedTransition].
 * What it shows can arrive a frame or two late, and a list drawn before that reads as an empty one.
 */
@Composable
fun PageBody(loading: Boolean, content: @Composable () -> Unit) {
    AnimatedContent(
        targetState = loading,
        transitionSpec = rememberLoadedTransition(),
        modifier = Modifier.fillMaxSize(),
        label = "pageBody"
    ) { isLoading ->
        if (isLoading) PageLoading() else content()
    }
}

/** What a page shows while what it holds loads. */
@Composable
fun PageLoading(modifier: Modifier = Modifier) = PageCenter(modifier) { PulsingLogoIndicator(delayed = true) }

/** What a page shows in place of all it holds, such as an [EmptyState], in the middle of the room its bars leave. */
@Composable
fun PageCenter(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier = modifier
            .fillMaxSize()
            // A keyboard can leave it less room than it takes
            .verticalScroll(rememberScrollState())
            .padding(LocalPageInsets.current.contentPadding),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}
