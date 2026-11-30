/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/data/room/options/OptionDao.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.data.room.options

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import app.morphe.manager.data.room.bundles.LIVE_BUNDLE_UIDS
import kotlinx.coroutines.flow.Flow

@Dao
abstract class OptionDao {
    @Query("SELECT * FROM options WHERE package_name = :packageName AND patch_bundle IN $LIVE_BUNDLE_UIDS")
    protected abstract suspend fun getOptionRows(packageName: String): List<Option>

    /**
     * Get options for a package across all bundles.
     */
    suspend fun getOptions(packageName: String): Map<Int, List<Option>> =
        getOptionRows(packageName).groupBy(Option::patchBundle)

    /**
     * Get options for a specific bundle and package.
     */
    @Query("SELECT * FROM options WHERE package_name = :packageName AND patch_bundle = :bundleUid")
    abstract suspend fun getOptionsForBundle(packageName: String, bundleUid: Int): List<Option>

    /**
     * Raw option values for a specific package and bundle.
     * Returns: Map<PatchName, Map<OptionKey, JsonString>>.
     */
    suspend fun exportOptionsForBundle(packageName: String, bundleUid: Int): Map<String, Map<String, String>> =
        getOptionsForBundle(packageName, bundleUid)
            .groupBy(Option::patchName)
            .mapValues { (_, options) -> options.associate { it.key to it.value.toJsonString() } }

    /**
     * Import raw option values for a specific package and bundle, replacing what it had.
     * Accepts serialized JSON strings and stores them directly.
     */
    @Transaction
    open suspend fun importOptionsForBundle(
        packageName: String,
        bundleUid: Int,
        options: Map<String, Map<String, String>>
    ) {
        resetOptionsForPackageAndBundle(packageName, bundleUid)
        insertOptions(options.flatMap { (patchName, patchOptions) ->
            patchOptions.map { (key, jsonString) ->
                Option(bundleUid, packageName, patchName, key, Option.SerializedValue.fromJsonString(jsonString))
            }
        })
    }

    @Query("SELECT DISTINCT package_name FROM options WHERE patch_bundle IN $LIVE_BUNDLE_UIDS")
    abstract fun getPackagesWithOptions(): Flow<List<String>>

    @Query("DELETE FROM options WHERE patch_bundle = :uid")
    abstract suspend fun resetOptionsForPatchBundle(uid: Int)

    @Query("DELETE FROM options WHERE package_name = :packageName")
    abstract suspend fun resetOptionsForPackage(packageName: String)

    /**
     * Reset options for a specific package and bundle combination.
     */
    @Query("DELETE FROM options WHERE package_name = :packageName AND patch_bundle = :bundleUid")
    abstract suspend fun resetOptionsForPackageAndBundle(packageName: String, bundleUid: Int)

    @Query("DELETE FROM options")
    abstract suspend fun reset()

    @Insert
    protected abstract suspend fun insertOptions(options: List<Option>)

    /** Replaces the options [packageName] has from each bundle in [options], keyed by bundle. */
    @Transaction
    open suspend fun replaceOptions(packageName: String, options: Map<Int, List<Option>>) =
        options.forEach { (bundleUid, rows) ->
            resetOptionsForPackageAndBundle(packageName, bundleUid)
            insertOptions(rows)
        }
}
