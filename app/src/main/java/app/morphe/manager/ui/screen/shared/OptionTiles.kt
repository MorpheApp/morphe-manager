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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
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
    item: @Composable (item: T, modifier: Modifier) -> Unit
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)) {
        items.chunked(columns).forEach { row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)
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
 * One choice of an [IconOptionGroup].
 *
 * @param description What picking it does, or what it is set to, where that takes more than its [label].
 */
@Immutable
data class IconOption<T>(val value: T, val icon: ImageVector, val label: String, val description: String? = null)

/** An [OptionGroup] of named choices, each tile an icon over its label. */
@Composable
fun <T> IconOptionGroup(
    options: List<IconOption<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    OptionGroup(items = options, modifier = modifier) { option, shape, interactionSource, itemModifier ->
        val isSelected = option.value == selected
        SelectionTile(
            selected = isSelected,
            onClick = { onSelect(option.value) },
            label = option.label,
            minHeight = if (isLandscape()) 72.dp else 64.dp,
            modifier = itemModifier,
            shape = shape,
            interactionSource = interactionSource
        ) {
            Icon(
                imageVector = option.icon,
                contentDescription = null,
                // Selected tiles carry what the tile resolved against its own fill, the rest keep
                // the accent they are drawn in
                tint = if (isSelected) LocalContentColor.current else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

/**
 * An [IconOptionGroup] for a few things set up one at a time, each tile wide enough to tell what its
 * own is set to. The [selected] one is what the controls below it are for.
 */
@Composable
fun <T> DescribedOptionGroup(
    options: List<IconOption<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    OptionGroup(items = options, modifier = modifier) { option, shape, interactionSource, itemModifier ->
        SelectionTile(
            selected = option.value == selected,
            onClick = { onSelect(option.value) },
            minHeight = 60.dp,
            modifier = itemModifier,
            shape = shape,
            interactionSource = interactionSource
        ) {
            IconTextRow(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = Defaults.SpaceLarge, vertical = Defaults.SpaceSmall),
                leadingContent = { ThemedIcon(icon = option.icon) },
                title = option.label,
                description = option.description,
                titleColor = LocalContentColor.current,
                descriptionColor = LocalContentColor.current
            )
        }
    }
}
