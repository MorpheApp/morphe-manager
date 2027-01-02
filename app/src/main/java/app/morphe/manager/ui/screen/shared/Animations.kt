/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntSize

/** [value], or the last one it held once it is gone, so content animating out has something to show. */
@Composable
fun <T : Any> rememberLatest(value: T?): T? {
    val latest = remember { LatestValue<T>() }
    if (value != null) latest.value = value
    return value ?: latest.value
}

private class LatestValue<T : Any> {
    var value: T? = null
}

private class LastVisibleValue<T>(var value: T)

/**
 * Returns [value] while [visible] is true, and the last value seen before that afterward.
 *
 * Action handlers clear the selection in the same pass that hides the bar, so a row rendered
 * from live state loses buttons and zeroes its counter while it is still sliding out.
 *
 * This holds only while both writes land in one snapshot. A handler that hides the bar and
 * clears its state in separate frames has nothing left to freeze by the time [visible] flips.
 */
@Composable
fun <T> rememberWhileVisible(visible: Boolean, value: T): T {
    val holder = remember { LastVisibleValue(value) }
    if (visible) holder.value = value
    return holder.value
}

/**
 * Placement and fade animation for a lazy list row, so a list that filters, folds or reorders
 * settles instead of jumping. Kept next to the transitions below so a list stays in step with what
 * comes and goes around it. Rows that come as the list opens are there at once, see [LocalRowsFadeIn].
 */
@Composable
fun Modifier.animatedListItem(itemScope: LazyItemScope): Modifier = with(itemScope) {
    val resizing = LocalListRowResizing.current?.isActive == true
    this@animatedListItem.animateItem(
        fadeInSpec = if (LocalRowsFadeIn.current) tween(Defaults.ANIMATION_DURATION) else null,
        fadeOutSpec = tween(Defaults.ANIMATION_DURATION_SHORT),
        placementSpec = if (resizing) null else Animations.listSpring()
    )
}

/**
 * Rows of a lazy list resizing in place, see [ListRowResizes]. The rows below would chase
 * every frame of it with their placement spring and trail behind, opening and closing the gap
 * under the row, so [animatedListItem] lets them follow its edge until it settles.
 */
@Stable
class ListRowResizing {
    internal var count by mutableIntStateOf(0)

    val isActive: Boolean get() = count > 0
}

/** The [ListRowResizing] of the lazy list a row is in, null outside one. */
val LocalListRowResizing = staticCompositionLocalOf<ListRowResizing?> { null }

/**
 * Whether rows fade into the lazy list they are in. Not in a list only just opened, whose rows would
 * go on coming in after its page has come to rest, see [rememberLoadedTransition].
 */
val LocalRowsFadeIn = compositionLocalOf { true }

/** Marks the row this is in as resizing while [resizing] holds, see [ListRowResizing]. */
@Composable
fun ListRowResizes(resizing: Boolean) {
    val rows = LocalListRowResizing.current ?: return
    if (resizing) {
        DisposableEffect(rows) {
            rows.count++
            onDispose { rows.count-- }
        }
    }
}

/**
 * Content folding in and out of a lazy list row, unrolling under what stands above it. The rows
 * below keep to the row's edge while it does, see [ListRowResizing].
 */
@Composable
fun ListRowFold(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable AnimatedVisibilityScope.() -> Unit
) {
    val state = remember { MutableTransitionState(visible) }
    state.targetState = visible
    ListRowResizes(resizing = !state.isIdle)

    AnimatedVisibility(
        visibleState = state,
        modifier = modifier,
        enter = Animations.expandTopFadeIn,
        exit = Animations.shrinkTopFadeOut,
        content = content
    )
}

/**
 * The [EnterTransition]s and [ExitTransition]s of whatever comes and goes within a page, kept in
 * one place so each kind of them moves alike across the app.
 */
object Animations {
    // Helper to avoid repeating tween specifications, also for motion that has to keep pace with these
    fun <T> defaultTween(
        duration: Int = Defaults.ANIMATION_DURATION,
        easing: Easing = LinearOutSlowInEasing
    ) = tween<T>(duration, easing = easing)

    // Base animations used for composition
    val fadeIn = fadeIn(animationSpec = defaultTween())
    val fadeOut = fadeOut(animationSpec = defaultTween())

    /**
     * The spring lazy list rows move on, for anything that resizes alongside them.
     *
     * @param dampingRatio Lowered below 1 for a slight settle. A size that clips its content wants
     *   none, or the overshoot dips below the content and cuts it off.
     */
    fun <T> listSpring(dampingRatio: Float = 0.8f): SpringSpec<T> =
        spring(stiffness = 400f, dampingRatio = dampingRatio)

    // Vertical expand/Shrink
    val expandFadeEnter = expandVertically(defaultTween()) + fadeIn
    val shrinkFadeExit = shrinkVertically(defaultTween()) + fadeOut

    // Horizontal expand/Shrink
    val expandHorizFadeIn = expandHorizontally(defaultTween()) + fadeIn
    val shrinkHorizFadeOut = shrinkHorizontally(defaultTween()) + fadeOut

    // A pill in a row of them, its slot opening and closing while it scales as a whole, rather
    // than being cut off along one edge as a clipped expand would
    val pillEnter = fadeIn + scaleIn(defaultTween(), initialScale = 0.6f) +
            expandHorizontally(defaultTween(), clip = false)
    val pillExit = fadeOut + scaleOut(defaultTween(), targetScale = 0.6f) +
            shrinkHorizontally(defaultTween(), clip = false)

    // A control popping in place from nothing, past its size and back. Put away it only shrinks
    // off, as going away calls for no flourish
    val popEnter = scaleIn(spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow), initialScale = 0f) +
            fadeIn(tween(Defaults.ANIMATION_DURATION_SHORT))
    val popExit = fadeOut + scaleOut(defaultTween(), targetScale = 0.6f)

    // A control joining a header's row: its slot opens on a spring while it pops in
    val headerActionEnter = expandHorizontally(spring(stiffness = Spring.StiffnessMediumLow), clip = false) + popEnter
    val headerActionExit = popExit + shrinkHorizontally(defaultTween(), clip = false)

    private const val STAGGER_STEP = 40
    private const val STAGGER_MAX_STEPS = 8

    /**
     * A chip fading and scaling in, held back by [index] steps so a run of them arrives one after
     * another. Capped, so a long run does not keep its last chips waiting. Nothing is clipped, as
     * a chip growing sideways inside a wrapping row would be.
     */
    fun chipEnterStaggered(index: Int): EnterTransition {
        val delay = index.coerceIn(0, STAGGER_MAX_STEPS) * STAGGER_STEP
        return fadeIn(tween(Defaults.ANIMATION_DURATION, delay, LinearOutSlowInEasing)) +
            scaleIn(tween(Defaults.ANIMATION_DURATION, delay, LinearOutSlowInEasing), initialScale = 0.8f)
    }

    // Spring & custom transitions
    val springSlideUpEnter = slideInVertically(
        animationSpec = spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium),
        initialOffsetY = { it }
    ) + fadeIn(tween(Defaults.ANIMATION_DURATION_SHORT))

    /** Duration of [springSlideDownExit]. Layouts that reserve space for a sliding bar hold it this long. */
    const val SLIDE_DOWN_EXIT_DURATION = Defaults.ANIMATION_DURATION

    val springSlideDownExit = slideOutVertically(
        animationSpec = defaultTween(SLIDE_DOWN_EXIT_DURATION, FastOutSlowInEasing),
        targetOffsetY = { it }
    ) + fadeOut(tween(Defaults.ANIMATION_DURATION_SHORT))

    // Floating Button (FAB / scroll-to-top). Pops in from below with a stronger scale
    val fabEnter = fadeIn + scaleIn(defaultTween(), initialScale = 0.85f) +
            slideInVertically(defaultTween()) { it / 2 }
    val fabExit = fadeOut + scaleOut(defaultTween(), targetScale = 0.85f) +
            slideOutVertically(defaultTween()) { it / 2 }

    // Alignment-based transitions
    val expandTopFadeIn = fadeIn + expandVertically(defaultTween(), expandFrom = Alignment.Top)
    val shrinkTopFadeOut = fadeOut + shrinkVertically(defaultTween(), shrinkTowards = Alignment.Top)

    // Slide-fade content swap for AnimatedContent (counters, labels, messages).
    // offset: fraction of height used for slide, e.g. { -it / 2 } for half-height, { -it } for full.
    // Asymmetric duration (enter slightly longer than exit) gives a snappier feel
    fun slideTransitionSpec(
        enterDuration: Int = 200,
        exitDuration: Int = 150,
        offset: (Int) -> Int = { -it / 2 }
    ): AnimatedContentTransitionScope<*>.() -> ContentTransform = {
        (fadeIn(tween(enterDuration)) + slideInVertically(tween(enterDuration)) { offset(it) })
            .togetherWith(fadeOut(tween(exitDuration)) + slideOutVertically(tween(exitDuration)) { -offset(it) })
    }

    // Presets built on slideTransitionSpec.
    // Counter/label swap - numeric count with word label
    val counterTransitionSpec = slideTransitionSpec(enterDuration = 200, exitDuration = 150, offset = { -it / 2 })
    // Compact counter swap - small badge counts (e.g. selection count badge)
    val compactCounterTransitionSpec = slideTransitionSpec(enterDuration = 150, exitDuration = 100, offset = { -it })
    // Slide-up content swap - greeting/message text that scrolls upward on change
    val slideUpContentTransitionSpec = slideTransitionSpec(enterDuration = 400, exitDuration = 200, offset = { it / 4 })

    // Simple crossfade with configurable duration
    fun fadeCrossfade(duration: Int = Defaults.ANIMATION_DURATION): AnimatedContentTransitionScope<*>.() -> ContentTransform = {
        fadeIn(tween(duration)) togetherWith fadeOut(tween(duration))
    }

    // Content swapped at once and in the size it has, for a change that is not to be seen
    val swapAtOnce: AnimatedContentTransitionScope<*>.() -> ContentTransform = {
        EnterTransition.None togetherWith ExitTransition.None using null
    }

    // Fade through for content swapped for something unrelated in the same place: the old content
    // is gone before the new one fades in, so the two never show through each other
    val fadeThrough: AnimatedContentTransitionScope<*>.() -> ContentTransform = {
        val exitDuration = Defaults.ANIMATION_DURATION * 2 / 5
        fadeIn(tween(Defaults.ANIMATION_DURATION - exitDuration, delayMillis = exitDuration)) togetherWith
                fadeOut(tween(exitDuration))
    }

    // Functional helpers
    fun fadeOut(duration: Int): ExitTransition = fadeOut(tween(duration))
}

/**
 * Shows [content] while [visible], folding it in and out of the surrounding layout rather than
 * letting it pop, so what stands below slides along.
 *
 * In a [SettingsGroup] its rows fold as Material's segmented list items do: on the motion scheme's
 * spring without a fade, which would wash the cards out against the page ahead of what they hold,
 * and giving up their places as they start to, so the surrounding rows reshape at once.
 *
 * Between blocks spaced apart it goes in a [FoldingColumn], which folds the gap along with it.
 *
 * @param eased Whether to fold at all, or to come and go at once, see [LoadedVisibility].
 */
@Composable
fun FoldingVisibility(
    visible: Boolean,
    modifier: Modifier = Modifier,
    eased: Boolean = true,
    content: @Composable AnimatedVisibilityScope.() -> Unit
) {
    if (LocalSegmentRegistry.current == null) {
        AnimatedVisibility(
            visible = visible,
            modifier = modifier,
            enter = if (eased) Animations.expandFadeEnter else EnterTransition.None,
            exit = if (eased) Animations.shrinkFadeExit else ExitTransition.None,
            content = content
        )
        return
    }
    val spec = MaterialTheme.motionScheme.fastSpatialSpec<IntSize>()
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = if (eased) expandVertically(spec) else EnterTransition.None,
        exit = if (eased) shrinkVertically(spec) else ExitTransition.None
    ) {
        val leaving = LocalRowLeaving.current || transition.targetState == EnterExitState.PostExit
        CompositionLocalProvider(LocalRowLeaving provides leaving) { content() }
    }
}

/**
 * Shows [content] while there is a [value], see [FoldingVisibility]. It folds away with the last
 * value it had, rather than going blank first.
 */
@Composable
fun <T : Any> FoldingContent(
    value: T?,
    modifier: Modifier = Modifier,
    eased: Boolean = true,
    content: @Composable (T) -> Unit
) {
    val shown = rememberLatest(value)
    FoldingVisibility(visible = value != null, modifier = modifier, eased = eased) {
        shown?.let { content(it) }
    }
}

/** A [FoldingContent] that fades from one value to the next. */
@Composable
fun <T : Any> FoldingCrossfade(
    value: T?,
    modifier: Modifier = Modifier,
    eased: Boolean = true,
    content: @Composable (T) -> Unit
) {
    FoldingContent(value = value, modifier = modifier, eased = eased) { shown ->
        AnimatedContent(
            targetState = shown,
            transitionSpec = if (eased) Animations.fadeCrossfade() else Animations.swapAtOnce,
            label = "folding_crossfade"
        ) { content(it) }
    }
}
