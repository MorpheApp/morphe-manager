/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * One action of a [FloatingPillBar].
 *
 * @param selected Set for a tab: whether it is the one on screen, which the pill's indicator
 *   slides under. Null for a plain action.
 * @param tone Emphasis of a plain action, which only its icon and name carry.
 * @param modifier Applied to the action's slot, for callers that track where it sits.
 * @param menu What the action opens, which hangs off its slot.
 */
@Immutable
class FloatingPillItem(
    val icon: ImageVector,
    val label: String,
    val onClick: () -> Unit,
    val selected: Boolean? = null,
    val contentDescription: String? = null,
    val tone: ActionTone = ActionTone.Neutral,
    val enabled: Boolean = true,
    val modifier: Modifier = Modifier,
    val menu: (@Composable () -> Unit)? = null
)

/** A [FloatingPillBar] of the same [items] however wide it is. */
@Composable
fun FloatingPillBar(items: List<FloatingPillItem>, modifier: Modifier = Modifier) =
    FloatingPillBar(modifier) { items }

/**
 * Screen-level actions or tabs on a pill floating over the bottom of the content, which scrolls
 * on beneath it to the edge of the screen. A tab is tapped, or the indicator is drawn onto it.
 *
 * The bar takes the navigation bar inset itself, so the content under it should not, and should
 * leave room for the bar's height at the end of its scroll, which [FloatingBarsLayout] hands it.
 *
 * @param items The actions, told the room their slots have between them.
 */
@Composable
fun FloatingPillBar(modifier: Modifier = Modifier, items: @Composable (room: Dp) -> List<FloatingPillItem>) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal)),
        contentAlignment = Alignment.Center
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .contentColumn()
                .padding(horizontal = rememberWindowSize().contentPadding)
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                .padding(bottom = Defaults.SpaceMedium),
            contentAlignment = Alignment.Center
        ) {
            val room = maxWidth - PillInset * 2
            FloatingPill(items(room), room)
        }
    }
}

/** The pill of a [FloatingPillBar], with [room] for its slots. */
@Composable
private fun FloatingPill(items: List<FloatingPillItem>, room: Dp) {
    val slots = PillSlots(rememberLabelWidths(items.map { it.label }, pillLabelStyle), room)
    val selected = items.indexOfFirst { it.selected == true }
    val drag = rememberIndicatorDrag(selected)
    val liquid = isLiquidGlass()
    // The bar with its tabs on it, for the lens over them to bend
    val bar = rememberGlassBackdrop(behind = LocalGlassBackdrop.current)

    Box(modifier = Modifier.size(width = slots.width + PillInset * 2, height = FloatingPillHeight)) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .then(if (liquid) Modifier.backdropSource(bar) else Modifier)
                .glassFill(GlassButtonDefaults.containerColor(), CircleShape),
            shape = CircleShape,
            color = Color.Transparent,
            border = glassBorder(CardBorder.of(GlassButtonDefaults.borderColor()))
        ) {
            Box(modifier = Modifier.padding(horizontal = PillInset)) {
                // Placed from the left on either layout direction, as the slots are measured
                SelectionIndicator(
                    drag = drag,
                    selected = selected,
                    modifier = Modifier.align(AbsoluteAlignment.CenterLeft)
                )
                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    items.forEachIndexed { index, item ->
                        PillAction(
                            item = item,
                            weight = slots.weights[index],
                            labelFits = slots.labelsFit,
                            modifier = Modifier
                                .onPlaced { coordinates ->
                                    val left = coordinates.positionInParent().x.roundToInt()
                                    drag.slots[index] = left until left + coordinates.size.width
                                }
                                .then(
                                    if (index == selected) {
                                        Modifier.drawsIndicator(drag, index) { items[it].onClick() }
                                    } else {
                                        Modifier
                                    }
                                )
                        )
                    }
                }
            }
        }
        // Beside the bar rather than in it, which would cut the lens off at its edge
        if (liquid) {
            IndicatorLens(
                drag = drag,
                selected = selected,
                bar = bar,
                modifier = Modifier.align(AbsoluteAlignment.CenterLeft)
            )
        }
    }
}

/**
 * A pill of a row shown while [visible], scaling in and out together with the [gap] before it.
 * A row's own spacing would hold that gap until the pill is gone and then drop it at once.
 */
@Composable
fun AnimatedRowPill(visible: Boolean, gap: Dp = Defaults.SpaceSmall, content: @Composable () -> Unit) {
    AnimatedVisibility(visible = visible, enter = Animations.pillEnter, exit = Animations.pillExit) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(modifier = Modifier.width(gap))
            content()
        }
    }
}

/**
 * Lays [content] out under bars floating over its edges, a [topBar] over the top and a [bottomBar]
 * over the bottom. Their heights reach the content in the same pass, so it ends clear of them from
 * the first frame.
 *
 * @param underTopBar What floats under the [topBar] from outside the layout, such as the alerts under
 *   a page's header, which a remote passes through on its way between the bar and the content.
 */
@Composable
fun FloatingBarsLayout(
    modifier: Modifier = Modifier,
    topBar: @Composable () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    underTopBar: FloatingBarsRegion? = null,
    content: @Composable BoxScope.(topHeight: Dp, bottomHeight: Dp) -> Unit
) {
    val currentContent = rememberUpdatedState(content)
    val focusManager = LocalFocusManager.current
    val focus = remember(focusManager, underTopBar) { FloatingBarsFocus(focusManager, underTopBar) }
    val contentSlot = remember(focus) { HeightKeyedContent(currentContent, focus.content.modifier) }
    val topSlot: @Composable () -> Unit = {
        Box(modifier = focus.top.modifier, contentAlignment = Alignment.TopCenter) { topBar() }
    }
    val bottomSlot: @Composable () -> Unit = {
        Box(modifier = focus.bottom.modifier, contentAlignment = Alignment.BottomCenter) { bottomBar() }
    }

    SubcomposeLayout(modifier) { constraints ->
        val barConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val topPlaceables = subcompose(FloatingBarsSlot.Top, topSlot).map { it.measure(barConstraints) }
        val bottomPlaceables = subcompose(FloatingBarsSlot.Bottom, bottomSlot).map { it.measure(barConstraints) }
        val topHeight = topPlaceables.maxOfOrNull { it.height } ?: 0
        val bottomHeight = bottomPlaceables.maxOfOrNull { it.height } ?: 0
        val contentPlaceables = subcompose(FloatingBarsSlot.Content, contentSlot.at(topHeight.toDp(), bottomHeight.toDp()))
            .map { it.measure(constraints) }

        layout(constraints.maxWidth, constraints.maxHeight) {
            contentPlaceables.forEach { it.place(0, 0) }
            topPlaceables.forEach { it.place((constraints.maxWidth - it.width) / 2, 0) }
            bottomPlaceables.forEach {
                it.place((constraints.maxWidth - it.width) / 2, constraints.maxHeight - it.height)
            }
        }
    }
}

private enum class FloatingBarsSlot { Top, Bottom, Content }

/**
 * One of the parts of a [FloatingBarsLayout] stacked from top to bottom, which takes [modifier]:
 * its bars, its content, and what floats under its top bar from outside it, such as the alerts
 * under a page's header. They lie over one another, so a search for focus leaving one passes the
 * next by for whatever lies beyond, or finds nothing at all. A move up or down that stays within
 * the part, or lands in the nearest part that way able to take it, stands. Any other is handed on
 * to that part.
 */
@Stable
class FloatingBarsRegion internal constructor(private val focusManager: FocusManager) {
    private val requester = FocusRequester()
    private var focused = false

    /** The parts of the layout this is one of, top first. */
    internal var stack: List<FloatingBarsRegion> = emptyList()

    val modifier: Modifier = Modifier
        .focusRequester(requester)
        .onFocusChanged { focused = it.hasFocus }
        .focusGroup()
        .onKeyEvent { event ->
            val direction = when (event.key) {
                Key.DirectionUp -> FocusDirection.Up
                Key.DirectionDown -> FocusDirection.Down
                else -> null
            }
            event.type == KeyEventType.KeyDown && direction != null && move(direction)
        }

    private fun move(direction: FocusDirection): Boolean {
        val moved = focusManager.moveFocus(direction)
        if (moved && focused) return true
        val index = stack.indexOf(this)
        val beyond = if (direction == FocusDirection.Up) {
            stack.subList(0, index).asReversed()
        } else {
            stack.subList(index + 1, stack.size)
        }
        return beyond.any { it.focused || it.requester.requestFocus(direction) } || moved
    }
}

/** A [FloatingBarsRegion] for the focus of this window, for what floats under a layout's top bar. */
@Composable
fun rememberFloatingBarsRegion(): FloatingBarsRegion {
    val focusManager = LocalFocusManager.current
    return remember(focusManager) { FloatingBarsRegion(focusManager) }
}

/** The parts of a [FloatingBarsLayout], with what floats [under] its top bar between it and the content. */
private class FloatingBarsFocus(focusManager: FocusManager, under: FloatingBarsRegion?) {
    val top = FloatingBarsRegion(focusManager)
    val content = FloatingBarsRegion(focusManager)
    val bottom = FloatingBarsRegion(focusManager)

    init {
        val stack = listOfNotNull(top, under, content, bottom)
        stack.forEach { it.stack = stack }
    }
}

/**
 * Content slot kept as the same lambda until a bar's height moves, since a subcomposition handed
 * a new lambda recomposes on every measure. The content is read from state.
 */
private class HeightKeyedContent(
    private val content: State<@Composable BoxScope.(Dp, Dp) -> Unit>,
    private val focusModifier: Modifier
) {
    private var heights: Pair<Dp, Dp>? = null
    private var slot: @Composable () -> Unit = {}

    fun at(top: Dp, bottom: Dp): @Composable () -> Unit {
        if (heights != top to bottom) {
            heights = top to bottom
            slot = { Box(Modifier.fillMaxSize().then(focusModifier)) { content.value(this, top, bottom) } }
        }
        return slot
    }
}

/**
 * Fill behind the selected tab, sliding over to the next one and taking its width rather than
 * jumping there, or held by the finger that [drag] follows. Filled and outlined as a selected
 * segment or chip is, so all read as picked, or a glass bubble of its own on a pill of liquid glass.
 */
@Composable
private fun SelectionIndicator(drag: IndicatorDrag, selected: Int, modifier: Modifier = Modifier) {
    val motion = drag.motion(selected) ?: return
    val density = LocalDensity.current
    val liquid = isLiquidGlass()
    val colors = ActionTone.Accent.colors(liquid)

    Box(
        modifier = modifier
            .absoluteOffset { IntOffset(motion.left, 0) }
            .width(with(density) { motion.width.toDp() })
            .height(PillActionHeight)
            .then(
                if (liquid) {
                    Modifier
                        .graphicsLayer { alpha = 1f - lensAlpha(motion.lift) }
                        .glassFill(colors.container, CircleShape, density = GlassDensity.ACCENT, litEdge = true)
                } else {
                    Modifier
                        .background(colors.container, CircleShape)
                        .border(SelectedEdgeWidth, colors.border, CircleShape)
                }
            )
    )
}

/**
 * The indicator of a bar of liquid glass while a finger draws it, in place of the [SelectionIndicator]:
 * lifted off the [bar] and over its tabs, which bend along its edge as it passes them.
 */
@Composable
private fun IndicatorLens(drag: IndicatorDrag, selected: Int, bar: GlassBackdrop, modifier: Modifier = Modifier) {
    val motion = drag.motion(selected) ?: return
    if (motion.lift <= 0f) return
    val growth = LensGrowth * motion.lift
    val width = with(LocalDensity.current) { motion.width.toDp() }

    Box(
        modifier = modifier
            .absoluteOffset { IntOffset(motion.left + (PillInset - growth / 2).roundToPx(), 0) }
            .requiredSize(width = width + growth, height = PillActionHeight + growth)
            .graphicsLayer { alpha = lensAlpha(motion.lift) }
            .glassFill(GlassButtonDefaults.containerColor(), CircleShape, bar, GlassDensity.LENS, litEdge = true)
    )
}

/** The lens takes over from the indicator while the two are still close to the same size. */
private fun lensAlpha(lift: Float) = (lift * 4).coerceIn(0f, 1f)

/**
 * One action of the pill: its icon over its name, in a [weight] share of the pill, a selected tab on
 * the shared indicator. Where the names do not all fit, a tab goes by its icon and a tooltip, while
 * a plain action keeps as much of its name as the slot holds, as its icon alone would say too little.
 */
@Composable
private fun RowScope.PillAction(
    item: FloatingPillItem,
    weight: Float,
    labelFits: Boolean,
    modifier: Modifier = Modifier
) {
    val contentColor by animateColorAsState(pillContentColor(item), label = "pill_action_content")
    val showLabel = labelFits || item.selected == null
    val description = item.contentDescription ?: item.label
    val interactionSource = remember { MutableInteractionSource() }
    val shape = rememberPressShape(interactionSource, CircleShape, item.enabled)

    Box(modifier = item.modifier.then(modifier).weight(weight)) {
        IconTooltip(text = description.takeIf { !showLabel }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(PillActionHeight)
                    // Without a fill of its own the slot has no outline to round, so it sinks instead
                    .pressScale(interactionSource, item.enabled, label = "pill_action_press_scale")
                    .clip(shape)
                    .clickable(
                        interactionSource = interactionSource,
                        indication = shapedIndication(shape),
                        enabled = item.enabled,
                        role = if (item.selected != null) Role.Tab else Role.Button,
                        onClick = rememberHapticClick(item.onClick)
                    )
                    .semantics {
                        contentDescription = description
                        item.selected?.let { selected = it }
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = item.icon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(22.dp)
                )
                if (showLabel) {
                    Text(
                        text = item.label,
                        style = pillLabelStyle,
                        color = contentColor,
                        // A slot sized to its name can come out a pixel short of it
                        softWrap = false,
                        overflow = if (labelFits) TextOverflow.Clip else TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(horizontal = PillLabelPadding)
                            .clearAndSetSemantics {}
                    )
                }
            }
        }
        item.menu?.invoke()
    }
}

/** Color of [item]'s icon and name, on the indicator for the selected tab and on the bare pill for the rest. */
@Composable
private fun pillContentColor(item: FloatingPillItem): Color {
    val liquid = isLiquidGlass()
    val color = when {
        item.selected == true -> ActionTone.Accent.colors(liquid).content
        item.tone == ActionTone.Accent -> LocalAccent.current ?: MaterialTheme.colorScheme.primary
        else -> item.tone.colors(liquid).content
    }
    return if (item.enabled) color else color.copy(alpha = color.alpha * Defaults.DISABLED_ALPHA)
}

/**
 * How a pill shares its [room] between names as wide as [labels]: equally while each fits its equal
 * share, else by what each takes.
 */
internal class PillSlots(labels: List<Dp>, room: Dp) {
    private val needed = labels.map { it + PillLabelPadding * 2 }
    private val total = needed.fold(0.dp, Dp::plus)

    /** Whether every name has the room to be read in full. */
    val labelsFit = total <= room

    /**
     * What the slots take between them, no more than they need, so a few actions sit on a compact
     * pill in the middle rather than spread across the whole screen.
     */
    val width = minOf(room, maxOf(total, PillSlotWidth * labels.size))

    /** The share of each slot. */
    val weights: List<Float> = if (!labelsFit || needed.all { it <= width / labels.size }) {
        labels.map { 1f }
    } else {
        // Room left over is shared evenly, so a short name is not squeezed against a long one
        needed.map { (it + (width - total) / labels.size).value }
    }
}

/** Typography of an action's name, shared so a measured fit matches what gets drawn. */
internal val pillLabelStyle: TextStyle
    @Composable get() = MaterialTheme.typography.labelSmall

private val FloatingPillHeight = 64.dp
private val PillActionHeight = 52.dp
private val PillInset = 6.dp

/** How much larger than the indicator the lens is, enough to reach over both edges of the bar. */
private val LensGrowth = 24.dp

/** How wide a slot is where the names leave it the choice. */
private val PillSlotWidth = 96.dp
private val PillLabelPadding = 4.dp
private val SelectedEdgeWidth = 1.dp
