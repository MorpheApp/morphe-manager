/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import kotlinx.serialization.Serializable

/** Patches and options saved for an app, by where they are kept. */
@Serializable
sealed interface SavedSelection {
    val packageName: String

    /** The app as the list this was picked from names it. */
    val appName: String

    /** The app's selection from the source [bundleUid]. */
    @Serializable
    data class Source(
        override val packageName: String,
        override val appName: String,
        val bundleUid: Int
    ) : SavedSelection

    /** One of the sets kept for the app, called [name]. */
    @Serializable
    data class Set(
        override val packageName: String,
        override val appName: String,
        val uid: Int,
        val name: String
    ) : SavedSelection
}
