/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.manager

import androidx.annotation.StringRes
import app.morphe.manager.R
import kotlinx.serialization.Serializable

/** What swiping an app card on the home screen does, picked for each direction on its own. */
@Serializable
enum class HomeSwipeAction(@param:StringRes val labelRes: Int, @param:StringRes val descriptionRes: Int) {
    PATCHES(R.string.patches, R.string.home_swipe_patches_description),
    WHATS_NEW(R.string.whats_new, R.string.home_swipe_whats_new_description),
    PATCH(R.string.patch, R.string.home_swipe_patch_description),
    QUEUE(R.string.batch_queue_add_action, R.string.home_swipe_queue_description),
    OPEN(R.string.open, R.string.home_swipe_open_description),
    REINSTALL(R.string.reinstall, R.string.home_swipe_reinstall_description),
    SOURCES(R.string.sources_management_title, R.string.home_swipe_sources_description),
    HIDE(R.string.hide, R.string.home_swipe_hide_description),
    DELETE(R.string.delete, R.string.home_swipe_delete_description),

    /** Leaves the swipe to the main screen, whose pages it turns. */
    SWITCH_PAGE(R.string.home_swipe_switch_page, R.string.home_swipe_switch_page_description),
    NONE(R.string.home_swipe_none, R.string.home_swipe_none_description)
}
