/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import app.morphe.manager.R
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/** Something to do with one row of a list, or with all those picked in it at once. */
@Immutable
data class SelectionAction(
    val icon: ImageVector,
    val label: String,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    val tone: ActionTone = ActionTone.Neutral
)

/** What a [SelectionBar] offers, kept together to be held on to as one while the bar slides off. */
private data class SelectionActions(
    val shown: List<SelectionAction>,
    val more: List<SelectionAction>,
    val enabled: Boolean
)

/**
 * What can be done with the rows picked in a list, for the `bottomBar` of a [PageScaffold] while the
 * [selection] is on. It takes the place and the look of the main screen's navigation, while the
 * header says how many rows are picked, see [ListSelection].
 *
 * The [actions] stand under their names, those with no room for them in a menu at the end, ahead of
 * the less common ones in [more]. None has anything to act on until something is picked. One that
 * applies to nothing picked is held back rather than left out, so the rest stay where they are.
 */
@Composable
fun SelectionBar(
    selection: SelectionState<*>,
    actions: List<SelectionAction>,
    modifier: Modifier = Modifier,
    more: List<SelectionAction> = emptyList()
) {
    // Most actions end the selection, which would blank the bar as it slides off
    val offered = rememberWhileVisible(selection.isActive, SelectionActions(actions, more, selection.isNotEmpty))
    val moreLabel = stringResource(R.string.more)
    val labelWidths = rememberLabelWidths(offered.shown.map { it.label } + moreLabel, pillLabelStyle)
    var menuOpen by remember { mutableStateOf(false) }

    FloatingPillBar(modifier) { room ->
        val fitting = fittingActions(
            labels = labelWidths.dropLast(1),
            moreLabel = labelWidths.last(),
            hasMore = offered.more.isNotEmpty(),
            room = room
        )
        val folded = offered.shown.drop(fitting) + offered.more
        val moreSlot = FloatingPillItem(
            icon = MaterialSymbols.Rounded.More_vert,
            label = moreLabel,
            onClick = { menuOpen = true },
            enabled = offered.enabled && folded.any { it.enabled },
            menu = {
                ActionsMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                    // A removal is kept away from the finger, at the end of the menu
                    actions = folded.sortedBy { it.tone == ActionTone.Destructive }
                )
            }
        )
        offered.shown.take(fitting).map { action ->
            FloatingPillItem(
                icon = action.icon,
                label = action.label,
                onClick = action.onClick,
                tone = action.tone,
                enabled = offered.enabled && action.enabled
            )
        } + listOfNotNull(moreSlot.takeIf { folded.isNotEmpty() })
    }
}

/**
 * How many of the actions whose [labels] are this wide stand in the [room] of a pill, the rest of
 * them in a menu behind a slot of its own. That slot is there for the actions kept in the menu, if
 * it [hasMore], even with room for all the others. One action always stands, however long its name.
 */
internal fun fittingActions(labels: List<Dp>, moreLabel: Dp, hasMore: Boolean, room: Dp): Int =
    (labels.size downTo 1).firstOrNull { count ->
        val withMenu = hasMore || count < labels.size
        PillSlots(labels.take(count) + listOfNotNull(moreLabel.takeIf { withMenu }), room).labelsFit
    } ?: 1
