/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.patcher

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.ui.screen.shared.ActionGlassButton
import app.morphe.manager.ui.screen.shared.BottomActionTone
import app.morphe.manager.ui.screen.shared.Defaults
import app.morphe.manager.ui.screen.shared.GlassButtonDefaults
import app.morphe.manager.ui.screen.shared.labelsFitSlots
import app.morphe.manager.ui.screen.shared.rememberAccessibilityEnabled
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import com.composables.icons.materialsymbols.roundedfilled.*

/** Height of every patcher action, so the result's own row and the bar under it line up. */
internal val PatcherActionHeight = 56.dp

private const val EnterMillis = 200

/**
 * Patcher bottom action bar: a centered, width-capped row of equally weighted buttons, animated
 * as the set changes.
 *
 * Pass a zero [horizontalPadding] where the bar sits in a column that is inset already, so the
 * two insets do not stack and the buttons keep the edges of the content above them.
 *
 * A non-null [onGamesClick] adds a way to the mini-games.
 */
@Composable
fun PatcherBottomActionBar(
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = Defaults.SpaceLarge,

    // Visibility control
    showCancelButton: Boolean = true,
    showHomeButton: Boolean = true,

    // Actions, needed only for the buttons shown
    onCancelClick: () -> Unit = {},
    onHomeClick: () -> Unit = {},
    onGamesClick: (() -> Unit)? = null,
    onReopenInstallerClick: (() -> Unit)? = null
) {
    val reduceMotion = rememberAccessibilityEnabled()

    // Buttons present when the bar itself appears are drawn in place; only later arrivals fade
    val settled = remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { settled.value = true }
    val animateEntry = settled.value && !reduceMotion

    // Only the buttons the current state calls for are emitted, and each one takes an equal
    // share of the row, so two actions split it in half and the third slots in between them
    val cancelLabel = if (showCancelButton) stringResource(android.R.string.cancel) else ""
    val homeLabel = if (showHomeButton) stringResource(R.string.home) else ""
    val gamesLabel = if (onGamesClick != null) stringResource(R.string.mini_games_short) else ""
    val reopenLabel = if (onReopenInstallerClick != null) stringResource(R.string.installer_reopen) else ""
    val labels = remember(cancelLabel, homeLabel, gamesLabel, reopenLabel) {
        listOf(cancelLabel, homeLabel, gamesLabel, reopenLabel).filter { it.isNotEmpty() }
    }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val barWidth = maxWidth.coerceAtMost(Defaults.ContentMaxWidth)
        val showLabels = labelsFitSlots(
            labels = labels,
            style = GlassButtonDefaults.labelStyle,
            width = barWidth - horizontalPadding * 2,
            spacing = Defaults.SpaceMedium,
            // What a button spends on everything but the label
            inset = GlassButtonDefaults.HorizontalPadding * 2 + GlassButtonDefaults.IconSize +
                    GlassButtonDefaults.IconLabelSpacing
        )

        Row(
            modifier = Modifier
                .width(barWidth)
                .align(Alignment.Center)
                // The gap between buttons and the gap below them are one rhythm, so the
                // bar reads as evenly spaced rather than wider in one direction
                .padding(bottom = Defaults.SpaceMedium)
                .padding(horizontal = horizontalPadding),
            horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceMedium),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left: Cancel button
            if (showCancelButton) {
                BarButton(
                    onClick = onCancelClick,
                    icon = MaterialSymbols.RoundedFilled.Close,
                    text = cancelLabel,
                    showLabel = showLabels,
                    animateEntry = animateEntry,
                    tone = BottomActionTone.Destructive
                )
            }

            // Center: Home button
            if (showHomeButton) {
                BarButton(
                    onClick = onHomeClick,
                    icon = MaterialSymbols.RoundedFilled.Home,
                    text = homeLabel,
                    showLabel = showLabels,
                    animateEntry = animateEntry
                )
            }

            // Right: Mini-games button, last so it keeps the same edge from patching to the result
            if (onGamesClick != null) {
                BarButton(
                    onClick = onGamesClick,
                    icon = MaterialSymbols.Rounded.Sports_esports,
                    text = gamesLabel,
                    showLabel = showLabels,
                    animateEntry = animateEntry
                )
            }

            if (onReopenInstallerClick != null) {
                BarButton(
                    onClick = onReopenInstallerClick,
                    icon = MaterialSymbols.Rounded.Install_mobile,
                    text = reopenLabel,
                    showLabel = showLabels,
                    animateEntry = animateEntry,
                    tone = BottomActionTone.Accent
                )
            }
        }
    }
}

/**
 * One button of [PatcherBottomActionBar]. A button arriving after the bar is up widens into its
 * share of the row rather than appearing at full width.
 */
@Composable
private fun RowScope.BarButton(
    onClick: () -> Unit,
    icon: ImageVector,
    text: String,
    showLabel: Boolean,
    animateEntry: Boolean,
    tone: BottomActionTone = BottomActionTone.Neutral
) {
    // Entry is animated through the weight, so the row genuinely reflows and neighbors can never
    // be drawn over each other. A button that arrives with the bar is laid out at full width
    val entering = remember { animateEntry }
    val entry = remember { Animatable(if (entering) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (entering) entry.animateTo(1f, tween(EnterMillis))
    }

    // Weight has to stay above zero, and the content is clipped while the slot is still
    // narrower than it
    Box(
        modifier = Modifier
            .weight(entry.value.coerceAtLeast(0.001f))
            .clipToBounds()
            .then(if (entering) Modifier.graphicsLayer { alpha = entry.value } else Modifier)
    ) {
        PatcherActionButton(
            onClick = onClick,
            icon = icon,
            text = text,
            showLabel = showLabel,
            tone = tone,
            modifier = Modifier
                .fillMaxWidth()
                .height(PatcherActionHeight)
        )
    }
}

/** Glass action of the patcher screens, sized by [modifier], at the height of the patcher's actions. */
@Composable
internal fun PatcherActionButton(
    onClick: () -> Unit,
    icon: ImageVector,
    text: String,
    modifier: Modifier = Modifier,
    showLabel: Boolean = false,
    tone: BottomActionTone = BottomActionTone.Neutral,
    enabled: Boolean = true,
    showProgress: Boolean = false,
    shape: Shape = Defaults.PillShape,
    interactionSource: MutableInteractionSource? = null
) {
    ActionGlassButton(
        onClick = onClick,
        icon = icon,
        modifier = modifier,
        text = text,
        showLabel = showLabel,
        tone = tone,
        enabled = enabled,
        showProgress = showProgress,
        shape = shape,
        height = PatcherActionHeight,
        interactionSource = interactionSource
    )
}
