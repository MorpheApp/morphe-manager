/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/** How long the indicator waits over the tab it was let go on for the page to turn. */
private const val TurnTimeout = 600L

/** The selection indicator of a [FloatingPillBar], and where a finger has drawn it to. */
@Stable
internal class IndicatorDrag {
    /** Horizontal span of each tab from the left edge of the bar, on either layout direction. */
    val slots = mutableStateMapOf<Int, IntRange>()

    /** Middle of the indicator while a finger holds it. */
    var center by mutableStateOf<Float?>(null)

    /** The tab it was let go on, which holds it until the page there is on screen. */
    var droppedOn by mutableStateOf<Int?>(null)

    /** Where the indicator belongs while [selected] is the tab on screen. */
    fun span(selected: Int): IntRange? =
        center?.let { indicatorSpan(slots.values, it) } ?: slots[droppedOn ?: selected]

    /** The tab under the indicator. */
    fun nearest(): Int? = center?.let { nearestSlot(slots, it) }
}

@Composable
internal fun rememberIndicatorDrag(selected: Int): IndicatorDrag {
    val drag = remember { IndicatorDrag() }
    LaunchedEffect(selected) { drag.center = null }
    LaunchedEffect(selected, drag.droppedOn) {
        val target = drag.droppedOn ?: return@LaunchedEffect
        // The page may never turn, such as when a swipe takes over
        if (target != selected) delay(TurnTimeout)
        drag.droppedOn = null
    }
    return drag
}

/** Where the indicator is from the left edge of the bar, and how far a finger has it lifted, from 0 to 1. */
@Immutable
internal class IndicatorMotion(val left: Int, val width: Int, val lift: Float)

/**
 * The indicator on its way to the tab it belongs on while [selected] is on screen, or under the finger
 * that holds it. Asked for by what draws it, so nothing else is composed as it moves.
 */
@Composable
internal fun IndicatorDrag.motion(selected: Int): IndicatorMotion? {
    val span = span(selected) ?: return null
    val held = center != null
    val travel: AnimationSpec<Int> = if (held) snap() else Animations.listSpring()
    val left by animateIntAsState(span.first, travel, label = "pill_indicator_left")
    val width by animateIntAsState(span.width, travel, label = "pill_indicator_width")
    val lift by animateFloatAsState(if (held) 1f else 0f, Animations.listSpring(), label = "pill_indicator_lift")
    return IndicatorMotion(left, width, lift)
}

/** Lets a finger draw the indicator off the tab at [index], and picks the tab it is let go on. */
@Composable
internal fun Modifier.drawsIndicator(drag: IndicatorDrag, index: Int, onPick: (Int) -> Unit): Modifier {
    val view = LocalView.current
    val pick by rememberUpdatedState(onPick)
    return draggable(
        state = rememberDraggableState { delta ->
            val center = drag.center ?: return@rememberDraggableState
            val passed = drag.nearest()
            drag.center = center + delta
            if (drag.nearest() != passed) view.performSliderTick()
        },
        orientation = Orientation.Horizontal,
        onDragStarted = { drag.center = drag.slots[index]?.center },
        onDragStopped = {
            val target = drag.nearest()
            drag.center = null
            if (target != null && target != index) {
                drag.droppedOn = target
                pick(target)
            }
        }
    )
}

private val IntRange.center get() = (first + last + 1) / 2f
private val IntRange.width get() = last + 1 - first

/** The one of [slots] whose middle is the closest to [center]. */
internal fun nearestSlot(slots: Map<Int, IntRange>, center: Float): Int? =
    slots.minByOrNull { (_, slot) -> abs(slot.center - center) }?.key

/**
 * The span of an indicator drawn to [center], held between the middles of the outer [slots]. Between
 * two of them it takes a width between theirs.
 */
internal fun indicatorSpan(slots: Collection<IntRange>, center: Float): IntRange? {
    if (slots.isEmpty()) return null
    val ordered = slots.sortedBy { it.center }
    val held = center.coerceIn(ordered.first().center, ordered.last().center)
    val before = ordered.last { it.center <= held }
    val after = ordered.first { it.center >= held }
    val way = if (before == after) 0f else (held - before.center) / (after.center - before.center)
    val width = lerp(before.width.toFloat(), after.width.toFloat(), way)
    val left = (held - width / 2).roundToInt()
    return left until left + width.roundToInt()
}
