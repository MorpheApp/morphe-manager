/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.data.room.apps.original

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface OriginalApkDao {
    @Query("SELECT * FROM original_apks")
    fun getAll(): Flow<List<OriginalApk>>

    @Query("SELECT * FROM original_apks WHERE package_name = :packageName")
    suspend fun get(packageName: String): OriginalApk?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(originalApk: OriginalApk)

    /**
     * Corrects the version of the record of [filePath], unless a save has replaced it since. One
     * of the [recorded] version takes the same path, so only the size tells its file apart.
     */
    @Query(
        "UPDATE original_apks SET version = :version WHERE package_name = :packageName " +
                "AND file_path = :filePath AND version = :recorded AND file_size = :fileSize"
    )
    suspend fun correctVersion(packageName: String, filePath: String, recorded: String, fileSize: Long, version: String)

    @Delete
    suspend fun delete(originalApk: OriginalApk)

    @Query("DELETE FROM original_apks WHERE package_name = :packageName")
    suspend fun deleteByPackage(packageName: String)

    @Query("UPDATE original_apks SET last_used = :timestamp WHERE package_name = :packageName")
    suspend fun updateLastUsed(packageName: String, timestamp: Long = System.currentTimeMillis())
}
