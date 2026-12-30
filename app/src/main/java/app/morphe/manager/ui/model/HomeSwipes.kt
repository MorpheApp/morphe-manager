/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import androidx.compose.runtime.Immutable
import app.morphe.manager.domain.manager.HomeSwipeAction

/**
 * What swiping an app card does each way.
 *
 * @param towardStart Action of a swipe toward the start edge, a swipe left in left-to-right layouts.
 * @param withChangelog Current package names of the installs "What's new" has notes for.
 */
@Immutable
data class HomeSwipes(
    val towardStart: HomeSwipeAction,
    val towardEnd: HomeSwipeAction,
    val withChangelog: Set<String> = emptySet()
) {
    /** Whether [action] has anything to do for [item] as it stands. */
    fun isAvailable(action: HomeSwipeAction, item: HomeAppItem): Boolean = when (action) {
        HomeSwipeAction.PATCHES,
        HomeSwipeAction.PATCH,
        HomeSwipeAction.QUEUE,
        HomeSwipeAction.SOURCES,
        HomeSwipeAction.HIDE -> true
        HomeSwipeAction.WHATS_NEW -> item.installedApp?.currentPackageName in withChangelog
        HomeSwipeAction.OPEN -> item.isInstalledOnDevice
        HomeSwipeAction.REINSTALL -> item.canReinstall
        HomeSwipeAction.DELETE -> item.installedApp != null
        HomeSwipeAction.SWITCH_PAGE,
        HomeSwipeAction.NONE -> false
    }
}
