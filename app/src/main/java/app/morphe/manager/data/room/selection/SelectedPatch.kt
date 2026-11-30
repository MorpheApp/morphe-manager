/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/data/room/selection/SelectedPatch.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.data.room.selection

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import app.morphe.manager.data.room.bundles.PatchBundleEntity

/**
 * One patch the saved selection of an app takes from one source. A source with no rows for an app
 * has nothing saved for it.
 */
@Entity(
    tableName = "selected_patches",
    primaryKeys = ["patch_bundle", "package_name", "patch_name"],
    foreignKeys = [ForeignKey(
        PatchBundleEntity::class,
        parentColumns = ["uid"],
        childColumns = ["patch_bundle"],
        onDelete = ForeignKey.CASCADE
    )]
)
data class SelectedPatch(
    @ColumnInfo(name = "patch_bundle") val patchBundle: Int,
    @ColumnInfo(name = "package_name") val packageName: String,
    @ColumnInfo(name = "patch_name") val patchName: String
)
