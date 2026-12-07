/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutModifier
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.util.lerp
import app.morphe.manager.R

/**
 * A [SectionCard] under a [CardHeader] that folds its [content] away on a tap of the header, for
 * cards sharing the height of a dialog in a [FoldingCardStack]: one folded leaves its room to the other.
 *
 * @param expandedState Whether the card is open, and how far it is on its way there.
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
                modifier = FoldsToNothing,
                enter = Animations.expandFadeEnter,
                exit = Animations.shrinkFadeExit
            ) {
                content()
            }
        }
    }
}

/**
 * The least a card's content asks for is nothing, as that is what it folds to. What the card
 * itself asks for at least is then its header, which is how a [FoldingCardStack] learns the room
 * a folded card keeps, whatever the content is made of.
 */
private object FoldsToNothing : LayoutModifier {
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int) = 0
}

/**
 * One or two [FoldingSectionCard]s sharing a height, such as a dialog's. The last card takes what
 * is left of it while open, such as a log, and is its header alone once folded.
 *
 * The card above it is as tall as its content. While the last card is open it stops at
 * [upperShare] of the height, so that one is never left a line or two. Once the last card is
 * folded it may take all that card leaves.
 *
 * The room moves from one card to the other as the last one folds, in step with its content.
 *
 * @param fillExpanded The state the last card is given as its `expandedState`.
 */
@Composable
fun FoldingCardStack(
    fillExpanded: MutableTransitionState<Boolean>,
    upperShare: Float,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val fills = fillExpanded.targetState
    // Read while measuring, so the cards are laid out again on the way and not recomposed
    val fillOpen = animateFloatAsState(
        targetValue = if (fills) 1f else 0f,
        animationSpec = Animations.defaultTween(),
        label = "folding_card_stack"
    )

    Layout(content = content, modifier = modifier) { measurables, constraints ->
        require(measurables.size in 1..2) { "A folding card stack holds one or two cards" }
        val fill = measurables.last()
        val upper = measurables.first().takeIf { measurables.size == 2 }
        val height = constraints.maxHeight
        val gap = Defaults.SpaceSmall.roundToPx()
        val cards = constraints.copy(minHeight = 0)

        val upperPlaceable = upper?.let {
            val folded = fill.minIntrinsicHeight(constraints.maxWidth)
            val open = height * upperShare
            val limit = lerp(height - gap - folded.toFloat(), open, fillOpen.value)
            it.measure(cards.copy(maxHeight = limit.toInt().coerceAtLeast(0)))
        }
        val fillTop = upperPlaceable?.let { it.height + gap } ?: 0
        val room = (height - fillTop).coerceAtLeast(0)
        // Folding, it shrinks with its content rather than standing empty until that is gone
        val fillPlaceable = fill.measure(cards.copy(minHeight = if (fills) room else 0, maxHeight = room))

        layout(constraints.maxWidth, height) {
            upperPlaceable?.place(0, 0)
            fillPlaceable.place(0, fillTop)
        }
    }
}
