/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.appearance

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import app.morphe.manager.R
import app.morphe.manager.domain.manager.HomeSwipeAction
import app.morphe.manager.ui.screen.home.icon
import app.morphe.manager.ui.screen.home.side
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.theme.AppCardColorDefaults
import app.morphe.manager.ui.theme.gradientColors
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Swipe
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlin.time.Duration.Companion.milliseconds

/** Settings row naming what a swipe does each way, opening [SwipesDialog] on tap. */
@Composable
fun SwipesSettingsItem(towardStart: HomeSwipeAction, towardEnd: HomeSwipeAction, onClick: () -> Unit) {
    // In the order the directions lie, so the left one is named first in every layout
    val [left, right] = if (isRtl()) towardEnd to towardStart else towardStart to towardEnd
    SettingsItem(
        onClick = onClick,
        title = stringResource(R.string.settings_appearance_swipes),
        subtitle = "${stringResource(left.labelRes)} · ${stringResource(right.labelRes)}",
        icon = MaterialSymbols.Rounded.Swipe
    )
}

/**
 * Picks what swiping an app card does, each way on its own. A pick applies at once and the card on
 * top slides aside to show it. That card can be swiped as well, though its actions run nothing.
 */
@Composable
fun DialogHostScope.SwipesDialog(
    towardStart: HomeSwipeAction,
    towardEnd: HomeSwipeAction,
    onTowardStartSelected: (HomeSwipeAction) -> Unit,
    onTowardEndSelected: (HomeSwipeAction) -> Unit,
    onDismiss: () -> Unit
) {
    var editsStart by rememberSaveable { mutableStateOf(true) }
    val edited = if (editsStart) towardStart else towardEnd

    val previewApp = rememberPreviewApp()
    val previewPackage = previewApp?.packageName.orEmpty()
    val offsetX = remember { Animatable(0f) }
    val threshold = with(LocalDensity.current) { SwipeActionThreshold.toPx() }
    LaunchedEffect(threshold) {
        snapshotFlow { editsStart to edited }.drop(1).collectLatest { [start, action] ->
            offsetX.snapTo(0f)
            if (action.uncovers) offsetX.nudge(if (start) -threshold else threshold, hold = 350.milliseconds)
        }
    }

    AppDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.settings_appearance_swipes),
        description = stringResource(R.string.settings_appearance_swipes_description),
        footer = {
            AppDialogOutlinedButton(
                text = stringResource(R.string.close),
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            )
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Defaults.SpaceMedium)) {
            SwipeableCardContainer(
                start = towardStart.side(previewPackage) {},
                end = towardEnd.side(previewPackage) {},
                offsetX = offsetX
            ) {
                DisplayOnly {
                    PreviewAppCard(
                        app = previewApp,
                        appColors = previewApp?.gradientColors ?: AppCardColorDefaults.defaultGradientColors
                    )
                }
            }

            // Laid out as the directions lie, the left one first in every layout
            val rtl = isRtl()
            OptionGroup(items = if (rtl) listOf(false, true) else listOf(true, false)) { start, shape, source, itemModifier ->
                ModernIconOptionCard(
                    selected = editsStart == start,
                    onClick = { editsStart = start },
                    icon = (if (start) towardStart else towardEnd).icon,
                    label = stringResource(
                        if (start != rtl) R.string.settings_appearance_swipes_left
                        else R.string.settings_appearance_swipes_right
                    ),
                    modifier = itemModifier,
                    compact = true,
                    shape = shape,
                    interactionSource = source
                )
            }

            CrossfadeText(
                text = stringResource(edited.descriptionRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )

            OptionGrid(items = HomeSwipeAction.entries, columns = 3) { action, itemModifier ->
                ModernIconOptionCard(
                    selected = action == edited,
                    onClick = { if (editsStart) onTowardStartSelected(action) else onTowardEndSelected(action) },
                    icon = action.icon,
                    label = stringResource(action.labelRes),
                    modifier = itemModifier,
                    compact = true
                )
            }
        }
    }
}

/** Whether a swipe for the action slides the card, rather than leaving it in place. */
private val HomeSwipeAction.uncovers: Boolean
    get() = this != HomeSwipeAction.NONE && this != HomeSwipeAction.SWITCH_PAGE
