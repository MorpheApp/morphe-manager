/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.ui.theme.ThemeTraitsDefaults
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/** How far a back gesture draws a docked panel down before it lets go. */
private val PanelBackSlide = 96.dp

/**
 * Slide-up surface docked over the bottom of a list, such as the options the list is arranged by or
 * the form sources are added from. It sits on the bottom edge of the screen like a sheet, its content
 * clear of the navigation bar and of the keyboard. Unlike a sheet it leaves the list above it live.
 *
 * Meant for the home screen's footer dock and the bottom bar of a [PageScaffold], so the surface,
 * blur and enter/exit animations stay the same everywhere one is docked.
 *
 * @param onBack Closes the panel on back or once it is drawn down, which it follows down as it
 * goes. Required so no panel is left to a back handler that cannot animate it, such as that of
 * the page it is docked to.
 */
@Composable
fun DockedPanel(
    visible: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val backProgress = remember { Animatable(0f) }
    // How far the finger has drawn the panel down, kept apart from the back gesture, which only
    // previews the closing over a short way
    val dragOffset = remember { mutableFloatStateOf(0f) }
    // A gesture that closed the panel leaves it drawn down, which the next opening must not inherit
    LaunchedEffect(visible) {
        if (visible) {
            backProgress.snapTo(0f)
            dragOffset.floatValue = 0f
        }
    }
    BackGestureHandler(
        enabled = visible,
        onDrag = { backProgress.snapTo(it) },
        onCancel = { backProgress.animateTo(0f) },
        onBack = onBack
    )

    AnimatedVisibility(
        visible = visible,
        enter = Animations.springSlideUpEnter,
        exit = Animations.springSlideDownExit,
        modifier = modifier
    ) {
        val surface = ThemeTraitsDefaults.surfaceColor(MaterialTheme.colorScheme.background)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .belowStatusBar()
                .graphicsLayer {
                    val drawnBack = FastOutSlowInEasing.transform(backProgress.value) * PanelBackSlide.toPx()
                    translationY = drawnBack + dragOffset.floatValue
                }
                // A surface of its own with an edge of its own, blurring what scrolls under it
                .glassFill(surface, SheetShape, density = GlassDensity.PANEL, docked = ScreenEdge.BOTTOM)
                .sheetBorder(glassBorder(CardBorder.neutral), SheetShape),
            shape = SheetShape,
            color = Color.Transparent,
            contentColor = contentColorFor(surface)
        ) {
            Column(
                modifier = Modifier
                    .drawnDownBy(dragOffset, onDismiss = onBack)
                    .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                    .padding(bottom = Defaults.SpaceExtraSmall)
            ) {
                PanelHandle()
                content()
            }
        }
    }
}

/**
 * Holds a panel under the status bar, however much it holds and however far the keyboard lifts it,
 * so a panel taller than the room left scrolls its content rather than running up under the bar.
 */
@Composable
private fun Modifier.belowStatusBar(): Modifier {
    val statusBar = WindowInsets.statusBars
    return layout { measurable, constraints ->
        val placeable = measurable.measure(
            if (constraints.hasBoundedHeight) {
                val room = (constraints.maxHeight - statusBar.getTop(this)).coerceAtLeast(constraints.minHeight)
                constraints.copy(maxHeight = room)
            } else constraints
        )
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
}

/** Shape of a surface rising from the bottom edge, a panel docked there: Material's sheet corners. */
val SheetShape: Shape = RoundedCornerShape(topStart = Defaults.CornerExtraLarge, topEnd = Defaults.CornerExtraLarge)

/**
 * Lets a [DockedPanel] be drawn down by [offset] wherever no list in it takes the drag, all the way
 * with the finger, closing past half its height or on a flick and settling back otherwise.
 */
@Composable
private fun Modifier.drawnDownBy(offset: MutableFloatState, onDismiss: () -> Unit): Modifier {
    val flick = with(LocalDensity.current) { DismissVelocity.toPx() }
    var height by remember { mutableIntStateOf(0) }
    // Moved in step with the finger rather than from a coroutine per step, which would land late
    // and cut short the settling that began when the finger let go
    val dragState = rememberDraggableState { delta ->
        offset.floatValue = (offset.floatValue + delta).coerceIn(0f, height.toFloat())
    }
    return onSizeChanged { height = it.height }
        .draggable(
            state = dragState,
            orientation = Orientation.Vertical,
            onDragStopped = { velocity ->
                if (offset.floatValue > height / 2f || velocity > flick) {
                    onDismiss()
                } else {
                    // Settled as a drag of its own, which a new touch takes over from cleanly
                    dragState.drag {
                        animate(offset.floatValue, 0f) { value, _ -> dragBy(value - offset.floatValue) }
                    }
                }
            }
        )
}

/**
 * The handle atop a [DockedPanel], saying it can be drawn down. Only drawn, as every panel closes
 * from a control of its own and from back, which a screen reader reaches without it.
 */
@Composable
private fun PanelHandle() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = Defaults.SpaceSmall),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(width = 32.dp, height = 4.dp)
                .background(LocalContentColor.current.copy(alpha = 0.4f), Defaults.PillShape)
        )
    }
}

/** How fast a flick down a panel has to be to close it however little it has moved. */
private val DismissVelocity = 600.dp

/**
 * Top line of a panel in a [DockedPanel]: what it is about at the start, and its controls at the end,
 * which are [TitleAction]s so they read like the ones in a page's header.
 *
 * @param onClose Closes the panel from the last of its controls, named by [closeLabel]. Null where
 *   the panel stays for as long as its page does.
 */
@Composable
fun PanelHeader(
    title: @Composable () -> Unit,
    onClose: (() -> Unit)?,
    closeLabel: String = stringResource(R.string.close),
    actions: @Composable RowScope.() -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Defaults.SpaceLarge, vertical = Defaults.SpaceMedium),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.weight(1f)) { title() }
        Row(
            horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall),
            verticalAlignment = Alignment.CenterVertically
        ) {
            actions()
            if (onClose != null) {
                TitleAction(
                    icon = MaterialSymbols.Rounded.Close,
                    contentDescription = closeLabel,
                    onClick = onClose,
                    style = TitleActionStyle.Neutral
                )
            }
        }
    }
}

/** Title of a [PanelHeader], set like the section headers across the app. */
@Composable
fun PanelTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

/** Line under a [PanelTitle] with a detail of what the panel holds, such as a count or a size. */
@Composable
fun PanelSubtitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/**
 * One row of a panel in a [DockedPanel]: [icon] and [title] at the start and [trailing] after it,
 * such as the value the row opens. [trailing] takes what the title leaves, and at least half the row
 * when both run long, the title scrolling past the rest. Every row of a panel is one of these, so
 * its actions and its settings read as one list.
 */
@Composable
fun PanelRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    iconTint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null
) {
    val alpha = if (enabled) 1f else Defaults.DISABLED_ALPHA
    Row(
        modifier = modifier
            .fillMaxWidth()
            // Pressed like a menu item, on a rounded plate held off the panel's edge, so the
            // highlight does not run into the border and the corners the panel is drawn with
            .padding(horizontal = PanelRowInset)
            .heightIn(min = 48.dp)
            .then(
                if (onLongClick != null) {
                    Modifier.shapedCombinedClickable(
                        PanelRowShape,
                        enabled = enabled,
                        onLongClickLabel = onLongClickLabel,
                        onLongClick = onLongClick,
                        onClick = onClick
                    )
                } else {
                    Modifier.shapedClickable(PanelRowShape, enabled = enabled, role = Role.Button, onClick = onClick)
                }
            )
            .padding(horizontal = Defaults.SpaceLarge - PanelRowInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceLarge)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint.copy(alpha = iconTint.alpha * alpha),
                modifier = Modifier.size(Defaults.IconSize)
            )
        }
        Layout(
            content = {
                // Set like the item rows across the app
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = titleColor.copy(alpha = titleColor.alpha * alpha),
                    maxLines = 1,
                    modifier = Modifier.marquee()
                )
                if (trailing != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceLarge),
                        content = trailing
                    )
                }
            },
            modifier = Modifier.weight(1f)
        ) { measurables, constraints ->
            val width = constraints.maxWidth
            val gap = Defaults.SpaceLarge.roundToPx()
            val titleNatural = measurables[0].maxIntrinsicWidth(constraints.maxHeight)
            val endMax = maxOf((width - gap) / 2, width - gap - titleNatural).coerceAtLeast(0)
            val end = measurables.getOrNull(1)?.measure(Constraints(maxWidth = endMax))
            val titleWidth = (width - (end?.let { it.width + gap } ?: 0)).coerceAtLeast(0)
            val start = measurables[0].measure(Constraints(maxWidth = titleWidth))
            val height = maxOf(start.height, end?.height ?: 0, constraints.minHeight)
            layout(width, height) {
                start.placeRelative(0, (height - start.height) / 2)
                end?.placeRelative(width - end.width, (height - end.height) / 2)
            }
        }
    }
}

/** Gap between a panel's edge and the plate a pressed row lights up. */
private val PanelRowInset = Defaults.SpaceSmall

private val PanelRowShape = RoundedCornerShape(Defaults.CornerMedium)
