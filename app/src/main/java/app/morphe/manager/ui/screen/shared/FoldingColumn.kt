/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth

/**
 * Column for content that folds in and out, see [FoldingVisibility], its blocks [spacing] apart.
 *
 * A column spaced by its arrangement keeps the gap of a block until it has folded, and then drops
 * it in one jump. Here a block opens the gap above it no wider than itself, so the twofold as one.
 */
@Composable
fun FoldingColumn(
    spacing: Dp,
    modifier: Modifier = Modifier,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    content: @Composable () -> Unit
) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val gap = spacing.roundToPx()
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val tops = IntArray(placeables.size)
        var height = 0
        placeables.forEachIndexed { index, placeable ->
            // Nothing above the first block it shows, however many folded ones stand before it
            height += minOf(gap, placeable.height, height)
            tops[index] = height
            height += placeable.height
        }
        val width = constraints.constrainWidth(placeables.maxOfOrNull { it.width } ?: 0)
        // Held to the least height it is given, which a short page would otherwise be centered in
        layout(width, constraints.constrainHeight(height)) {
            placeables.forEachIndexed { index, placeable ->
                placeable.place(horizontalAlignment.align(placeable.width, width, layoutDirection), tops[index])
            }
        }
    }
}
