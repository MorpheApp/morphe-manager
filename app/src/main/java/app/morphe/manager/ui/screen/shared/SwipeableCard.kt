/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.time.Duration

/** Data describing one side of a swipe action - icon, label, and colors. */
@Immutable
internal data class SwipeActionConfig(
    val icon: ImageVector,
    val label: String,
    val containerColor: Color,
    val contentColor: Color
)

/** What a card does as it is dragged one way. */
internal sealed interface SwipeSide {
    /** The card takes the drag and stays in place. */
    data object Still : SwipeSide

    /** The drag is left to what the card lies in, such as the pages of the main screen. */
    data object PassedOn : SwipeSide
}

/**
 * The card uncovers an action, and letting go past the threshold runs it.
 *
 * @param onTrigger Null where the action has nothing to do for this card. It is still uncovered,
 *   faded and out of reach of the threshold, so the swipe does not seem broken.
 */
internal class SwipeAction(val config: SwipeActionConfig, val onTrigger: (() -> Unit)?) : SwipeSide

/** How far a card is dragged before letting go of it triggers the action uncovered. */
internal val SwipeActionThreshold = 92.dp

/** Where a card resists when its action has nothing to do, low enough for it to stay short of the threshold. */
private val SwipeUnavailableThreshold = SwipeActionThreshold * 0.6f

/** Room between a dragged card and the action it uncovers. */
private val SwipeRevealGap = 8.dp

/** Takes a card back to its place. Its overshoot stays within [SwipeRevealGap], so the other side never shows. */
private val SwipeSettle = spring<Float>(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow)

/**
 * Where a card dragged by [distance] is drawn: under the finger up to [threshold], and past it
 * lagging further behind the finger, by at most half of [threshold] more.
 */
internal fun resistedSwipeOffset(distance: Float, threshold: Float): Float {
    val past = abs(distance) - threshold
    if (past <= 0f) return distance
    val room = threshold / 2
    return sign(distance) * (threshold + room * past / (past + room))
}

/** Slides the card [distance] aside, holds it there for [hold] and lets it back, to show what is under it. */
internal suspend fun Animatable<Float, AnimationVector1D>.nudge(distance: Float, hold: Duration = Duration.ZERO) {
    animateTo(distance, tween(450, easing = FastOutSlowInEasing))
    delay(hold)
    animateTo(0f, SwipeSettle)
}

/**
 * The action a dragged card uncovers, on a plate of its own that grows in the room the card leaves.
 * Faint until the card is past the threshold, where it fills with color and its icon pops.
 *
 * @param uncovered How far the card is dragged off it, in pixels. Read only while laid out and drawn.
 */
@Composable
private fun SwipeReveal(action: SwipeAction, armed: Boolean, uncovered: () -> Float, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val config = action.config
    val available = action.onTrigger != null
    val fill by animateColorAsState(
        targetValue = when {
            !available -> colors.surfaceVariant.copy(alpha = 0.4f)
            armed -> config.containerColor
            else -> config.containerColor.copy(alpha = 0.35f)
        },
        animationSpec = tween(Defaults.ANIMATION_DURATION_SHORT),
        label = "swipe_reveal_fill"
    )
    val tint by animateColorAsState(
        targetValue = when {
            !available -> colors.onSurfaceVariant.copy(alpha = 0.6f)
            armed -> config.contentColor
            else -> colors.onSurface
        },
        animationSpec = tween(Defaults.ANIMATION_DURATION_SHORT),
        label = "swipe_reveal_tint"
    )
    val pop by animateFloatAsState(
        targetValue = if (armed) 1.2f else 1f,
        animationSpec = spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium),
        label = "swipe_reveal_pop"
    )

    Box(
        modifier = modifier
            .fillMaxHeight()
            .layout { measurable, constraints ->
                val width = (uncovered() - SwipeRevealGap.toPx()).roundToInt().coerceIn(0, constraints.maxWidth)
                val placeable = measurable.measure(Constraints.fixed(width, constraints.maxHeight))
                layout(width, constraints.maxHeight) { placeable.place(0, 0) }
            }
            .clip(RoundedCornerShape(Defaults.CornerLargeIncreased))
            .background(fill),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                // As wide as the plate is at the threshold, so the label does not wrap anew while it grows
                .wrapContentWidth(unbounded = true)
                .width(SwipeActionThreshold - SwipeRevealGap)
                .graphicsLayer {
                    // In step with the plate, which would cut a long label off otherwise
                    val grown = ((uncovered() - SwipeRevealGap.toPx()) / size.width).coerceIn(0f, 1f)
                    alpha = ((grown - 0.3f) / 0.4f).coerceIn(0f, 1f)
                    scaleX = grown
                    scaleY = grown
                }
                .padding(horizontal = Defaults.SpaceExtraSmall),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Defaults.SpaceExtraSmall)
        ) {
            Icon(
                imageVector = config.icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier
                    .size(24.dp)
                    .graphicsLayer {
                        scaleX = pop
                        scaleY = pop
                    }
            )
            Text(
                text = config.label,
                style = MaterialTheme.typography.labelSmall,
                color = tint,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Card that swipes horizontally, uncovering the action of each side as it is dragged and running
 * it once let go past the threshold. A screen reader, which has no gesture to offer, gets the
 * actions in the card's own menu instead.
 *
 * @param start What dragging the card toward the start does, uncovering its end edge.
 * @param enabled Whether it swipes. Turning it off puts a dragged card back in place.
 * @param offsetX Where the card is dragged to, hoisted only by a card that moves it on its own too.
 * @param accessibilityActions What else the card offers a screen reader beside its swipe actions.
 */
@Composable
internal fun SwipeableCardContainer(
    modifier: Modifier = Modifier,
    start: SwipeSide = SwipeSide.Still,
    end: SwipeSide = SwipeSide.Still,
    enabled: Boolean = true,
    offsetX: Animatable<Float, AnimationVector1D> = remember { Animatable(0f) },
    accessibilityActions: List<CustomAccessibilityAction> = emptyList(),
    content: @Composable () -> Unit
) {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val threshold = with(LocalDensity.current) { SwipeActionThreshold.toPx() }
    // The gesture outlives recompositions, while the card it acts on may have been updated since
    val currentStart by rememberUpdatedState(start)
    val currentEnd by rememberUpdatedState(end)

    LaunchedEffect(enabled) {
        if (!enabled) offsetX.animateTo(0f, tween(200))
    }

    // The offset is held in layout coordinates (negative drags the card toward the start edge),
    // while pointer deltas and translationX are physical, so both are mirrored in RTL
    val rtl = isRtl()
    val directionSign = if (rtl) -1f else 1f

    // Derived, so a drag recomposes only as it changes sides or crosses the threshold
    val side by remember { derivedStateOf { sign(offsetX.value).toInt() } }
    val pastThreshold by remember(threshold) { derivedStateOf { abs(offsetX.value) >= threshold } }

    val swipeActions = if (enabled) listOf(start, end).filterIsInstance<SwipeAction>() else emptyList()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                customActions = accessibilityActions + swipeActions.mapNotNull { action ->
                    action.onTrigger?.let { CustomAccessibilityAction(action.config.label) { it(); true } }
                }
            }
    ) {
        val uncoveredAction = when (side) {
            -1 -> start
            1 -> end
            else -> null
        } as? SwipeAction
        if (uncoveredAction != null) {
            Box(modifier = Modifier.matchParentSize()) {
                // Eased colors belong to one side, so the other does not open on them
                key(side) {
                    SwipeReveal(
                        action = uncoveredAction,
                        armed = pastThreshold,
                        uncovered = { abs(offsetX.value) },
                        modifier = Modifier.align(if (side < 0) Alignment.CenterEnd else Alignment.CenterStart)
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .graphicsLayer { translationX = offsetX.value * directionSign }
                .then(
                    if (enabled) Modifier.pointerInput(rtl) {
                        fun sideOf(distance: Float) = if (distance < 0) currentStart else currentEnd

                        fun offsetFor(distance: Float): Float = when (val dragged = sideOf(distance)) {
                            is SwipeAction -> resistedSwipeOffset(
                                distance = distance,
                                threshold = if (dragged.onTrigger != null) threshold else SwipeUnavailableThreshold.toPx()
                            )
                            SwipeSide.PassedOn, SwipeSide.Still -> 0f
                        }

                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var distance = 0f
                            var armed = false

                            fun dragBy(amount: Float) {
                                val dragged = distance + amount * directionSign
                                // Held at rest rather than wound up on a side that does not give
                                distance = if (sideOf(dragged) is SwipeAction) dragged else 0f
                                val offset = offsetFor(distance)
                                val nowArmed = abs(offset) >= threshold
                                if (nowArmed != armed) {
                                    armed = nowArmed
                                    view.performThresholdHaptic(crossed = armed)
                                }
                                scope.launch { offsetX.snapTo(offset) }
                            }

                            val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, overSlop ->
                                if (sideOf(overSlop * directionSign) != SwipeSide.PassedOn) {
                                    change.consume()
                                    // A card caught on its way back goes on from where it is
                                    distance = offsetX.value
                                    dragBy(overSlop)
                                }
                            } ?: return@awaitEachGesture

                            val released = heldHorizontalDrag(drag.id, onDrag = ::dragBy)
                            val action = sideOf(distance) as? SwipeAction
                            scope.launch { offsetX.animateTo(0f, SwipeSettle) }
                            if (released && armed) action?.onTrigger?.invoke()
                        }
                    } else Modifier
                )
        ) {
            content()
        }
    }
}

/**
 * Follows a drag until its last finger lifts, or returns false once another gesture takes it over.
 * Consumes every event, as a pager around the card picks up the drag on the first one left to it.
 * `horizontalDrag` leaves those without sideways movement.
 */
private suspend fun AwaitPointerEventScope.heldHorizontalDrag(
    pointerId: PointerId,
    onDrag: (amount: Float) -> Unit
): Boolean {
    var pointer = pointerId
    while (true) {
        val event = awaitPointerEvent()
        val change = event.changes.firstOrNull { it.id == pointer } ?: return false
        if (change.isConsumed) return false
        if (change.changedToUpIgnoreConsumed()) {
            pointer = event.changes.firstOrNull { it.pressed }?.id ?: return true
        }
        val amount = change.positionChange().x
        event.changes.forEach { it.consume() }
        if (change.pressed && amount != 0f) onDrag(amount)
    }
}

/** Marks a card being dragged over the threshold, or back from it. */
private fun View.performThresholdHaptic(crossed: Boolean) {
    performHapticFeedback(
        when {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> HapticFeedbackConstants.CLOCK_TICK
            crossed -> HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE
            else -> HapticFeedbackConstants.GESTURE_THRESHOLD_DEACTIVATE
        }
    )
}
