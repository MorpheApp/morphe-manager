/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import androidx.compose.runtime.Immutable

/**
 * What a home screen card says about its app. A card has room for one line of it, so an app is
 * described by the state that matters most, see [HomeAppItem.status], and its dialog tells the rest.
 */
@Immutable
sealed interface HomeAppStatus {
    /** The newer version or patches the card offers to rebuild the app for, null for none. */
    val rebuild: HomeAppStatus? get() = null

    val offersRebuild: Boolean get() = rebuild != null

    /** The install has not been checked against the record yet. */
    data object Pending : HomeAppStatus

    /** A build without the patches went in over the one Morphe made. */
    data object UnpatchedInstall : HomeAppStatus

    /** The build is gone from the device, with its record kept. */
    data object Uninstalled : HomeAppStatus

    /** The install could not be checked against the record. */
    data object Unverified : HomeAppStatus

    /** The patch is mounted, but hidden from the app, which opens unpatched. A [rebuild] is still offered. */
    data class HiddenMount(override val rebuild: HomeAppStatus?) : HomeAppStatus

    /** The sources support a newer [version] of the app, which takes a newer APK. */
    data class NewerVersion(val version: String) : HomeAppStatus {
        override val rebuild: HomeAppStatus get() = this
    }

    /** Newer patches for the version installed, which the APK already there can take. */
    data object NewerPatches : HomeAppStatus {
        override val rebuild: HomeAppStatus get() = this
    }

    /** Patched and up to date, at [version], empty where neither the device nor the record knows it. */
    data class Patched(val version: String) : HomeAppStatus

    /** Morphe has no build of the app yet. */
    data object NotPatchedYet : HomeAppStatus
}
