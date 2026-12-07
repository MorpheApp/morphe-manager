/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import app.morphe.manager.domain.bundles.AppPatchUpdate
import app.morphe.manager.domain.bundles.AppVersionStatus

/**
 * What the information of an installed app offers to do about the install, against what its
 * sources have for it now, see [installOffers].
 */
data class InstallOffers(
    /** The newer app version the sources support, offered to an install that is what its record says. */
    val versionBehind: AppVersionStatus?,
    /** The install having run past everything the sources cover. */
    val versionAhead: AppVersionStatus?,
    /** The patch updates waiting for the install, null where none are or it is not one to update. */
    val patchUpdates: List<AppPatchUpdate>?,
    private val needsPatching: Boolean
) {
    /** Both reasons to rebuild are answered by one banner, which then carries the patch button. */
    val showsRebuildBanner: Boolean get() = patchUpdates != null || versionBehind != null

    /**
     * Every banner about the install itself, a deleted or unpatched app as much as one to
     * rebuild, carries the patch button the actions under it would otherwise repeat.
     */
    val bannerOffersPatch: Boolean get() = showsRebuildBanner || needsPatching
}

/**
 * The [InstallOffers] of an install that stands at [versionStatus] with [pendingUpdates] waiting
 * for it. What the install itself is in speaks louder than what is pending for it, so a record
 * that is deleted, unpatched or unknown is described by that rather than by the work waiting on it.
 */
fun installOffers(
    versionStatus: AppVersionStatus?,
    pendingUpdates: List<AppPatchUpdate>?,
    isDeleted: Boolean,
    isNotPatched: Boolean,
    isUnknown: Boolean
): InstallOffers {
    val isSettled = !isDeleted && !isNotPatched && !isUnknown
    return InstallOffers(
        versionBehind = versionStatus?.takeIf { it.isBehind && isSettled },
        // An install past everything the sources cover is regularly one the app updated itself out
        // from under, which is the record the unpatched banner is already about
        versionAhead = versionStatus?.takeIf { !it.isBehind && !isDeleted },
        patchUpdates = pendingUpdates?.takeIf { isSettled },
        needsPatching = isDeleted || isNotPatched
    )
}
