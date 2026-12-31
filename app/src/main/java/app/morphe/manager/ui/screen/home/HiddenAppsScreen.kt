/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.domain.manager.HomeSwipeAction
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.ui.model.HomeAppItem
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.HomeApps
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Visibility
import org.koin.compose.koinInject

/**
 * The apps hidden from the home screen, to bring back one at a time, picked together or all at once.
 *
 * A tap or a swipe toward the start brings an app back, a swipe toward the end opens its patches.
 * A long press starts a selection, which puts the swipes on hold.
 */
@Composable
fun HiddenAppsScreen(
    homeApps: HomeApps,
    onOpenPatches: (HomeAppItem) -> Unit,
    onBack: () -> Unit
) {
    val messages = koinInject<UserMessages>()
    val homeAppState by homeApps.homeAppState.collectAsStateWithLifecycle()
    val items = homeAppState?.hidden.orEmpty()

    // The apps bringing back several at once is asked about for
    var pendingUnhide by remember { mutableStateOf<List<HomeAppItem>?>(null) }
    var isSelecting by remember { mutableStateOf(false) }
    val selection = rememberSelectionState<String>()
    fun endSelection() {
        selection.clear()
        isSelecting = false
    }
    LaunchedEffect(items) {
        val ids = items.mapTo(HashSet()) { it.id }
        selection.retain { it in ids }
        if (selection.isEmpty) isSelecting = false
    }

    PageScaffold(
        header = {
            PageHeader(
                title = stringResource(R.string.home_app_hidden_apps_title),
                subtitle = pluralStringResource(R.plurals.home_category_app_count, items.size, items.size.toString()),
                subtitleLoading = homeAppState == null,
                onBack = onBack
            ) {
                // Gives way to the selection bar, which brings back whatever part of the list is picked
                AnimatedVisibility(
                    visible = items.isNotEmpty() && !isSelecting,
                    enter = Animations.headerActionEnter,
                    exit = Animations.headerActionExit
                ) {
                    TitleAction(
                        icon = MaterialSymbols.Rounded.Visibility,
                        contentDescription = stringResource(R.string.show_all),
                        onClick = { pendingUnhide = items },
                        style = TitleActionStyle.Neutral
                    )
                }
            }
        },
        bottomBar = if (isSelecting) {
            {
                DockedPanel(visible = true, onBack = ::endSelection) {
                    SelectionActionBar(
                        selectedCount = selection.size,
                        totalCount = items.size,
                        onSelectAll = { selection.setAll(items.map { it.id }) },
                        onDeselectAll = { selection.clear() },
                        actions = listOf(
                            SelectionAction(
                                icon = MaterialSymbols.Rounded.Visibility,
                                label = stringResource(R.string.unhide),
                                onClick = { pendingUnhide = items.filter { selection.contains(it.id) } },
                                tone = ActionTone.Tertiary
                            )
                        ),
                        onCancel = ::endSelection
                    )
                }
            }
        } else null
    ) {
        PageBody(loading = homeAppState == null) {
            PageLazyList(verticalArrangement = Arrangement.spacedBy(CardSpacing)) {
                if (items.isEmpty()) {
                    item(key = "empty_state") {
                        EmptyState(
                            message = stringResource(R.string.home_app_no_hidden),
                            icon = MaterialSymbols.Rounded.Visibility,
                            modifier = Modifier.animateItem()
                        )
                    }
                }

                items(items = items, key = { it.id }) { item ->
                    HiddenAppCard(
                        item = item,
                        selected = selection.contains(item.id).takeIf { isSelecting },
                        onToggleSelection = {
                            isSelecting = true
                            selection.toggle(item.id)
                        },
                        onUnhide = unhideReporting(item, homeApps::unhideApp),
                        onOpenPatches = { onOpenPatches(item) },
                        modifier = Modifier.animatedListItem(this)
                    )
                }
            }
        }
    }

    DialogHost(target = pendingUnhide) { apps ->
        ConfirmDialog(
            title = pluralStringResource(R.plurals.home_apps_unhide_title, apps.size, apps.size.toString()),
            message = stringResource(R.string.home_apps_unhide_message),
            primaryText = stringResource(R.string.unhide),
            isPrimaryDestructive = false,
            onConfirm = messages.confirming(appsShownMessage(apps)) {
                pendingUnhide = null
                apps.forEach { homeApps.unhideApp(it.id) }
                endSelection()
            },
            onDismiss = { pendingUnhide = null },
            items = apps.map { ConfirmItem(MaterialSymbols.Rounded.Visibility, it.displayName) }
        )
    }
}

/** One hidden app. [selected] says whether it is picked, null outside a selection. */
@Composable
private fun HiddenAppCard(
    item: HomeAppItem,
    selected: Boolean?,
    onToggleSelection: () -> Unit,
    onUnhide: () -> Unit,
    onOpenPatches: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isSelecting = selected != null
    SelectableCard(
        modifier = modifier,
        isSelected = selected == true,
        isSelectionMode = isSelecting
    ) {
        SwipeableCardContainer(
            start = SwipeAction(unhideSwipeConfig(), onUnhide),
            end = HomeSwipeAction.PATCHES.side(item.packageName, onOpenPatches),
            enabled = !isSelecting
        ) {
            AppCardLayout(
                gradientColors = item.gradientColors,
                onClick = if (isSelecting) onToggleSelection else onUnhide,
                onLongClick = onToggleSelection,
                selected = selected,
                modifier = Modifier.fillMaxWidth()
            ) {
                AppCardContent(
                    packageName = item.id,
                    storePackageName = item.packageName,
                    packageInfo = item.packageInfo,
                    displayName = item.displayName,
                    subtitle = if (isSelecting) null
                    else AppCardLine(stringResource(R.string.home_app_hidden_apps_hint))
                )
            }
        }
    }
}
