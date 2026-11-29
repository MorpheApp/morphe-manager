/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/data/room/bundles/PatchBundleDao.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.data.room.bundles

import androidx.room.*

@Dao
interface PatchBundleDao {
    @Query("SELECT * FROM patch_bundles WHERE removed = 0 ORDER BY sort_order ASC, uid ASC")
    suspend fun all(): List<PatchBundleEntity>

    /** Removed sources included, so a new source never takes the uid of one. */
    @Query("SELECT uid FROM patch_bundles")
    suspend fun allUids(): List<Int>

    @Query("UPDATE patch_bundles SET version = :patches WHERE uid = :uid")
    suspend fun updateVersionHash(uid: Int, patches: String?)

    /** Removed sources included, taking along everything saved for them. */
    @Query("DELETE FROM patch_bundles WHERE uid != 0")
    suspend fun purgeCustomBundles()

    @Transaction
    suspend fun reset() {
        purgeCustomBundles()
        updateVersionHash(0, null) // Reset the main source
    }

    /** Takes [uid] off the sources while what was saved for it stays, see [removedUidOf]. */
    @Query("UPDATE patch_bundles SET removed = 1 WHERE uid = :uid")
    suspend fun remove(uid: Int)

    /** The uid a removed source of the endpoint [source] had, so adding it back finds its selections. */
    @Query(
        "SELECT uid FROM patch_bundles WHERE removed = 1 AND source = :source COLLATE NOCASE" +
                " ORDER BY updated_at DESC LIMIT 1"
    )
    suspend fun removedUidOf(source: String): Int?

    @Query("SELECT name, display_name, version, source, enabled, sort_order, created_at, updated_at FROM patch_bundles WHERE uid = :uid AND removed = 0")
    suspend fun getProps(uid: Int): PatchBundleProperties?

    @Upsert
    suspend fun upsert(source: PatchBundleEntity)

    @Query("SELECT MAX(sort_order) FROM patch_bundles")
    suspend fun maxSortOrder(): Int?

    @Query("SELECT EXISTS(SELECT 1 FROM patch_bundles WHERE uid != :uid AND removed = 0 AND display_name IS NOT NULL AND LOWER(display_name) = LOWER(:displayName))")
    suspend fun hasDisplayNameConflict(uid: Int, displayName: String): Boolean
}
