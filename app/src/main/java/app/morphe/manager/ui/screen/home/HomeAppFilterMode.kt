/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.annotation.StringRes
import app.morphe.manager.R
import app.morphe.manager.domain.manager.SortModeSpec
import app.morphe.manager.ui.model.HomeAppItem
import app.morphe.manager.util.enumByNameOrNull

enum class HomeAppFilterMode(
    @param:StringRes override val labelRes: Int
) : SortModeSpec {
    ALL(R.string.home_app_filter_all),
    PATCHED(R.string.patched),
    NOT_PATCHED(R.string.home_app_filter_not_patched),
    INSTALLED(R.string.installed),
    INSTALLED_NOT_PATCHED(R.string.home_app_filter_installed_not_patched),
    UNINSTALLED(R.string.uninstalled),
    CLONES(R.string.home_app_filter_clones);

    val isActive: Boolean get() = this != ALL

    fun matches(item: HomeAppItem): Boolean = when (this) {
        ALL -> true
        PATCHED -> item.installedApp != null
        NOT_PATCHED -> item.installedApp == null
        INSTALLED -> item.isInstalledOnDevice && !item.isDeleted
        // An install with no record is the app as it came, not a build of Morphe's
        INSTALLED_NOT_PATCHED -> item.installedApp == null && item.isInstalledOnDevice
        UNINSTALLED -> item.installedApp != null && (!item.isInstalledOnDevice || item.isDeleted)
        CLONES -> item.isClone
    }

    companion object {
        /** Parse a persisted enum name; unknown or missing values fall back to [ALL]. */
        fun fromPreference(value: String?): HomeAppFilterMode =
            enumByNameOrNull(value) ?: ALL
    }
}
