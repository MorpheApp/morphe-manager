/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import android.content.res.Resources
import app.morphe.manager.R
import app.morphe.manager.data.room.apps.installed.InstalledApp
import app.morphe.manager.data.room.apps.installed.SelectionPayload
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.domain.repository.PatchBundleRepository.Companion.DEFAULT_SOURCE_UID
import app.morphe.manager.domain.selection.appliedPatches

/** How a bundle that patched an app is named and versioned in its information. */
data class AppliedBundleAttribution(
    val title: String,
    val version: String?
)

/**
 * Every bundle this app was patched from by the uid of its source, in the order of their titles.
 *
 * @param sources The sources as they are, null until they are read, which leaves what patching recorded.
 */
fun InstalledApp.appliedBundles(
    sources: PatchBundleRepository.SourcesSnapshot?,
    resources: Resources
): List<Pair<Int, AppliedBundleAttribution>> = appliedPatches.keys.map { uid ->
    val info = sources?.info?.get(uid)
    uid to resolveAppliedBundleAttribution(
        sourceTitle = sources?.sources?.find { it.uid == uid }?.displayTitle,
        bundleName = info?.name,
        bundleVersion = info?.version,
        recorded = selectionPayload?.bundles?.find { it.bundleUid == uid },
        fallbackTitle = resources.getString(
            if (uid == DEFAULT_SOURCE_UID) {
                R.string.home_app_info_patches_name_default
            } else {
                R.string.home_app_info_patches_source_removed
            }
        )
    )
}.sortedBy { [_, bundle] -> bundle.title }

/**
 * Describes the bundle from the live source first, then from what patching recorded.
 * An internal uid is never part of the answer, so a deleted source reads as one.
 */
fun resolveAppliedBundleAttribution(
    sourceTitle: String?,
    bundleName: String?,
    bundleVersion: String?,
    recorded: SelectionPayload.BundleSelection?,
    fallbackTitle: String
): AppliedBundleAttribution = AppliedBundleAttribution(
    title = sourceTitle?.takeUnless { it.isBlank() }
        ?: bundleName?.takeUnless { it.isBlank() }
        ?: recorded?.bundleName?.takeUnless { it.isBlank() }
        ?: fallbackTitle,
    version = recorded?.bundleVersion?.takeUnless { it.isBlank() }
        ?: bundleVersion?.takeUnless { it.isBlank() }
)
