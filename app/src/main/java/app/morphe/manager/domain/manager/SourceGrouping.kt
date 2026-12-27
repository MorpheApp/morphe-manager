/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.manager

import androidx.annotation.StringRes
import app.morphe.manager.R

/** How the sources page groups the sources: not at all, or by the user's own [SourceCategoryStore]. */
enum class SourceGrouping(
    @param:StringRes override val labelRes: Int
) : SortModeSpec {
    NONE(R.string.home_app_grouping_none),
    CATEGORIES(R.string.home_app_grouping_categories)
}
