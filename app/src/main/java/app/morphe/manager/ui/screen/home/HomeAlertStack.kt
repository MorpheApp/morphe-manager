/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.ui.screen.shared.*
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private val AlertSpacing = 8.dp
private val StackPeekStep = 6.dp
private val StackPeekInset = 12.dp

/** Share of its width a card has to be swiped by to go, short of a fling. */
private val SwipeAwayThreshold: (Float) -> Float = { distance -> distance * 0.4f }

/** Where the stack can be dragged to: folded behind its top card, or unfolded into a list. */
private enum class StackFold { Folded, Unfolded }

/** Where a card can be swiped to: off either side, or back in its place. */
private enum class SwipeAnchor { Start, Rest, End }

/**
 * The [alerts] of the main screen, under the header of the page on screen.
 *
 * Alerts stack behind the most pressing one, so however many are raised they cover no more of the
 * screen than one. A swipe snoozes an alert for the session, or until it has something new to say
 * for a remembered one, and the bell in the apps page's header brings it back.
 *
 * The whole stack is laid out from one model: each card's height, how far it has come in, how far
 * it is swiped aside and how far the stack is unfolded. Every change moves the cards from wherever
 * they are, so a swipe, an alert coming or going and the stack folding all blend into each other.
 *
 * @param showAlerts False on a page the alerts do not lead from, which shows only the progress of
 *   work under way. Their snoozes are kept for when they show again.
 * @param onHeightChange Told how far down the cards reach as they come, go and unfold, for a page
 *   that keeps its content clear of them.
 */
@Composable
fun NotificationsOverlay(
    alerts: HomeAlerts,
    modifier: Modifier = Modifier,
    showAlerts: Boolean = true,
    onHeightChange: (Dp) -> Unit = {}
) {
    // Dragged open and shut by the finger, and eased there by the chip, so either way the stack
    // follows one state. Whether it stays open is kept across navigation and rotation
    val fold = rememberSaveable(saver = AnchoredDraggableState.Saver()) {
        AnchoredDraggableState(StackFold.Folded)
    }
    val unfolding = fold.targetValue == StackFold.Unfolded
    val scope = rememberCoroutineScope()
    fun foldTo(value: StackFold) {
        scope.launch { fold.animateTo(value, Animations.defaultTween()) }
    }

    val standing = with(alerts) { all.filter { it.visible && !it.isSnoozed() } }
    val active = standing.filter { showAlerts || it.passing }
    val standingKeys = standing.mapTo(HashSet()) { it.key }
    val activeKeys = active.mapTo(HashSet()) { it.key }
    val stacked = active.size - 1

    LaunchedEffect(stacked) { if (stacked <= 0) fold.animateTo(StackFold.Folded, Animations.defaultTween()) }
    // Room the strip makes for the chip, given up as the chip shrinks away rather than once it is
    // gone, since a chip on its way out keeps its size until then. Read while measuring
    val controlsRoom = animateFloatAsState(
        targetValue = if (stacked > 0) 1f else 0f,
        animationSpec = Animations.defaultTween(),
        label = "alert_controls_room"
    )

    // One the page on screen only hides stays composed, as building it again would stall the page turn
    val cards = alerts.all.mapNotNull { alert ->
        key(alert.key) {
            val isStanding = alert.key in standingKeys
            rememberStackCard(alert, raised = alert.key in activeKeys, standing = isStanding)
                .takeIf { isStanding || it.isIn }
        }
    }
    val density = LocalDensity.current
    // The lists' own gutter, so the cards line up with the rows they hang over
    val gutter = rememberWindowSize().contentPadding

    Layout(
        contents = listOf(
            {
                cards.forEach { card ->
                    key(card.key) {
                        StackCardSlot(
                            card = card,
                            raised = card.key in activeKeys,
                            gutter = gutter,
                            onSwiped = { alerts.snooze(card.alert) }
                        )
                    }
                }
            },
            {
                // Over the cards peeking out under the top one, so a tap there unfolds the stack
                // rather than opening whichever card it lands on. A touch gesture alone, as a screen
                // reader and a remote unfold the stack from the chip offering the same
                Box(modifier = Modifier.pointerInput(Unit) { detectTapGestures { foldTo(StackFold.Unfolded) } })
            },
            {
                AlertStackControls(
                    stacked = stacked,
                    gutter = gutter,
                    expanded = unfolding,
                    onToggleExpanded = { foldTo(if (unfolding) StackFold.Folded else StackFold.Unfolded) }
                )
            }
        ),
        modifier = modifier
            .clipAbove()
            // A drag down the strip unfolds the stack under the finger and one up folds it back,
            // settling on whichever end it got more than halfway to
            .anchoredDraggable(
                state = fold,
                orientation = Orientation.Vertical,
                enabled = stacked > 0,
                flingBehavior = AnchoredDraggableDefaults.flingBehavior(
                    state = fold,
                    animationSpec = Animations.defaultTween()
                )
            )
            // Short of the gap the strip keeps under its last card, which an empty strip still has
            .onSizeChanged { size ->
                onHeightChange(with(density) { (size.height - AlertSpacing.roundToPx()).coerceAtLeast(0).toDp() })
            }
    ) { [cardMeasurables, peekMeasurables, controlMeasurables], constraints ->
        val loose = constraints.copy(minHeight = 0)
        val gap = AlertSpacing.roundToPx()
        val cardPlaceables = cardMeasurables.map { it.measure(loose) }
        val controls = controlMeasurables.map { it.measure(loose) }

        // The stack unfolds by as much as the raised cards past the top one take up at rest
        val raisedHeights = cards.indices.filter { cards[it].key in activeKeys }.map { cardPlaceables[it].height + gap }
        val unfoldDistance = raisedHeights.drop(1).sum().toFloat()
        if (fold.anchors.positionOf(StackFold.Unfolded) != unfoldDistance) {
            fold.updateAnchors(
                DraggableAnchors {
                    StackFold.Folded at 0f
                    StackFold.Unfolded at unfoldDistance
                }
            )
        }
        val unfolded = if (unfoldDistance > 0f) {
            ((fold.offset.takeUnless { it.isNaN() } ?: 0f) / unfoldDistance).coerceIn(0f, 1f)
        } else 0f

        val stack = layOutAlertStack(
            cards = cards.mapIndexed { index, card ->
                val placeable = cardPlaceables[index]
                StackedCard(placeable.width, placeable.height, card.presence.value, card.swiped)
            },
            unfolded = unfolded,
            gap = gap,
            peekStep = StackPeekStep.toPx(),
            peekInset = StackPeekInset.toPx(),
            sidePadding = gutter.toPx(),
            controlsHeight = controls.maxOfOrNull { it.height } ?: 0,
            controlsRoom = controlsRoom.value
        )
        val peekTargets = peekMeasurables.map { it.measure(Constraints.fixed(constraints.maxWidth, stack.peekHeight)) }

        layout(constraints.maxWidth, stack.height) {
            cardPlaceables.forEachIndexed { index, placeable ->
                // A card nobody can see is left out, so it does not take taps meant for the one over it
                if (stack.alphas[index] <= 0f) return@forEachIndexed
                val card = cards[index]
                // Earlier cards are drawn over later ones, which slide in and out behind them. The
                // swipe offset runs along the layout direction, so it is mirrored with it in RTL
                placeable.placeRelativeWithLayer(card.offset.roundToInt(), stack.tops[index], zIndex = -index.toFloat()) {
                    alpha = stack.alphas[index]
                    scaleX = stack.scales[index]
                    scaleY = stack.scales[index]
                    // Narrowed about its bottom edge, which is the part left peeking out
                    transformOrigin = TransformOrigin(0.5f, 1f)
                }
            }
            // Only while cards peek out, so it takes no taps off the screen under an empty strip
            if (stack.peekHeight > 0) peekTargets.forEach { it.place(0, stack.leadBottom, zIndex = 1f) }
            controls.forEach { it.place(0, stack.controlsTop, zIndex = 1f) }
        }
    }
}

/** One alert as the stack draws it. */
@Stable
private class StackCard(alert: HomeAlert, presence: Float) {
    val key = alert.key
    var alert by mutableStateOf(alert)

    /** How far it has come in, from 0 while out of the stack to 1 once it is in place. */
    val presence = Animatable(presence)

    /** Whether any of it shows, told apart from [presence] so its easing does not recompose the stack. */
    val isIn by derivedStateOf { this.presence.value > 0f }

    /** Where it is swiped, settling off either side or back in its place. */
    val swipe = AnchoredDraggableState(SwipeAnchor.Rest)

    /** How far it is swiped aside, in pixels either way. */
    val offset: Float get() = swipe.offset.takeUnless { it.isNaN() } ?: 0f

    /** Width it was last laid out at, which a swipe is measured against. */
    var width by mutableIntStateOf(0)

    /** Share of its width it is swiped aside by. */
    val swiped: Float get() = if (width > 0) (abs(offset) / width).coerceAtMost(1f) else 0f
}

/**
 * The card of [alert], easing in while [raised] and out once it is not. One up when the strip first
 * comes up is already in place.
 *
 * @param standing Whether the alert is up, if only hidden by the page on screen. Once it is not, the
 *   card eases out as it last was.
 */
@Composable
private fun rememberStackCard(alert: HomeAlert, raised: Boolean, standing: Boolean): StackCard {
    val card = remember { StackCard(alert, presence = if (raised) 1f else 0f) }
    if (standing) card.alert = alert

    LaunchedEffect(raised) {
        // One brought back while still on its way out returns from wherever it got to
        if (raised) launch { card.swipe.animateTo(SwipeAnchor.Rest, Animations.defaultTween()) }
        // Eased out of its start as well as into its end, since the room the card takes moves the
        // list under the strip along with it, and a start at full speed jolts the whole list
        card.presence.animateTo(if (raised) 1f else 0f, Animations.defaultTween(easing = FastOutSlowInEasing))
        // Put back unseen, so one swiped aside comes in from above when it is raised again
        if (!raised) card.swipe.snapTo(SwipeAnchor.Rest)
    }
    return card
}

/**
 * One card of the stack. While it is [raised] and its alert allows, it can be swiped off either side,
 * reporting it through [onSwiped] once it is fully off.
 *
 * @param gutter Room each side of the card, which a swipe carries it past to leave the screen.
 */
@Composable
private fun StackCardSlot(card: StackCard, raised: Boolean, gutter: Dp, onSwiped: () -> Unit) {
    // Reported once the card has settled off a side, not when the finger lets go of it
    val currentOnSwiped = rememberUpdatedState(onSwiped)
    LaunchedEffect(card) {
        snapshotFlow { card.swipe.settledValue }.collect { if (it != SwipeAnchor.Rest) currentOnSwiped.value() }
    }

    Box(
        modifier = Modifier
            .onSizeChanged { size ->
                card.width = size.width
                val width = size.width.toFloat()
                card.swipe.updateAnchors(
                    DraggableAnchors {
                        SwipeAnchor.Start at -width
                        SwipeAnchor.Rest at 0f
                        SwipeAnchor.End at width
                    }
                )
            }
            .anchoredDraggable(
                state = card.swipe,
                orientation = Orientation.Horizontal,
                enabled = raised && card.alert.snoozable,
                flingBehavior = AnchoredDraggableDefaults.flingBehavior(
                    state = card.swipe,
                    positionalThreshold = SwipeAwayThreshold,
                    animationSpec = Animations.defaultTween()
                )
            )
            .padding(horizontal = gutter)
    ) {
        card.alert.card()
    }
}

/** The chip of the strip folding the stack open and shut, while cards are stacked behind the top one. */
@Composable
private fun AlertStackControls(
    stacked: Int,
    gutter: Dp,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    modifier: Modifier = Modifier
) {
    // The chip keeps its last count while it shrinks away, rather than reading 0 on the way out
    val shownStacked = rememberLatest(stacked.takeIf { it > 0 }) ?: 0
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = gutter),
        horizontalArrangement = Arrangement.End
    ) {
        AnimatedRowPill(visible = stacked > 0, gap = AlertSpacing) {
            AlertChip(
                icon = if (expanded) MaterialSymbols.Rounded.Expand_less else MaterialSymbols.Rounded.Expand_more,
                text = if (expanded) stringResource(R.string.less) else "+$shownStacked",
                onClick = onToggleExpanded
            )
        }
    }
}

/** Small pill among the strip's controls, lifted like the alerts it belongs to. */
@Composable
private fun AlertChip(
    icon: ImageVector,
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = CircleShape,
        color = Color.Transparent,
        border = glassBorder(CardBorder.of(MaterialTheme.colorScheme.outlineVariant)),
        shadowElevation = 2.dp
    ) {
        Row(
            // Filled in here, as the surface's own modifier spans its larger touch target
            modifier = Modifier
                .glassFill(MaterialTheme.colorScheme.surfaceColorAtElevation(3.dp), CircleShape, density = GlassDensity.OVERLAY)
                .padding(start = Defaults.SpaceSmall, end = Defaults.SpaceMedium, top = Defaults.SpaceSmall, bottom = Defaults.SpaceSmall),
            horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

/**
 * Cuts off whatever is drawn above the element, as a card leaving off the top of the strip would
 * be, while a card swiped aside or folding away over its bottom is still drawn in full.
 */
private fun Modifier.clipAbove() = drawWithContent {
    clipRect(left = -size.width, top = 0f, right = size.width * 2, bottom = Float.MAX_VALUE) {
        this@drawWithContent.drawContent()
    }
}
