/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Lays [items] out [columns] to a row, padding a short last row so every tile keeps one width.
 * Tiles in a row share the height of the tallest, so one whose label wraps does not stand out.
 */
@Composable
fun <T> OptionGrid(
    items: List<T>,
    columns: Int,
    modifier: Modifier = Modifier,
    spacing: Dp = 8.dp,
    item: @Composable (item: T, modifier: Modifier) -> Unit
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(spacing)) {
        items.chunked(columns).forEach { row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(spacing)
            ) {
                row.forEach { item(it, Modifier.weight(1f).fillMaxHeight()) }
                repeat(columns - row.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * A single choice among a few [items], as one connected group whose buttons widen under a press,
 * as an expressive button group's do. The picked tile rounds itself out, see [SelectionTile].
 */
@Composable
fun <T> OptionGroup(
    items: List<T>,
    modifier: Modifier = Modifier,
    item: @Composable (item: T, shape: CornerBasedShape, interactionSource: MutableInteractionSource, modifier: Modifier) -> Unit
) {
    ButtonGroupRow(modifier = modifier) {
        items.forEachIndexed { index, option ->
            val interactionSource = remember { MutableInteractionSource() }
            item(
                option,
                ConnectedShapes.Pill.inRow(index, items.size),
                interactionSource,
                Modifier.buttonGroupItem(interactionSource)
            )
        }
    }
}

/**
 * An icon over a label, for a choice among a few: the appearance settings lay their themes,
 * backgrounds and modes out in these, and the color picker its modes.
 *
 * @param compact Shorter, with a smaller icon, for a row of choices that sits inline on the tab
 *        rather than in a picker of its own.
 */
@Composable
fun ModernIconOptionCard(
    selected: Boolean,
    onClick: () -> Unit,
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    shape: CornerBasedShape = SelectionTileShape,
    interactionSource: MutableInteractionSource? = null
) {
    val windowSize = rememberWindowSize()
    val iconSize = when {
        compact -> 22.dp
        windowSize.widthSizeClass == WindowWidthSizeClass.Compact -> 32.dp
        windowSize.widthSizeClass == WindowWidthSizeClass.Medium -> 36.dp
        else -> 40.dp
    }

    SelectionTile(
        selected = selected,
        onClick = onClick,
        label = label,
        minHeight = when {
            compact -> if (isLandscape()) 72.dp else 64.dp
            else -> if (isLandscape()) 92.dp else 80.dp
        },
        modifier = modifier,
        shape = shape,
        interactionSource = interactionSource
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            // Selected tiles carry what the tile resolved against its own fill, the rest keep
            // the accent they are drawn in
            tint = if (selected) LocalContentColor.current else MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(iconSize)
        )
    }
}
