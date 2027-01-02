/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

/** Which of the people behind Morphe a list of them holds. */
enum class PeopleList {
    /** Everyone who committed to the project, for a period to pick. */
    CONTRIBUTORS,

    /** Everyone who backs it with a donation. */
    SUPPORTERS
}
