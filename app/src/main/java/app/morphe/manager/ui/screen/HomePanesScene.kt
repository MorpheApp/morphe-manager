/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.rememberNavigationEventDispatcherOwner
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.ui.screen.shared.Animations
import app.morphe.manager.ui.screen.shared.LocalPageSettled
import app.morphe.manager.ui.screen.shared.LocalWindowPane
import app.morphe.manager.ui.screen.shared.NavigationSidebarWidth
import app.morphe.manager.ui.screen.shared.PaneDivider
import app.morphe.manager.ui.screen.shared.WindowPane
import app.morphe.manager.ui.screen.shared.isLandscape
import app.morphe.manager.ui.screen.shared.rememberIsAndroidTv
import app.morphe.manager.ui.screen.shared.windowSizeDp
import app.morphe.manager.ui.viewmodel.Navigator
import kotlin.math.roundToInt

/** Narrowest either of the two panes gets, as wide as a phone. */
private val PaneMinWidth = 400.dp

/** Lowest window to have two panes, which a phone on its side stays under. */
private val PanesMinHeight = 600.dp

/**
 * What the first page beside the main screen opens over, and the last one closes to. As large as a page,
 * as that is how far a page moves.
 */
private val NoPage = NavEntry<Screen>(key = Screen.Home, contentKey = "no_page") { Box(Modifier.fillMaxSize()) }

/**
 * Whether the main screen stays beside a page opened from it, as on a tablet. A TV shows one of them
 * at a time at any scale of the interface, since a remote goes through a page on its own.
 */
@Composable
private fun hasRoomBesideHome(): Boolean {
    val [width, height] = windowSizeDp()
    return width >= NavigationSidebarWidth + PaneMinWidth * 2 && height >= PanesMinHeight && !rememberIsAndroidTv()
}

/**
 * Keeps the main screen beside the pages opened from it on a window with the room for both. A
 * [Screen.WholeWindow] covers the two of them.
 */
@Composable
internal fun rememberHomePanesStrategy(navigator: Navigator): SceneStrategy<Screen> {
    val beside = if (hasRoomBesideHome()) {
        navigator.screens.drop(1).takeWhile { it !is Screen.WholeWindow }.size
    } else 0
    return remember(navigator, beside) { HomePanesStrategy(beside, navigator::back) }
}

/** @param beside How many of the screens opened over the main one stand beside it. */
private class HomePanesStrategy(private val beside: Int, private val onBack: () -> Unit) : SceneStrategy<Screen> {
    // Given the screens open from the main one on, up to the one shown or to what back leads to
    override fun SceneStrategyScope<Screen>.calculateScene(entries: List<NavEntry<Screen>>): Scene<Screen>? {
        val pages = entries.drop(1)
        return if (pages.size <= beside) HomePanesScene(entries.first(), pages, this@HomePanesStrategy.onBack) else null
    }
}

/** The main screen with the last of [pages] beside it, the same scene whatever pages come and go. */
private data class HomePanesScene(
    private val home: NavEntry<Screen>,
    private val pages: List<NavEntry<Screen>>,
    private val onBack: () -> Unit
) : Scene<Screen> {
    override val key: Any get() = home.contentKey
    override val entries = listOf(home) + pages

    // Back is up to the pages' own pane, which has the gesture move them and not the main screen
    override val previousEntries = emptyList<NavEntry<Screen>>()
    override val content: @Composable () -> Unit = { HomePanes(home, pages, onBack) }
}

/** The main screen, which gives half of its room to the last of [pages] for as long as there is one. */
@Composable
private fun HomePanes(home: NavEntry<Screen>, pages: List<NavEntry<Screen>>, onBack: () -> Unit) {
    // Asked again here, as a window turned narrow leaves these panes for the page on its own, and a
    // page is never to be on both
    val split = hasRoomBesideHome()
    val windowWidth = windowSizeDp().width
    val pageWidth = (windowWidth - if (isLandscape()) NavigationSidebarWidth else 0.dp) / 2
    val hasPage = pages.isNotEmpty()
    // Back goes through the pages first, as it does where they cover the main screen
    val homeBack = rememberNavigationEventDispatcherOwner(enabled = !hasPage)
    val homeFocus = remember { FocusRequester() }
    val pageFocus = remember { FocusRequester() }

    CompositionLocalProvider(LocalPageSettled provides isPageSettled()) {
        Row(modifier = Modifier.fillMaxSize()) {
            val homePane = WindowPane(
                width = if (split && hasPage) windowWidth - pageWidth else windowWidth,
                openedBeside = pages.lastOrNull()?.contentKey,
                endFocus = pageFocus.takeIf { split && hasPage }
            )
            CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides homeBack) {
                Pane(homePane, focus = homeFocus, modifier = Modifier.weight(1f)) { home.Content() }
            }
            if (split) {
                PagesPane(width = pageWidth, isOpen = hasPage) {
                    Pane(WindowPane(pageWidth, startFocus = homeFocus), focus = pageFocus) {
                        ScreenDisplay(entries = listOf(NoPage) + pages, onBack = onBack)
                    }
                }
            }
        }
    }
}

/** The pane of [width] the pages stand in, which the main screen makes way for as it comes in from the end. */
@Composable
private fun PagesPane(width: Dp, isOpen: Boolean, content: @Composable () -> Unit) {
    val presence by animateFloatAsState(if (isOpen) 1f else 0f, Animations.defaultTween(), label = "pages_pane")

    Row(
        modifier = Modifier
            .fillMaxHeight()
            .layout { measurable, constraints ->
                // Laid out at its full width throughout, so the page does not wrap its text anew on the way
                val fullWidth = width.roundToPx()
                val pane = measurable.measure(constraints.copy(minWidth = fullWidth, maxWidth = fullWidth))
                layout((fullWidth * presence).roundToInt(), pane.height) { pane.placeRelative(0, 0) }
            }
    ) {
        PaneDivider()
        content()
    }
}

/** The [content] of one [pane] of the two, which [focus] takes a remote into. */
@Composable
private fun Pane(
    pane: WindowPane,
    focus: FocusRequester,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) = CompositionLocalProvider(LocalWindowPane provides pane) {
    Box(modifier = modifier.fillMaxSize().focusRequester(focus).focusGroup()) { content() }
}
