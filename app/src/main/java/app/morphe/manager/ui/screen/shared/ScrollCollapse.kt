/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.Velocity
import app.morphe.manager.domain.manager.PreferencesManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import kotlin.math.roundToInt

/**
 * How far a part of the bars floating over a list has folded away, following the list's scroll: it
 * folds as the list moves on and unfolds as soon as it moves back, so what it holds is a short
 * scroll up away wherever the list is.
 *
 * The bars keep the room they take unfolded, so the list's insets hold still while the part folds
 * and the list's first and last rows always come out from under the whole of them.
 *
 * @param scope Runs the easing of a part left partly folded.
 * @param canFold Whether scrolling on folds the part right now. One already folded only unfolds.
 */
@Stable
class ScrollCollapse internal constructor(private val scope: CoroutineScope, private val canFold: () -> Boolean) {
    /** Pixels folded away, from none up to the part's height. */
    var folded by mutableFloatStateOf(0f)
        private set

    // The part's height, as last measured. Read only while scrolling, so not observed
    private var range = 0

    // Bumped on every drag step, so an easing in progress yields to the finger or the scrollbar
    private var drags = 0

    // Set while the whole part is on its way back, which a list coming to rest leaves alone
    private var unfolding = false

    /** Moves [folded] along with the scroll of whatever list it is attached to. */
    val connection: NestedScrollConnection = object : NestedScrollConnection {
        // Follows only what the list moved, so a list too short to scroll keeps it open. A pull past
        // the start unfolds it too, since easing can fold more than the list has scrolled
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            // A pager turning sideways is no scroll of the list
            if (consumed.y == 0f && available.y == 0f) return Offset.Zero
            if (source == NestedScrollSource.UserInput) {
                drags++
                unfolding = false
            }
            val limit = if (canFold()) range.toFloat() else folded
            folded = (folded - consumed.y - available.y.coerceAtLeast(0f)).coerceIn(0f, limit)
            // The bars float over the list, so the list scrolls the whole way regardless
            return Offset.Zero
        }

        // Left to ease on its own, as the list stretches its edge only once this returns
        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            scope.launch { settle() }
            return Velocity.Zero
        }
    }

    // Once the list comes to rest, a partly folded part eases to the nearer end
    private suspend fun settle() {
        if (unfolding) return
        if (!canFold()) unfold() else if (folded > 0f && folded < range) {
            easeTo(if (folded < range / 2f) 0f else range.toFloat())
        }
    }

    /**
     * Unfolds the whole part, for a list back at its start by other means than a scroll, such as a
     * page or a filter changing, which would otherwise open under bars still folded from before.
     */
    internal suspend fun unfold() {
        if (folded == 0f) return
        unfolding = true
        try {
            easeTo(0f)
        } finally {
            unfolding = false
        }
    }

    private suspend fun easeTo(target: Float) {
        val drag = drags
        animate(folded, target, animationSpec = tween(Defaults.ANIMATION_DURATION)) { value, _ ->
            if (drags == drag) folded = value
        }
    }

    internal fun measured(height: Int) {
        range = height
        if (folded > height) folded = height.toFloat()
    }
}

/** A [ScrollCollapse] that comes back on its own the moment [canFold] says it may not stay folded. */
@Composable
internal fun rememberScrollCollapse(canFold: () -> Boolean): ScrollCollapse {
    val currentCanFold by rememberUpdatedState(canFold)
    val scope = rememberCoroutineScope()
    val collapse = remember { ScrollCollapse(scope) { currentCanFold() } }
    LaunchedEffect(collapse) {
        snapshotFlow { currentCanFold() }.filterNot { it }.collect { collapse.unfold() }
    }
    return collapse
}

/**
 * Whether buttons floating over a list fold away as it scrolls, which is a setting. They stay for a
 * screen reader, and for a remote or a keyboard, whose focus would land on a button out of sight.
 */
@Composable
internal fun buttonsFoldOnScroll(): Boolean {
    val hideButtons by koinInject<PreferencesManager>().hideButtonsOnScroll.getAsState()
    return hideButtons && !rememberAccessibilityEnabled() &&
            LocalInputModeManager.current.inputMode != InputMode.Keyboard
}

/** The collapse of the page header this is drawn in, see [HeaderBadges], null where nothing folds. */
val LocalHeaderCollapse = staticCompositionLocalOf<ScrollCollapse?> { null }

/** The collapse of the footer this is drawn in, see [FoldsOnScroll], null where nothing folds. */
val LocalFooterCollapse = staticCompositionLocalOf<ScrollCollapse?> { null }

/** Whether this stands at neither end, where one that fits without scrolling always is. */
internal val ScrollableState.isMidway: Boolean get() = canScrollBackward && canScrollForward

/** Lets [collapse] follow the scroll of a list laid out within this. */
internal fun Modifier.drivesCollapse(collapse: ScrollCollapse): Modifier =
    nestedScroll(collapse.connection)

/** The collapsible part of a header: shortened by what [collapse] has folded, sliding up under the rest. */
internal fun Modifier.foldsWith(collapse: ScrollCollapse): Modifier = clipToBounds().layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    collapse.measured(placeable.height)
    val height = (placeable.height - collapse.folded.roundToInt()).coerceAtLeast(0)
    layout(placeable.width, height) {
        placeable.place(0, height - placeable.height)
    }
}

/**
 * A header taking up the room it would unfold whatever [collapse] has folded, so what lays the
 * list out under it sees one height throughout. The room left over is empty and lets touches through.
 */
internal fun Modifier.holdsUnfoldedHeight(collapse: ScrollCollapse): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height + collapse.folded.roundToInt()) {
        placeable.place(0, 0)
    }
}

/**
 * Buttons at the bottom edge sliding down by what [collapse] has folded and fading on the way. Faded
 * out halfway, they are no longer placed, so nothing out of sight takes a tap. Their room stays,
 * empty, and lets touches through.
 */
internal fun Modifier.slidesAwayWith(collapse: ScrollCollapse): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    collapse.measured(placeable.height)
    layout(placeable.width, placeable.height) {
        val folded = collapse.folded
        val opacity = if (placeable.height > 0) 1f - 2f * folded / placeable.height else 1f
        if (opacity > 0f) placeable.placeWithLayer(0, folded.roundToInt()) { alpha = opacity }
    }
}

/**
 * The part of a footer that folds away as the list scrolls on: what the page can do without for a
 * while. What the page was opened for stays out of it. One within another moves as part of it.
 */
@Composable
fun FoldsOnScroll(content: @Composable () -> Unit) {
    val collapse = LocalFooterCollapse.current
    Box(modifier = Modifier.fillMaxWidth().then(if (collapse != null) Modifier.slidesAwayWith(collapse) else Modifier)) {
        CompositionLocalProvider(LocalFooterCollapse provides null, content = content)
    }
}
