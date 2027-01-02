/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

/** Width of the navigation down the side of a landscape screen. */
val NavigationSidebarWidth = 220.dp

/** How much of the apps a back gesture on a side page draws into sight, as part of a page. */
private const val APPS_PEEK = 0.35f

/** The places the main screen pages between, in the order its pager lays them out. */
enum class MainPage(@param:StringRes val titleRes: Int, val icon: ImageVector) {
    SOURCES(R.string.sources, MaterialSymbols.Rounded.Folder_code),
    APPS(R.string.apps, MaterialSymbols.Rounded.Apps),
    SETTINGS(R.string.settings, MaterialSymbols.Rounded.Settings)
}

/** What the main screen shows of its [MainPage]s, the apps at first. */
@Composable
fun rememberMainPagerState(): PagerState =
    rememberPagerState(initialPage = MainPage.APPS.ordinal) { MainPage.entries.size }

/**
 * Turns the main pager to [page], sliding across one page at most. A page further away is jumped
 * next to first, so the pages between are never drawn on the way and the slide costs what a swipe does.
 */
suspend fun PagerState.turnTo(page: MainPage) {
    val distance = page.ordinal - currentPage
    if (abs(distance) > 1) scrollToPage(page.ordinal - distance.sign)
    animateScrollToPage(page.ordinal)
}

/**
 * The main screen: its [MainPage]s side by side, swiped through or picked on a pill floating over
 * their lower edge, or on a sidebar in landscape. Each page is handed the height of the pill, which
 * it leaves clear at the end of its scroll, and runs on under the status bar.
 *
 * Back on a side page returns to the apps, as leaving any other tab returns to the first one.
 *
 * @param navigationCovered Whether something docked over the bottom of a page stands in for the
 *   navigation, such as a selection's action bar. The pill fades out and swiping holds off. The
 *   landscape sidebar stays, as the bars dock beside it.
 * @param swipeEnabled Whether the pages follow a swipe, rather than only a pick on the navigation,
 *   which then stays in place however they scroll.
 * @param pageScroll Each page's scroll. The pill slides away as the page on screen scrolls on, and is
 *   back at either end of it and on every other page turned to.
 * @param settingsIcon The settings page's icon, which marks expert mode.
 * @param settingsDescription What a screen reader says for the settings page, when its icon says more
 *   than its label.
 * @param onItemPositioned Where each page's navigation item sits, for the tour to point at.
 * @param overlay Drawn over the pages rather than in one, so it stays put as they are swiped.
 */
@Composable
fun MainPagerScaffold(
    pagerState: PagerState,
    pageScroll: (MainPage) -> ScrollableState,
    modifier: Modifier = Modifier,
    navigationCovered: () -> Boolean = { false },
    swipeEnabled: Boolean = true,
    settingsIcon: ImageVector = MainPage.SETTINGS.icon,
    settingsDescription: String? = null,
    onItemPositioned: ((MainPage, Rect) -> Unit)? = null,
    overlay: @Composable BoxScope.() -> Unit = {},
    page: @Composable (page: MainPage, bottomBarHeight: Dp) -> Unit
) {
    val scope = rememberCoroutineScope()
    // The page on screen is read only where it is shown, since reading it here would compose the
    // pager and every page in it again each time a turn passes halfway
    val current = { MainPage.entries[pagerState.currentPage] }
    val select: (MainPage) -> Unit = { target ->
        scope.launch { pagerState.turnTo(target) }
    }
    ReturnToAppsOnBack(pagerState, onReturn = { select(MainPage.APPS) })

    val items = MainPage.entries.map { target ->
        MainNavItem(
            page = target,
            icon = if (target == MainPage.SETTINGS) settingsIcon else target.icon,
            label = stringResource(target.titleRes),
            contentDescription = settingsDescription.takeIf { target == MainPage.SETTINGS },
            modifier = onItemPositioned?.let { onPositioned ->
                Modifier.onGloballyPositioned { onPositioned(target, it.boundsOnScreen()) }
            } ?: Modifier
        )
    }
    // What the pill and the overlay blur as a page scrolls on under them
    val backdrop = rememberGlassBackdrop()
    val pager: @Composable (Modifier, FocusRequester?, Dp) -> Unit = { pagerModifier, startFocus, bottomBarHeight ->
        // A remote steps off a page onto the navigation beside it, if any, never into the next page
        val pageFocus = rememberPagerPageFocus(startFocus)
        Box(modifier = pagerModifier) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize().backdropSource(backdrop),
                userScrollEnabled = swipeEnabled && !navigationCovered(),
                key = { index -> MainPage.entries[index] }
            ) { index ->
                Box(modifier = Modifier.fillMaxSize().then(pageFocus)) { page(MainPage.entries[index], bottomBarHeight) }
            }
            CompositionLocalProvider(LocalGlassBackdrop provides backdrop) { overlay() }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (isLandscape()) {
            val sidebarFocus = remember { FocusRequester() }
            Row(modifier = Modifier.fillMaxSize().navigationBarsPadding()) {
                MainNavigationSidebar(
                    items = items,
                    current = current,
                    onSelect = select,
                    currentFocus = sidebarFocus,
                    modifier = Modifier.statusBarsPadding()
                )
                PaneDivider()
                pager(Modifier.weight(1f).fillMaxHeight(), sidebarFocus, 0.dp)
            }
        } else {
            // Back in full once uncovered, as a page also scrolls on by itself to clear what covers it
            val collapse = rememberNavigationCollapse(pagerState, pageScroll) { swipeEnabled && !navigationCovered() }
            FloatingBarsLayout(
                modifier = Modifier.fillMaxSize(),
                bottomBar = {
                    // Removed rather than faded, as the pill floats over the docked bars and would take their taps
                    AnimatedVisibility(
                        visible = !navigationCovered(),
                        enter = Animations.fadeIn,
                        exit = Animations.fadeOut
                    ) {
                        val currentPage = current()
                        CompositionLocalProvider(LocalGlassBackdrop provides backdrop) {
                            FloatingPillBar(
                                items = items.map { item ->
                                    FloatingPillItem(
                                        icon = item.icon,
                                        label = item.label,
                                        onClick = { select(item.page) },
                                        selected = item.page == currentPage,
                                        contentDescription = item.contentDescription,
                                        modifier = item.modifier
                                    )
                                },
                                modifier = Modifier.slidesAwayWith(collapse)
                            )
                        }
                    }
                }
            ) { _, bottomBarHeight ->
                pager(Modifier.fillMaxSize().drivesCollapse(collapse), null, bottomBarHeight)
            }
        }
    }
}

/**
 * Folds the navigation with the scroll of the page [pagerState] has on screen while it [canFold], and
 * back on a turn to another.
 */
@Composable
private fun rememberNavigationCollapse(
    pagerState: PagerState,
    pageScroll: (MainPage) -> ScrollableState,
    canFold: () -> Boolean
): ScrollCollapse {
    val folds = buttonsFoldOnScroll()
    val collapse = rememberScrollCollapse {
        folds && canFold() && pageScroll(MainPage.entries[pagerState.currentPage]).isMidway
    }
    LaunchedEffect(pagerState, collapse) {
        snapshotFlow { pagerState.currentPage }.collect { collapse.unfold() }
    }
    return collapse
}

/**
 * Back on a side page returns to the apps, which the gesture draws into sight from the side they are
 * on. A scope of its own, so a page change recomposes only this.
 */
@Composable
private fun ReturnToAppsOnBack(pagerState: PagerState, onReturn: () -> Unit) {
    BackGestureHandler(
        enabled = pagerState.currentPage != MainPage.APPS.ordinal,
        // Short of half a page, which would turn to the apps before the gesture is let go
        onDrag = { progress ->
            val page = pagerState.currentPage
            val side = (MainPage.APPS.ordinal - page).sign
            pagerState.scrollToPage(page, side * APPS_PEEK * LinearOutSlowInEasing.transform(progress))
        },
        onCancel = { pagerState.animateScrollToPage(pagerState.currentPage) },
        onBack = onReturn
    )
}

/** Sets what stands side by side apart, such as the navigation and the pages it turns. */
@Composable
fun PaneDivider() = VerticalDivider(modifier = Modifier.systemBarsPadding().padding(vertical = 20.dp))

/** One page's entry on the navigation, as the pill and the sidebar both draw it. */
private class MainNavItem(
    val page: MainPage,
    val icon: ImageVector,
    val label: String,
    val contentDescription: String?,
    val modifier: Modifier
)

/**
 * The navigation stacked down the side of a landscape screen, every label shown since there is the room.
 *
 * @param currentFocus Focuses the [current] page's item, where a remote stepping off the page lands.
 */
@Composable
private fun MainNavigationSidebar(
    items: List<MainNavItem>,
    current: () -> MainPage,
    onSelect: (MainPage) -> Unit,
    currentFocus: FocusRequester,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .width(NavigationSidebarWidth)
            .fillMaxHeight()
            .padding(horizontal = Defaults.SpaceMedium, vertical = Defaults.SpaceExtraLarge),
        verticalArrangement = Arrangement.spacedBy(Defaults.SpaceMedium, Alignment.CenterVertically)
    ) {
        val currentPage = current()
        items.forEach { item ->
            GlassButton(
                icon = item.icon,
                label = item.label,
                contentDescription = item.contentDescription,
                selected = item.page == currentPage,
                onClick = { onSelect(item.page) },
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (item.page == currentPage) Modifier.focusRequester(currentFocus) else Modifier)
                    .then(item.modifier),
                hapticFeedback = true,
                showLabel = true
            )
        }
    }
}
