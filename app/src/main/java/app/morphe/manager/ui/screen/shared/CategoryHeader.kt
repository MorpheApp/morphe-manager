/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.notification.UserMessages
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import org.koin.compose.koinInject

/**
 * Frosted-glass row primitive shared by [CategoryHeader] and the rows styled after it.
 *
 * When both [onClick] and [onLongClick] are non-null a `combinedClickable` is wired; when
 * only [onLongClick] is present, [onClick] falls back to a no-op so long-press can still fire
 * on a non-tappable row.
 *
 * A non-null [color] replaces the frosted fill, for rows that belong to something already
 * carrying a color of its own. [below] goes under the title, in its column, as a list item's
 * supporting line does. A [shape] given outright, as a segment of a block takes from its place,
 * is eased into as it changes.
 */
@Composable
internal fun GlassCategoryRow(
    title: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    count: String? = null,
    shape: CornerBasedShape? = null,
    color: Color? = null,
    borderColor: Color? = null,
    below: (@Composable () -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    val shape = shape?.let { animateCornersAsState(it) } ?: RoundedCornerShape(Defaults.CornerLargeIncreased)
    val containerColor = color ?: GlassButtonDefaults.containerColor()
    val borderColor = borderColor ?: GlassButtonDefaults.borderColor()
    val contentColor = MaterialTheme.colorScheme.onSurface
    val mutedContentColor = MaterialTheme.colorScheme.onSurfaceVariant

    val interactionModifier = when {
        onLongClick != null -> Modifier.shapedCombinedClickable(
            shape = shape,
            onLongClick = onLongClick,
            onClick = onClick ?: {}
        )
        onClick != null -> Modifier.shapedClickable(shape, onClick = onClick)
        else -> Modifier
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(interactionModifier),
        color = containerColor,
        contentColor = contentColor,
        shape = shape,
        border = CardBorder.of(borderColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                // A supporting line makes it a two-line item, which keeps more room around it
                .padding(
                    // Inset as the cards it heads, so a block keeps one edge
                    horizontal = Defaults.SpaceLarge,
                    vertical = if (below != null) Defaults.SpaceMedium else Defaults.SpaceSmall
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)
        ) {
            leading?.invoke()
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (count != null) {
                        Text(
                            text = count,
                            style = MaterialTheme.typography.labelMedium,
                            color = mutedContentColor,
                            maxLines = 1
                        )
                    }
                }
                below?.invoke()
            }
            trailing()
        }
    }
}

/**
 * Row that titles one collapsible section of a grouped list.
 *
 * @param onToggle Folds or unfolds the section, or null for one that stays as it is.
 * @param actions What a long press offers in a menu, see [groupActions]. Empty for a section nothing
 *   can be done with, which the press then says, and null while the press is off.
 * @param folderTint Color of the folder, which hints at what a collapsed section holds.
 * @param leading Stands in for the folder.
 * @param accent Color of a section that belongs to something already carrying one.
 */
@Composable
internal fun CategoryHeader(
    title: String,
    count: String,
    collapsed: Boolean,
    onToggle: (() -> Unit)?,
    actions: List<SelectionAction>?,
    modifier: Modifier = Modifier,
    folderTint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    leading: (@Composable () -> Unit)? = null,
    accent: Color? = null,
    dragHandle: (@Composable () -> Unit)? = null
) {
    val messages = koinInject<UserMessages>()
    var menuOpen by remember { mutableStateOf(false) }

    // Holds the menu too, which opens under the header it is about
    Box(modifier = modifier) {
        GlassCategoryRow(
            title = title,
            count = count,
            onClick = onToggle,
            onLongClick = actions?.let {
                { if (it.isEmpty()) messages.show(R.string.home_category_actions_unavailable) else menuOpen = true }
            },
            leading = leading ?: {
                Icon(
                    imageVector = if (collapsed) MaterialSymbols.Rounded.Folder else MaterialSymbols.Rounded.Folder_open,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                    tint = folderTint
                )
            },
            trailing = {
                dragHandle?.invoke()
                if (onToggle != null) {
                    Icon(
                        imageVector = if (collapsed) MaterialSymbols.Rounded.Expand_more else MaterialSymbols.Rounded.Expand_less,
                        contentDescription = stringResource(if (collapsed) R.string.expand else R.string.collapse),
                        modifier = Modifier.size(24.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            color = appAccentCardFill(accent),
            borderColor = accent?.let { appAccentBorder(it) }
        )
        ActionsMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
            // A reorder begun from the menu turns the long press off while the menu fades
            actions = rememberWhileVisible(menuOpen, actions.orEmpty())
        )
    }
}
