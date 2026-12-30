/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.domain.manager.HomeSwipeAction
import app.morphe.manager.ui.model.HomeSwipes
import app.morphe.manager.ui.screen.shared.ConfirmDialog
import app.morphe.manager.ui.screen.shared.DialogHost
import app.morphe.manager.ui.screen.shared.GlassPlaceholderIcon
import app.morphe.manager.ui.screen.shared.SwipeSide
import app.morphe.manager.ui.screen.shared.SwipeableCardContainer
import app.morphe.manager.ui.screen.shared.settingsPath
import app.morphe.manager.ui.theme.AppCardColorDefaults
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/**
 * [MoreAppsCard] closing the list.
 *
 * @param visible Whether the card is turned on and the list shows every app as it is, since the
 *   card belongs under the whole list rather than under a search, a filter or a selection.
 */
internal fun LazyListScope.moreAppsCard(
    visible: Boolean,
    swipes: HomeSwipes,
    onOpen: () -> Unit,
    onHide: () -> Unit,
    keyPrefix: String = ""
) {
    if (!visible) return

    item(key = "${keyPrefix}more_apps") {
        MoreAppsCard(
            swipes = swipes,
            onOpen = onOpen,
            onHide = onHide,
            modifier = Modifier.animateItem()
        )
    }
}

/**
 * Card after the apps that leads to the community patches, where the apps no added source brings
 * are found. Drawn as an app card with a glyph in place of an icon, so it reads as one more way to
 * the list's apps rather than one of them.
 *
 * Swiped the way app cards are hidden, or long pressed, it asks to be hidden, which the home screen
 * settings undo. No other action of [swipes] applies, as there is nothing to patch on it.
 */
@Composable
private fun MoreAppsCard(
    swipes: HomeSwipes,
    onOpen: () -> Unit,
    onHide: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showHideDialog by remember { mutableStateOf(false) }
    val hideLabel = stringResource(R.string.hide)

    @Composable
    fun sideOf(action: HomeSwipeAction): SwipeSide = when (action) {
        HomeSwipeAction.HIDE, HomeSwipeAction.SWITCH_PAGE -> action.side(packageName = "") { showHideDialog = true }
        else -> SwipeSide.Still
    }

    val gradientColors = AppCardColorDefaults.defaultGradientColors

    SwipeableCardContainer(
        start = sideOf(swipes.towardStart),
        end = sideOf(swipes.towardEnd),
        modifier = modifier
    ) {
        // A long press stands in for the swipe where there is none, on a remote
        AppCardLayout(
            gradientColors = gradientColors,
            onClick = onOpen,
            onLongClick = { showHideDialog = true },
            onLongClickLabel = hideLabel
        ) {
            AppCardContent(
                displayName = stringResource(R.string.home_more_apps_title),
                subtitle = AppCardLine(stringResource(R.string.sources_dialog_community))
            ) {
                GlassPlaceholderIcon(
                    gradientColors = placeholderColors,
                    modifier = Modifier.fillMaxSize()
                ) {
                    Icon(
                        imageVector = MaterialSymbols.Rounded.Add,
                        contentDescription = null,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
        }
    }

    DialogHost(visible = showHideDialog) {
        ConfirmDialog(
            title = stringResource(R.string.home_more_apps_hide_title),
            message = stringResource(
                R.string.home_more_apps_hide_message,
                settingsPath(R.string.appearance, R.string.settings_appearance_home_screen)
            ),
            primaryText = hideLabel,
            isPrimaryDestructive = false,
            onConfirm = {
                showHideDialog = false
                onHide()
            },
            onDismiss = { showHideDialog = false }
        )
    }
}
