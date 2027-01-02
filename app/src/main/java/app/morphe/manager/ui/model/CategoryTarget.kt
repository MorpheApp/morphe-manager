/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

/** Where the items picked in a list are moved to. */
sealed interface CategoryTarget {
    /** The category [id], or out of any where that is null. */
    data class Existing(val id: String?) : CategoryTarget

    /** A category made for them, called [name]. */
    data class New(val name: String) : CategoryTarget
}
