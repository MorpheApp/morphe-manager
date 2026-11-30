/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/data/room/selection/SelectionDao.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.data.room.selection

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.MapColumn
import androidx.room.Query
import androidx.room.Transaction
import app.morphe.manager.data.room.bundles.LIVE_BUNDLE_UIDS
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Dao
abstract class SelectionDao {
    /** Get all selections for a package grouped by bundle. */
    @Query(
        "SELECT patch_bundle, patch_name FROM selected_patches" +
                " WHERE package_name = :packageName AND patch_bundle IN $LIVE_BUNDLE_UIDS"
    )
    abstract suspend fun getAllSelectionsForPackage(packageName: String): Map<@MapColumn("patch_bundle") Int, List<@MapColumn(
        "patch_name"
    ) String>>

    /**
     * Get summary of selections per package and bundle.
     * Returns: Map<PackageName, Map<BundleUid, PatchCount>>.
     */
    @Query(
        "SELECT package_name, patch_bundle, COUNT(*) AS patch_count FROM selected_patches" +
                " WHERE patch_bundle IN $LIVE_BUNDLE_UIDS" +
                " GROUP BY package_name, patch_bundle"
    )
    abstract fun getSelectionsSummaryRawFlow(): Flow<List<SelectionSummaryItem>>

    fun getSelectionsSummaryFlow(): Flow<Map<String, Map<Int, Int>>> {
        return getSelectionsSummaryRawFlow().map { raw ->
            raw.groupBy { it.packageName }
                .mapValues { (_, items) ->
                    items.associate { it.patchBundle to it.patchCount }
                }
        }
    }

    /** Export selection for a specific bundle. */
    @Query("SELECT package_name, patch_name FROM selected_patches WHERE patch_bundle = :bundleUid")
    abstract suspend fun exportSelection(bundleUid: Int): Map<@MapColumn("package_name") String, List<@MapColumn(
        "patch_name"
    ) String>>

    /** Export selection for a specific package and bundle. */
    @Query("SELECT patch_name FROM selected_patches WHERE package_name = :packageName AND patch_bundle = :bundleUid")
    abstract suspend fun exportSelectionForPackageAndBundle(packageName: String, bundleUid: Int): List<String>

    @Query("SELECT DISTINCT patch_bundle FROM selected_patches WHERE patch_bundle IN $LIVE_BUNDLE_UIDS")
    abstract suspend fun getAllBundleUids(): List<Int>

    @Query("DELETE FROM selected_patches WHERE patch_bundle = :uid")
    abstract suspend fun resetForPatchBundle(uid: Int)

    @Query("DELETE FROM selected_patches WHERE package_name = :packageName")
    abstract suspend fun resetForPackage(packageName: String)

    @Query("DELETE FROM selected_patches WHERE package_name = :packageName AND patch_bundle = :bundleUid")
    abstract suspend fun resetForPackageAndBundle(packageName: String, bundleUid: Int)

    @Query("DELETE FROM selected_patches")
    abstract suspend fun reset()

    @Insert
    protected abstract suspend fun insertSelected(patches: List<SelectedPatch>)

    /** Replaces what [packageName] takes from each bundle in [selections]. One given no patches is cleared. */
    @Transaction
    open suspend fun replaceSelections(packageName: String, selections: Map<Int, Set<String>>) {
        selections.forEach { (bundleUid, patches) ->
            resetForPackageAndBundle(packageName, bundleUid)
            insertSelected(patches.map { SelectedPatch(bundleUid, packageName, it) })
        }
    }

    /** Replaces what every app takes from [bundleUid] with [selections], keyed by package. */
    @Transaction
    open suspend fun replaceForBundle(bundleUid: Int, selections: Map<String, Collection<String>>) {
        resetForPatchBundle(bundleUid)
        insertSelected(selections.flatMap { (packageName, patches) ->
            patches.distinct().map { SelectedPatch(bundleUid, packageName, it) }
        })
    }

    // Seen patches (full bundle snapshot at patch time)
    @Query("SELECT patch_name FROM seen_patches WHERE patch_bundle = :bundleUid AND package_name = :packageName")
    abstract suspend fun getSeenPatches(packageName: String, bundleUid: Int): List<String>

    @Query("DELETE FROM seen_patches WHERE patch_bundle = :bundleUid AND package_name = :packageName")
    protected abstract suspend fun clearSeenPatches(packageName: String, bundleUid: Int)

    @Insert
    protected abstract suspend fun insertSeenPatches(patches: List<SeenPatch>)

    @Transaction
    open suspend fun updateSeenPatches(packageName: String, bundleUid: Int, patchNames: Set<String>) {
        clearSeenPatches(packageName, bundleUid)
        insertSeenPatches(patchNames.map { SeenPatch(bundleUid, packageName, it) })
    }

}

/** Data class for selection summary query result. */
data class SelectionSummaryItem(
    @ColumnInfo(name = "package_name") val packageName: String,
    @ColumnInfo(name = "patch_bundle") val patchBundle: Int,
    @ColumnInfo(name = "patch_count") val patchCount: Int
)
