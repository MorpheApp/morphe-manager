/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.ui.theme.readableOn

/** Resting shape of a [SelectionTile] standing on its own rather than in a connected group. */
val SelectionTileShape = RoundedCornerShape(Defaults.CornerLarge)

/**
 * Grid-style selectable tile used in the appearance pickers: a [picture] over a [label]. A picked
 * tile's content draws in 'LocalContentColor', which the tinted fill decides.
 *
 * @param minHeight A floor rather than a fixed height, so a label under a large font scale grows
 *   the tile.
 */
@Composable
fun SelectionTile(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    minHeight: Dp,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: CornerBasedShape = SelectionTileShape,
    interactionSource: MutableInteractionSource? = null,
    picture: @Composable () -> Unit
) = SelectionTile(
    selected = selected,
    onClick = onClick,
    minHeight = minHeight,
    modifier = modifier,
    enabled = enabled,
    shape = shape,
    interactionSource = interactionSource
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(Defaults.SpaceMedium),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        picture()
        Spacer(modifier = Modifier.height(Defaults.SpaceExtraSmall))
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = if (selected) LocalContentColor.current else MaterialTheme.colorScheme.onSurface,
            maxLines = 2, // Allow 2 lines for text wrapping
            overflow = TextOverflow.Ellipsis,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            textAlign = TextAlign.Center,
            lineHeight = MaterialTheme.typography.bodySmall.fontSize * 1.2
        )
    }
}

/**
 * The tile itself, for one whose [content] is laid out in a way of its own. Its own shape, but the
 * glass button palette, so a tile and a tab offering the same kind of choice cannot drift apart.
 */
@Composable
fun SelectionTile(
    selected: Boolean,
    onClick: () -> Unit,
    minHeight: Dp,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: CornerBasedShape = SelectionTileShape,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable () -> Unit
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    // The picked tile rounds out fully, as a picked button of a group does, wherever it stands
    val tileShape = rememberPressShape(
        source,
        animateCornersAsState(if (selected) Defaults.PillShape else shape),
        enabled
    )
    val containerColor = GlassButtonDefaults.containerColor(selected)
    val borderColor = if (enabled) {
        GlassButtonDefaults.borderColor(selected)
    } else {
        MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
    }
    val state = stringResource(if (selected) R.string.state_selected else R.string.state_not_selected)

    Surface(
        modifier = modifier
            .heightIn(min = minHeight)
            .semantics(mergeDescendants = true) {
                role = Role.RadioButton
                this.selected = selected
                stateDescription = state
            },
        shape = tileShape,
        color = containerColor,
        contentColor = GlassButtonDefaults.contentColor(selected)
            .readableOn(containerColor, MaterialTheme.colorScheme.surface),
        // The thicker edge is what marks the picked tile, so only the resting one follows the setting
        border = if (selected) CardBorder.state(borderColor, width = 2.dp) else CardBorder.of(borderColor),
        onClick = onClick,
        enabled = enabled,
        interactionSource = source,
        content = content
    )
}
