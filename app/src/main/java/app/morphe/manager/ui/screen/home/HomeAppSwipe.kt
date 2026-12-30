/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.domain.manager.HomeSwipeAction
import app.morphe.manager.ui.model.HomeAppItem
import app.morphe.manager.ui.model.HomeSwipes
import app.morphe.manager.ui.screen.shared.SelectableCard
import app.morphe.manager.ui.screen.shared.SwipeAction
import app.morphe.manager.ui.screen.shared.SwipeActionConfig
import app.morphe.manager.ui.screen.shared.SwipeSide
import app.morphe.manager.ui.screen.shared.SwipeableCardContainer
import app.morphe.manager.ui.screen.shared.appAccentContent
import app.morphe.manager.ui.screen.shared.autoMirrored
import app.morphe.manager.ui.screen.shared.nudge
import app.morphe.manager.ui.screen.shared.rememberAppColor
import app.morphe.manager.ui.screen.shared.usableAppAccent
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/** Glyph of the action, on the card it is swiped from and where it is picked. */
internal val HomeSwipeAction.icon: ImageVector
    get() = when (this) {
        HomeSwipeAction.PATCHES -> MaterialSymbols.Rounded.Extension
        HomeSwipeAction.WHATS_NEW -> MaterialSymbols.Rounded.History
        HomeSwipeAction.PATCH -> MaterialSymbols.Rounded.Auto_fix_high
        HomeSwipeAction.QUEUE -> MaterialSymbols.Rounded.Playlist_add.autoMirrored
        HomeSwipeAction.OPEN -> MaterialSymbols.Rounded.Open_in_new.autoMirrored
        HomeSwipeAction.REINSTALL -> MaterialSymbols.Rounded.Install_mobile
        HomeSwipeAction.SOURCES -> MaterialSymbols.Rounded.Folder_code
        HomeSwipeAction.HIDE -> MaterialSymbols.Rounded.Visibility_off
        HomeSwipeAction.DELETE -> MaterialSymbols.Rounded.Delete
        HomeSwipeAction.SWITCH_PAGE -> MaterialSymbols.Rounded.Swap_horiz
        HomeSwipeAction.NONE -> MaterialSymbols.Rounded.Block
    }

/**
 * How the action looks under the card of [packageName]. One about the app's patches wears the app's own
 * color where its sources declare one, as its card and dialogs do.
 */
@Composable
private fun HomeSwipeAction.config(packageName: String): SwipeActionConfig {
    val colors = MaterialTheme.colorScheme
    val label = stringResource(labelRes)
    return when (this) {
        HomeSwipeAction.PATCHES,
        HomeSwipeAction.WHATS_NEW,
        HomeSwipeAction.PATCH -> {
            val accent = usableAppAccent(rememberAppColor(packageName))
            SwipeActionConfig(
                icon = icon,
                label = label,
                containerColor = accent ?: colors.primaryContainer,
                contentColor = accent?.let { appAccentContent(it) } ?: colors.onPrimaryContainer
            )
        }
        HomeSwipeAction.HIDE,
        HomeSwipeAction.DELETE -> SwipeActionConfig(icon, label, colors.errorContainer, colors.onErrorContainer)
        HomeSwipeAction.OPEN,
        HomeSwipeAction.REINSTALL -> SwipeActionConfig(icon, label, colors.tertiaryContainer, colors.onTertiaryContainer)
        HomeSwipeAction.QUEUE,
        HomeSwipeAction.SOURCES,
        HomeSwipeAction.SWITCH_PAGE,
        HomeSwipeAction.NONE -> SwipeActionConfig(icon, label, colors.secondaryContainer, colors.onSecondaryContainer)
    }
}

/**
 * The side of a card of [packageName] this action is picked for.
 *
 * @param onTrigger Null where the action has nothing to do for the card, see [SwipeAction].
 */
@Composable
internal fun HomeSwipeAction.side(packageName: String, onTrigger: (() -> Unit)?): SwipeSide = when (this) {
    HomeSwipeAction.SWITCH_PAGE -> SwipeSide.PassedOn
    HomeSwipeAction.NONE -> SwipeSide.Still
    else -> SwipeAction(config(packageName), onTrigger)
}

/** Swipe action bringing a hidden app back onto the list. */
@Composable
internal fun unhideSwipeConfig(): SwipeActionConfig {
    val colors = MaterialTheme.colorScheme
    return SwipeActionConfig(
        icon = MaterialSymbols.Rounded.Visibility,
        label = stringResource(R.string.unhide),
        containerColor = colors.tertiaryContainer,
        contentColor = colors.onTertiaryContainer
    )
}

/** Runs [action] for [item], asking first wherever it takes something away. */
internal fun HomeAppsSectionState.runSwipe(action: HomeSwipeAction, item: HomeAppItem, appActions: HomeAppActions) {
    when (action) {
        HomeSwipeAction.PATCHES -> appActions.onShowPatches(item)
        HomeSwipeAction.WHATS_NEW -> appActions.onShowChangelog(item)
        HomeSwipeAction.PATCH -> appActions.onPatchApp(item)
        HomeSwipeAction.QUEUE -> appActions.onAddToQueue(item)
        HomeSwipeAction.OPEN -> appActions.onOpenApp(item)
        HomeSwipeAction.REINSTALL -> appActions.onReinstallMultiple(listOf(item))
        HomeSwipeAction.SOURCES -> patchSourcesFor = setOf(item.packageName)
        HomeSwipeAction.HIDE -> pendingHideItem = item
        HomeSwipeAction.DELETE -> pendingDeleteItems = listOf(item)
        HomeSwipeAction.SWITCH_PAGE, HomeSwipeAction.NONE -> Unit
    }
}

/**
 * Single dynamic app card, swiped each way for the actions of [swipes]. Null [swipes] keep it in
 * place, as while the list is reordered.
 *
 * On first appearance plays a one-time nudge hint animation.
 */
@Composable
internal fun DynamicAppCard(
    modifier: Modifier = Modifier,
    item: HomeAppItem,
    onAppClick: () -> Unit,
    swipes: HomeSwipes? = null,
    onSwipe: (HomeSwipeAction) -> Unit = {},
    showGestureHint: Boolean = false,
    onGestureHintShown: () -> Unit = {},
    onUpdate: (() -> Unit)? = null,
    isSelected: Boolean = false,
    isMultiSelectMode: Boolean = false,
    onLongPress: () -> Unit = {},
    dragHandleModifier: Modifier? = null,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null
) {
    val density = LocalDensity.current
    val view = LocalView.current
    val offsetX = remember { Animatable(0f) }

    @Composable
    fun sideOf(action: HomeSwipeAction?): SwipeSide = action?.side(
        packageName = item.packageName,
        onTrigger = { onSwipe(action) }.takeIf { swipes?.isAvailable(action, item) == true }
    ) ?: SwipeSide.Still

    val start = sideOf(swipes?.towardStart)
    val end = sideOf(swipes?.towardEnd)

    // Hint animation: nudge toward the end then the start, once (only first card)
    LaunchedEffect(showGestureHint) {
        if (!showGestureHint) {
            offsetX.snapTo(0f)
            return@LaunchedEffect
        }
        delay(800.milliseconds)
        val distance = with(density) { 72.dp.toPx() }
        if (end is SwipeAction) {
            offsetX.nudge(distance)
            delay(250.milliseconds)
        }
        if (start is SwipeAction) offsetX.nudge(-distance)
        onGestureHintShown()
    }

    val selectLabel = stringResource(R.string.accessibility_select_app)
    val moveUpLabel = stringResource(R.string.accessibility_move_up)
    val moveDownLabel = stringResource(R.string.accessibility_move_down)

    SwipeableCardContainer(
        modifier = modifier,
        start = start,
        end = end,
        enabled = swipes != null && !isMultiSelectMode,
        offsetX = offsetX,
        accessibilityActions = buildList {
            // A long press is the only way into multi-select, and a gesture on its own is
            // nothing a screen reader can announce. In multi-select the card's own click
            // already toggles it, so the action would be a duplicate
            if (!isMultiSelectMode) {
                add(CustomAccessibilityAction(selectLabel) { onLongPress(); true })
            }
            if (onMoveUp != null) {
                add(CustomAccessibilityAction(moveUpLabel) { onMoveUp(); true })
            }
            if (onMoveDown != null) {
                add(CustomAccessibilityAction(moveDownLabel) { onMoveDown(); true })
            }
        }
    ) {
        SelectableCard(
            isSelected = isSelected,
            isSelectionMode = isMultiSelectMode
        ) {
            HomeAppCard(
                item = item,
                onClick = onAppClick,
                onUpdate = onUpdate,
                // The drag handle takes the end of the card over while reordering
                selected = isSelected.takeIf { isMultiSelectMode && dragHandleModifier == null },
                onLongClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    onLongPress()
                },
                dragHandleModifier = dragHandleModifier
            )
        }
    }
}

/** How far a search result that is not on the home screen is faded, to tell it from one that is. */
internal const val OFF_HOME_CARD_ALPHA = 0.6f

/**
 * App card for hidden apps shown in search results. Swiped the same whatever the home cards are
 * set to, as bringing it back is what such a card is for:
 * - Swipe toward the start → unhide
 * - Swipe toward the end   → patches dialog
 *
 * Rendered at reduced opacity to signal the hidden state.
 */
@Composable
internal fun HiddenSearchAppCard(
    modifier: Modifier = Modifier,
    item: HomeAppItem,
    onUnhide: () -> Unit,
    onAppClick: () -> Unit,
    onShowPatches: () -> Unit,
    onUpdate: (() -> Unit)? = null
) {
    SwipeableCardContainer(
        start = SwipeAction(unhideSwipeConfig(), onUnhide),
        end = HomeSwipeAction.PATCHES.side(item.packageName, onShowPatches),
        modifier = modifier.graphicsLayer { alpha = OFF_HOME_CARD_ALPHA }
    ) {
        HomeAppCard(
            item = item,
            onClick = onAppClick,
            onUpdate = onUpdate
        )
    }
}
