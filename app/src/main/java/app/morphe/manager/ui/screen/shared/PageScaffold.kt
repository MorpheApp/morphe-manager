/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * Room the content of a [PageScaffold] leaves for what stands around it: [top] for the header,
 * [bottom] for whatever covers the lower edge of the page, and [horizontal] each side, which centers
 * the content column on a screen wider than it.
 *
 * @param scrollbarBottom Where the scrollbar ends, below [bottom] where it runs on past a footer.
 */
@Immutable
data class PageInsets(
    val top: Dp = 0.dp,
    val bottom: Dp = 0.dp,
    val horizontal: Dp = 0.dp,
    val scrollbarBottom: Dp = bottom
) {
    /** Padding of what scrolls on under the page's bars, which both of its ends come out from under. */
    val contentPadding: PaddingValues
        get() = PaddingValues(
            start = horizontal,
            top = top + Defaults.SpaceMedium,
            end = horizontal,
            bottom = bottom + Defaults.SpaceLarge
        )

    /** Room the scrollbar keeps from the bars, an even step clear of each so both ends show past rounded corners. */
    val scrollbarPadding: PaddingValues
        get() = PaddingValues(top = top + Defaults.SpaceMedium, bottom = scrollbarBottom + Defaults.SpaceMedium)
}

/** The insets of the [PageScaffold] this is drawn in, none outside of one. */
val LocalPageInsets = compositionLocalOf { PageInsets() }

/**
 * [PageInsets.contentPadding] of a list, whose last row stands [gap] clear of the bar under it. The
 * room for a bar is given at once, as a list resting at its end would be pushed off it by less, and
 * is eased back once the bar is gone, so the last rows settle rather than jump.
 *
 * @param extraTop Starts the list lower, by what eases in under the header, such as the alerts.
 */
@Composable
fun rememberListPadding(gap: Dp = Defaults.SpaceLarge, extraTop: () -> Dp = { 0.dp }): PaddingValues {
    val insets = LocalPageInsets.current
    val room = insets.bottom + gap
    val easedRoom = animateDpAsState(
        targetValue = room,
        animationSpec = tween(Defaults.ANIMATION_DURATION, easing = FastOutSlowInEasing),
        label = "list_room"
    )
    return remember(insets, room, easedRoom, extraTop) {
        ListPadding(insets, bottom = { maxOf(room, easedRoom.value) }, extraTop = extraTop)
    }
}

/** What eases is read where the list is measured, so it only lays the list out again. */
@Stable
private class ListPadding(
    private val insets: PageInsets,
    private val bottom: () -> Dp,
    private val extraTop: () -> Dp
) : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: LayoutDirection) = insets.horizontal
    override fun calculateTopPadding() = insets.top + Defaults.SpaceMedium + extraTop()
    override fun calculateRightPadding(layoutDirection: LayoutDirection) = insets.horizontal
    override fun calculateBottomPadding() = bottom()
}

/**
 * The frame of every page: its [header] stays in place while the [content] scrolls on under it,
 * blurred on a band the header lays down once something runs under it. The header, the content and
 * the bars at the bottom keep to one centered column, see [contentColumn], while the band and the
 * scroll reach the screen's edges. The keyboard is left out of the page, so a focused field always
 * scrolls into view.
 *
 * The content leaves room for the bars through [LocalPageInsets], as a [PageLazyList] and a
 * [PageScrollColumn] do on their own.
 *
 * @param header A [PageHeader] and what stays in place under it, such as the tabs between sources.
 *   Null for a page its content heads, such as a [FailureDetails], which still starts clear of the
 *   status bar.
 * @param accentColor Color of the app or source the page is about, which its header, content and
 *   buttons take on, see [ProvideAccent].
 * @param alwaysShowBand Keeps the band down at rest too, for a page about one app or source rather
 *   than a list to browse.
 * @param footer The page's actions, of which those in a [FoldsOnScroll] make way for the list.
 * @param bottomBar Takes the place of the [footer] while there is one, such as a [DockedPanel] while
 *   a selection is being made. It clears the navigation bar itself.
 * @param hideFooterWhileTyping Folds the [footer] away while the keyboard is up, for a list whose
 *   search wants every row of room. A page whose actions work on what is typed leaves it off.
 * @param bottomInsets What covers the lower edge from outside the page, such as the navigation
 *   floating over the pages of the main screen.
 * @param underHeader Focus of what floats over the page below the header, see [FloatingBarsRegion].
 * @param onHeaderHeightChange Told the header's height, for what floats over the page below it.
 * @param sidePane A second pane set beside the [content], such as what acts on what the list shows.
 *   The [header] spans both and the [footer] stands under this one. Only for a window with the room,
 *   see [hasRoomForPanes].
 */
@Composable
fun PageScaffold(
    header: (@Composable ColumnScope.() -> Unit)?,
    modifier: Modifier = Modifier,
    accentColor: Color? = null,
    alwaysShowBand: Boolean = false,
    footer: (@Composable () -> Unit)? = null,
    bottomBar: (@Composable () -> Unit)? = null,
    hideFooterWhileTyping: Boolean = false,
    bottomInsets: WindowInsets = WindowInsets.navigationBars,
    underHeader: FloatingBarsRegion? = null,
    onHeaderHeightChange: (Dp) -> Unit = {},
    sidePane: (@Composable BoxScope.() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val backdrop = rememberGlassBackdrop()
    val scroll = remember { PageScroll() }
    val gutter = rememberWindowSize().contentPadding
    val split = sidePane != null
    val columnWidth = if (split) Defaults.SplitContentMaxWidth else Defaults.ContentMaxWidth
    // A list back at its start shows the whole header however it got there, as a jump made in
    // code, such as to the top or onto another page, leaves no scroll for the header to follow
    val headerCollapse = rememberScrollCollapse { !scroll.atStart }
    // Side by side the buttons stand over a pane of their own on a screen with the room for them
    val footerFolds = buttonsFoldOnScroll() && !split
    val footerCollapse = rememberScrollCollapse { footerFolds && scroll.isMidway }

    ProvideAccent(accentColor) {
        CompositionLocalProvider(LocalPageScroll provides scroll) {
            FloatingBarsLayout(
                modifier = modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.ime.only(WindowInsetsSides.Bottom)),
                underTopBar = underHeader,
                topBar = {
                    if (header != null) {
                        PinnedHeader(
                            scrolledPast = { if (alwaysShowBand) Float.MAX_VALUE else scroll.scrolledPast },
                            backdrop = backdrop,
                            collapse = headerCollapse,
                            columnWidth = columnWidth,
                            gutter = gutter,
                            content = header
                        )
                    } else {
                        Spacer(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.systemBars))
                    }
                },
                bottomBar = {
                    // Blurs the content as the header does, the buttons of a footer included
                    CompositionLocalProvider(LocalGlassBackdrop provides backdrop) {
                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                            // The padding around the page consumed the keyboard's part of these
                            Spacer(Modifier.fillMaxWidth().windowInsetsBottomHeight(bottomInsets))
                            // Both are handed in only while they are up, so they come and go here, the
                            // last one kept on screen until it has gone
                            val typing = hideFooterWhileTyping && WindowInsets.isImeVisible
                            val shownFooter = rememberLatest(footer)
                            LoadedVisibility(visible = footer != null && bottomBar == null && !typing) {
                                CompositionLocalProvider(LocalFooterCollapse provides footerCollapse) {
                                    shownFooter?.let { PageFooter(bottomInsets, split, gutter, it) }
                                }
                            }
                            val shownBar = rememberLatest(bottomBar)
                            AnimatedVisibility(
                                visible = bottomBar != null,
                                enter = Animations.springSlideUpEnter,
                                exit = Animations.springSlideDownExit,
                                modifier = Modifier.footerColumn(split)
                            ) {
                                // Held to the bottom edge, so a panel coming in as a taller one leaves rises
                                // from there rather than from the top of the room the other still takes
                                Box(contentAlignment = Alignment.BottomCenter) { shownBar?.invoke() }
                            }
                        }
                    }
                }
            ) { headerHeight, bottomHeight ->
                SideEffect { onHeaderHeightChange(headerHeight) }
                // The edge of the page itself, which a list runs down to past a footer or beside one
                val pageBottom = if (footer != null || split) {
                    bottomInsets.exclude(WindowInsets.ime).asPaddingValues().calculateBottomPadding()
                } else {
                    bottomHeight
                }
                // Only a bar hides what scrolls under it, so the scrollbar runs on past a footer
                val scrollbarBottom = if (bottomBar == null) pageBottom else bottomHeight
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        // What the bars blur, laid from the screen's edges
                        .backdropSource(backdrop)
                        .drivesCollapse(footerCollapse)
                        .drivesCollapse(headerCollapse)
                        .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Horizontal)),
                    contentAlignment = Alignment.TopCenter
                ) {
                    if (sidePane == null) {
                        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                            PagePane(
                                insets = PageInsets(headerHeight, bottomHeight, centeredGutter(maxWidth, gutter), scrollbarBottom),
                                modifier = Modifier.fillMaxSize(),
                                content = content
                            )
                        }
                    } else {
                        Row(modifier = Modifier.contentColumn(columnWidth).fillMaxHeight()) {
                            PagePane(
                                insets = PageInsets(headerHeight, pageBottom, gutter),
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                content = content
                            )
                            PagePane(
                                insets = PageInsets(headerHeight, bottomHeight, gutter, scrollbarBottom),
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                content = sidePane
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * A page opened from another, such as one section of the settings: a [PageHeader] with a way back
 * over [content] in one scrolling column. One that asks or tells a single thing is a [HeroScaffold]
 * instead.
 *
 * @param accentColor Color of the app or source the page is about, see [PageScaffold].
 * @param alwaysShowBand Keeps the header's band down at rest too, see [PageScaffold].
 * @param contentAlignment Where [content] shorter than the page stands. Fields, rows and text start
 *   from the top, where they stay put as one of them grows. A single thing to look at or to pick
 *   stands in the middle.
 * @param loading Holds the [content] back until what it shows is read, see [PageBody].
 * @param footer The page's actions, see [PageScaffold].
 * @param hideFooterWhileTyping Folds the [footer] away while the keyboard is up, see [PageScaffold].
 * @param spacing Room between the blocks of [content].
 */
@Composable
fun SubpageScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleLoading: Boolean = false,
    actions: (@Composable RowScope.() -> Unit)? = null,
    accentColor: Color? = null,
    alwaysShowBand: Boolean = false,
    contentAlignment: Alignment.Vertical = Alignment.Top,
    loading: Boolean = false,
    footer: (@Composable () -> Unit)? = null,
    hideFooterWhileTyping: Boolean = false,
    spacing: Dp = Defaults.SpaceLarge,
    content: @Composable ColumnScope.() -> Unit
) {
    PageScaffold(
        header = {
            PageHeader(
                title = title,
                subtitle = subtitle,
                subtitleLoading = subtitleLoading,
                onBack = onBack,
                actions = actions
            )
        },
        modifier = modifier,
        accentColor = accentColor,
        alwaysShowBand = alwaysShowBand,
        footer = footer,
        hideFooterWhileTyping = hideFooterWhileTyping
    ) {
        PageBody(loading) {
            PageScrollColumn(verticalArrangement = Arrangement.spacedBy(spacing, contentAlignment), content = content)
        }
    }
}

/** What a page is for, read above its content and gone with it as it scrolls. */
@Composable
fun PageDescription(text: String, modifier: Modifier = Modifier) {
    // About the page rather than one of its settings, so a search of them leaves it out
    if (LocalSettingsSearch.current?.isActive == true) return
    Text(
        text = text,
        // Breaks into lines of even length, which a centered text of a few lines reads best in
        style = MaterialTheme.typography.bodyMedium.copy(lineBreak = LineBreak.Heading),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = modifier.fillMaxWidth()
    )
}

/** One column of a [PageScaffold], told the room its bars leave it. */
@Composable
private fun PagePane(
    insets: PageInsets,
    modifier: Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    CompositionLocalProvider(LocalPageInsets provides insets) {
        // A row brought into view, as a remote's focus is, comes out from under the bars the way
        // the first and last rows do. The header counts unfolded, which it is whenever moving back
        // up unfolds it
        ProvideBringIntoViewInsets(top = insets.top + Defaults.SpaceMedium, bottom = insets.bottom + Defaults.SpaceMedium) {
            Box(modifier = modifier, content = content)
        }
    }
}

/** The header of a [PageScaffold] over its band, which reaches under the status bar and to the screen's edges. */
@Composable
private fun PinnedHeader(
    scrolledPast: () -> Float,
    backdrop: GlassBackdrop,
    collapse: ScrollCollapse,
    columnWidth: Dp,
    gutter: Dp,
    content: @Composable ColumnScope.() -> Unit
) {
    // An accent read from a picture can land after the header is up, so the band eases into it
    val band by animateColorAsState(
        targetValue = appAccentFill(LocalAccent.current),
        animationSpec = tween(Defaults.ANIMATION_DURATION),
        label = "header_band"
    )
    Box(modifier = Modifier.fillMaxWidth().holdsUnfoldedHeight(collapse)) {
        HeaderBand(glass = band, shape = HeaderBandShape, scrolledPast = scrolledPast, backdrop = backdrop)
        CompositionLocalProvider(LocalHeaderCollapse provides collapse) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .contentColumn(columnWidth)
                    .padding(start = gutter, top = Defaults.SpaceLarge, end = gutter, bottom = Defaults.SpaceMedium),
                content = content
            )
        }
    }
}

/** The [actions] of a page, clear of what covers its lower edge. */
@Composable
private fun PageFooter(
    bottomInsets: WindowInsets,
    split: Boolean,
    gutter: Dp,
    actions: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(
                bottomInsets.only(WindowInsetsSides.Bottom)
                    .union(WindowInsets.systemBars.only(WindowInsetsSides.Horizontal))
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .footerColumn(split)
                .padding(start = gutter, end = gutter, bottom = Defaults.SpaceLarge)
        ) {
            actions()
        }
    }
}

/** Holds a page's footer to its column, or to the second pane of a [split] one, which is where its actions work. */
@Composable
private fun Modifier.footerColumn(split: Boolean): Modifier =
    if (split) {
        contentColumn(Defaults.SplitContentMaxWidth)
            .wrapContentWidth(Alignment.End)
            .fillMaxWidth(0.5f)
    } else {
        contentColumn()
    }
