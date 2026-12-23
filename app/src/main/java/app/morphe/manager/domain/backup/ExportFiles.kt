/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/ui/viewmodel/ImportExportViewModel.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.domain.backup

import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.domain.repository.SelectionSetRepository
import app.morphe.manager.util.*
import kotlinx.serialization.Serializable

/** The settings of the manager as a backup carries them, with the selections kept beside them. */
@Serializable
data class ManagerSettingsExportFile(
    val version: Int = 1,
    val settings: PreferencesManager.SettingsSnapshot,
    // Null in backups written before selections could travel with the settings, and in any that
    // leave them out
    val selections: AllSelectionsExportFile? = null
)

/**
 * Export file format for patch selections and options.
 * This format stores selections (which patches are enabled) and their options (patch configuration).
 */
@Serializable
data class PatchBundleDataExportFile(
    val version: Int = 1,
    val bundleUid: Int,
    val bundleName: String? = null,
    // Normalized endpoint URL - used to remap bundleUid when importing on a different device
    val bundleSource: String? = null,
    val exportDate: String,
    // Map<PackageName, List<PatchName>>
    val selections: Map<String, List<String>>,
    // Map<PackageName, Map<PatchName, Map<OptionKey, OptionValue>>>
    // Deliberately without a default: the field has always been written out, and giving it one
    // would drop it from the file for versions that still require it
    val options: Map<String, Map<String, Map<String, String>>>?,
    // Apps kept from this source. Null in backups written before an app could be, which reads the
    // same as a backup where no app was
    val mutedPackages: List<String>? = null,
    // Apps the source has listed so far, present only when it leaves new apps out. Null in backups
    // written before a source could, which reads as a source that brings them
    val knownApps: List<String>? = null
)

/**
 * Export file format for all selections across all bundles.
 * Wraps a list of [PatchBundleDataExportFile] entries - one per bundle.
 */
@Serializable
data class AllSelectionsExportFile(
    val version: Int = 1,
    val exportDate: String,
    val bundles: List<PatchBundleDataExportFile>,
    // Null in backups written before sets could be kept, which leaves the sets on the device alone
    val sets: List<SelectionSetExportFile>? = null
)

/** A set kept for one app, see [SelectionSetRepository], as a backup carries it. */
@Serializable
data class SelectionSetExportFile(
    val packageName: String,
    val name: String,
    val sources: List<SelectionSetSourceExport>
)

/** What a [SelectionSetExportFile] holds of one source. */
@Serializable
data class SelectionSetSourceExport(
    val bundleUid: Int,
    // Normalized endpoint URL, which the source is found by on another device, as with the
    // bundleSource of a PatchBundleDataExportFile
    val bundleSource: String? = null,
    val patches: List<String>,
    // Map<PatchName, Map<OptionKey, OptionValue>>
    val options: Map<String, Map<String, String>>? = null
)

/**
 * Serializable snapshot of remote patch bundle, used for export/import
 * as part of the manager settings file [ManagerSettingsExportFile].
 */
@Serializable
data class BundleSnapshot(
    val name: String,
    val displayName: String? = null,
    val source: String,
    // Every remote source updates on its own, so this is ignored on import. Still written, as
    // older manager versions require it to read the file
    val autoUpdate: Boolean,
    val enabled: Boolean = true,
    val sortOrder: Int,
    val createdAt: Long? = null,
    val updatedAt: Long? = null,
    // Prerelease toggle. Null in backups written before per-source toggles were exported
    val prerelease: Boolean? = null,
    // Experimental versions toggle. Null in backups written before per-source toggles were exported
    val experimentalVersions: Boolean? = null
)
