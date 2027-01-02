/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.appearance

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.domain.manager.HomeSwipeAction
import app.morphe.manager.ui.screen.home.icon
import app.morphe.manager.ui.screen.home.side
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.ThemeSettingsViewModel
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Swipe
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import org.koin.androidx.compose.koinViewModel
import kotlin.time.Duration.Companion.milliseconds

/** Settings row naming what a swipe does each way, opening [CardSwipesScreen]. */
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
 * top slides aside to show it. The card can be swiped as well: its actions run nothing, and a swipe
 * past the threshold turns to the actions of its direction.
 */
@Composable
fun CardSwipesScreen(onBack: () -> Unit, viewModel: ThemeSettingsViewModel = koinViewModel()) {
    val towardStart by viewModel.prefs.swipeTowardStart.getAsState()
    val towardEnd by viewModel.prefs.swipeTowardEnd.getAsState()
    var editsStart by rememberSaveable { mutableStateOf(true) }
    val edited by remember { derivedStateOf { if (editsStart) towardStart else towardEnd } }

    val previewApp = rememberPreviewApp()
    val previewPackage = previewApp?.packageName.orEmpty()
    val offsetX = remember { Animatable(0f) }
    val threshold = with(LocalDensity.current) { SwipeActionThreshold.toPx() }
    LaunchedEffect(threshold) {
        snapshotFlow { editsStart to edited }.drop(1).collectLatest { [start, action] ->
            if (action.uncovers) {
                offsetX.nudge(if (start) -threshold else threshold, hold = 350.milliseconds)
            } else {
                offsetX.animateTo(0f)
            }
        }
    }

    PreviewScaffold(
        title = stringResource(R.string.settings_appearance_swipes),
        onBack = onBack,
        preview = {
            Column(verticalArrangement = Arrangement.spacedBy(Defaults.SpaceMedium)) {
                SwipeableCardContainer(
                    start = towardStart.side(previewPackage) { editsStart = true },
                    end = towardEnd.side(previewPackage) { editsStart = false },
                    offsetX = offsetX
                ) {
                    DisplayOnly {
                        PreviewAppCard(previewApp)
                    }
                }
                SwipeDirections(
                    towardStart = towardStart,
                    towardEnd = towardEnd,
                    editsStart = editsStart,
                    onEdit = { editsStart = it }
                )
            }
        }
    ) {
        SettingsGroup {
            HomeSwipeAction.entries.forEach { action ->
                RadioSelectionCard(
                    selected = action == edited,
                    onSelect = {
                        if (editsStart) viewModel.setSwipeTowardStart(action) else viewModel.setSwipeTowardEnd(action)
                    }
                ) {
                    IconTextRow(
                        modifier = Modifier.weight(1f),
                        leadingContent = { ThemedIcon(icon = action.icon) },
                        title = stringResource(action.labelRes),
                        description = stringResource(action.descriptionRes)
                    )
                }
            }
        }
    }
}

/** Both directions side by side, each naming what it does, the picked one being set up below. */
@Composable
private fun SwipeDirections(
    towardStart: HomeSwipeAction,
    towardEnd: HomeSwipeAction,
    editsStart: Boolean,
    onEdit: (start: Boolean) -> Unit
) {
    // The group is mirrored in RTL along with the directions, so each stands on the side it is swiped to
    val rtl = isRtl()
    OptionGroup(items = listOf(true, false)) { start, shape, source, itemModifier ->
        val action = if (start) towardStart else towardEnd
        SelectionTile(
            selected = editsStart == start,
            onClick = { onEdit(start) },
            minHeight = 60.dp,
            modifier = itemModifier,
            shape = shape,
            interactionSource = source
        ) {
            IconTextRow(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = Defaults.SpaceLarge, vertical = Defaults.SpaceSmall),
                leadingContent = { ThemedIcon(icon = action.icon) },
                title = stringResource(
                    if (start != rtl) R.string.settings_appearance_swipes_left
                    else R.string.settings_appearance_swipes_right
                ),
                description = stringResource(action.labelRes),
                titleColor = LocalContentColor.current,
                descriptionColor = LocalContentColor.current
            )
        }
    }
}

/** Whether a swipe for the action slides the card, rather than leaving it in place. */
private val HomeSwipeAction.uncovers: Boolean
    get() = this != HomeSwipeAction.NONE && this != HomeSwipeAction.SWITCH_PAGE
