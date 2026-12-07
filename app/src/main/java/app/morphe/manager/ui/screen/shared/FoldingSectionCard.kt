/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import app.morphe.manager.R

/**
 * A [SectionCard] under a [CardHeader] that folds its [content] away on a tap of the header, for
 * cards sharing the height of a dialog: one folded leaves its room to the others.
 *
 * @param expandedState Whether the card is open, and how far it is on its way there, which the
 *   room the cards take follows, see [foldingFill] and [aboveFoldingFill].
 * @param foldable False for a card with no other to leave its room to, which stays open under a
 *   plain header.
 * @param trailing Badges set ahead of the chevron, see [CardHeader].
 * @param wrapTrailing See [CardHeader].
 */
@Composable
fun FoldingSectionCard(
    title: String,
    icon: ImageVector,
    expandedState: MutableTransitionState<Boolean>,
    modifier: Modifier = Modifier,
    foldable: Boolean = true,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    wrapTrailing: Boolean = false,
    content: @Composable () -> Unit
) {
    val expanded = expandedState.targetState
    SectionCard(modifier = modifier, accentColor = LocalAccent.current) {
        Column {
            CardHeader(
                title = title,
                modifier = if (foldable) {
                    Modifier.shapedClickable(
                        shape = RectangleShape,
                        onClickLabel = stringResource(if (expanded) R.string.collapse else R.string.expand),
                        role = Role.Button,
                        onClick = { expandedState.targetState = !expanded }
                    )
                } else {
                    Modifier
                },
                icon = icon,
                trailing = {
                    trailing?.invoke(this)
                    if (foldable) ExpandChevron(expanded = expanded)
                },
                wrapTrailing = wrapTrailing
            )
            AnimatedVisibility(
                visibleState = expandedState,
                enter = Animations.expandFadeEnter,
                exit = Animations.shrinkFadeExit
            ) {
                content()
            }
        }
    }
}

/**
 * Whether the card still needs the room of its content: open, opening, or not done closing. A card
 * that fills the room it is given keeps its bounds until then, as content let loose while it is
 * still on its way out would take the whole dialog first.
 */
private val MutableTransitionState<Boolean>.holdsRoom: Boolean get() = currentState || targetState

/**
 * Height of the [FoldingSectionCard] that takes what its column has left, such as a log under the
 * cards above it. Folding, it shrinks with its content rather than standing empty until that is gone.
 */
fun Modifier.foldingFill(scope: ColumnScope, expandedState: MutableTransitionState<Boolean>): Modifier =
    if (expandedState.holdsRoom) with(scope) { weight(1f, fill = expandedState.targetState) } else this

/**
 * Height of a card set above the one sized by [foldingFill]: held to [maxHeight] while that card
 * needs its room, so it is never left a line or two, and free to take the column once it is folded.
 */
fun Modifier.aboveFoldingFill(
    scope: ColumnScope,
    fillState: MutableTransitionState<Boolean>,
    maxHeight: Dp
): Modifier =
    if (fillState.holdsRoom) heightIn(max = maxHeight) else with(scope) { weight(1f, fill = false) }
