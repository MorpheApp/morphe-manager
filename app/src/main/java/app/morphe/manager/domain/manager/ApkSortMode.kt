/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.manager

import androidx.annotation.StringRes
import app.morphe.manager.R

/** Order of the saved APK lists. Entries of the same size keep to the order of their names. */
enum class ApkSortMode(@param:StringRes override val labelRes: Int) : SortModeSpec {
    NAME(R.string.list_sort_name_asc),
    SIZE_DESC(R.string.file_picker_sort_size_desc),
    SIZE_ASC(R.string.file_picker_sort_size_asc)
}
