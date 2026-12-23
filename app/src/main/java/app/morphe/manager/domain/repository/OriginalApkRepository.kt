/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.repository

import android.os.Build
import android.util.Log
import app.morphe.manager.data.platform.Filesystem
import app.morphe.manager.data.room.AppDatabase
import app.morphe.manager.data.room.apps.original.OriginalApk
import app.morphe.manager.domain.apk.ApkFileStamp
import app.morphe.manager.domain.apk.ApkIdentity
import app.morphe.manager.domain.apk.PM
import app.morphe.manager.domain.apk.apkFileStampOrNull
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.patcher.split.SplitApkInspector
import app.morphe.manager.patcher.util.NativeLibs
import app.morphe.manager.util.FilenameUtils
import app.morphe.manager.util.UNSPECIFIED_VERSION
import app.morphe.patcher.apk.SplitArchive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

private const val TAG = "Morphe OriginalApkRepository"

// Marks a copy that is still being written, so an interrupted save is never mistaken for an archive
internal const val STAGING_SUFFIX = ".part"

/**
 * Writes [target] through a staging file, so an archive is only ever replaced by one that is
 * already written in full. [write] fills the staging file, or answers false to leave [target] as
 * it is. A failure drops the staged file and leaves whatever sits at [target] as it was.
 */
private inline fun writeThroughStaging(target: File, write: (staging: File) -> Boolean): Boolean {
    val staging = File(target.path + STAGING_SUFFIX)
    try {
        if (!write(staging)) return false
        // Files.move replaces the archive in one step and reports why it could not, which
        // File.renameTo neither guarantees nor tells
        Files.move(staging.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        return true
    } catch (e: Exception) {
        staging.delete()
        throw e
    }
}

/** Copies [source] over [target] through a staging file, see [writeThroughStaging]. */
internal fun copyThroughStaging(source: File, target: File) {
    writeThroughStaging(target) { staging -> source.copyTo(staging, overwrite = true); true }
}

/**
 * Writes [source] over [target] without the native libraries the device does not run, through a
 * staging file, see [NativeLibs.writeStripped]. False, leaving [target] as it is, when there are
 * none to drop.
 */
internal fun stripThroughStaging(source: File, target: File, supportedAbis: List<String>): Boolean =
    writeThroughStaging(target) { staging -> NativeLibs.writeStripped(source, staging, supportedAbis) }

/**
 * Moves [source] over [target] in one step where both sit on the same filesystem, which spares
 * rewriting a file of hundreds of megabytes. Elsewhere, it is copied through staging instead, and
 * [source] is left for its owner to delete.
 */
internal fun moveIntoPlace(source: File, target: File) {
    try {
        Files.move(
            source.toPath(),
            target.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING
        )
    } catch (_: AtomicMoveNotSupportedException) {
        copyThroughStaging(source, target)
    }
}

/**
 * Retains [source] as the original APK at [target]. Ephemeral inputs are moved directly into
 * place to avoid rewriting the file, while non-temporary inputs are copied through staging.
 */
internal fun retainOriginalApk(source: File, target: File, moveSource: Boolean) {
    // Copy file if source is different, and move it into place only once written in full
    if (source != target) {
        if (moveSource) moveIntoPlace(source, target)
        else copyThroughStaging(source, target)
    }
}

/**
 * A kept original as its file describes it.
 *
 * @param version The version the file declares, or the recorded one where it declares none.
 * @param versionCode Null where the file cannot be read.
 */
data class SavedOriginal(
    val file: File,
    val version: String,
    val versionCode: Long?
)

class OriginalApkRepository(
    db: AppDatabase,
    private val fs: Filesystem,
    private val prefs: PreferencesManager,
    private val pm: PM
) {
    private val dao = db.originalApkDao()
    // Use permanent directory from Filesystem instead of temporary directory
    private val originalApksDir: File = fs.originalApksDir

    // A split archive is unpacked to be read, so each revision of a file is read only once
    private val identities = HashMap<ApkFileStamp, ApkIdentity>()

    // One archive at a time, as each takes the space of its base module while it is read
    private val identityMutex = Mutex()

    fun getAll() = dao.getAll().distinctUntilChanged()

    suspend fun get(packageName: String) = dao.get(packageName)

    /** The kept original of [packageName] as its file describes it, null when there is none on disk. */
    suspend fun saved(packageName: String): SavedOriginal? = get(packageName)?.let { describe(it) }

    /**
     * [record] as its file describes it, null when the file is gone. A record naming another
     * version than its file, as archives were once recorded under the version of the run, is
     * corrected on the way.
     */
    private suspend fun describe(record: OriginalApk): SavedOriginal? = withContext(Dispatchers.IO) {
        val file = File(record.filePath).takeIf { it.exists() } ?: return@withContext null
        val identity = identityOf(file)
        val version = identity.declaredVersion() ?: record.version
        if (version != record.version) {
            Log.i(TAG, "Original APK of ${record.packageName} is v$version, not v${record.version} as recorded")
            try {
                dao.correctVersion(
                    packageName = record.packageName,
                    filePath = record.filePath,
                    recorded = record.version,
                    fileSize = record.fileSize,
                    version = version
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The copy is usable all the same, as on full storage, and is corrected another time
                Log.w(TAG, "Failed to correct the version of ${record.packageName}", e)
            }
        }
        SavedOriginal(file, version, identity?.versionCode)
    }

    /** Corrects every record that names another version than its file, see [describe]. */
    suspend fun correctVersions() = dao.getAll().first().forEach { describe(it) }

    /** Package and version of [file], a split archive read through its base module. */
    private suspend fun identityOf(file: File): ApkIdentity? = identityMutex.withLock {
        val stamp = file.apkFileStampOrNull() ?: return null
        identities[stamp]?.let { return it }
        val identity = try {
            // Unpacking does not stop halfway, so a caller that gives up leaves the result for the next
            withContext(NonCancellable) {
                SplitApkInspector.withRepresentativeApk(file, fs.uiTempDir) { apk -> pm.getApkIdentity(apk) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to read the version of ${file.name}", e)
            null
        }
        identity?.also { identities[stamp] = it }
    }

    private fun ApkIdentity?.declaredVersion(): String? = this?.versionName?.takeUnless { it.isBlank() }

    /**
     * Whether the saved original of [packageName] already stands for [file] of [version]. A split
     * archive still replaces a merged APK, which a mount cannot restore the stock app from, and a
     * signed APK replaces one saved without its signing block.
     */
    suspend fun hasOriginal(packageName: String, version: String, file: File): Boolean = withContext(Dispatchers.IO) {
        val saved = saved(packageName)?.takeIf { it.version == version }?.file ?: return@withContext false
        when {
            SplitArchive.isSplitArchive(saved) -> true
            SplitArchive.isSplitArchive(file) -> false
            else -> NativeLibs.hasSigningBlock(saved) || !NativeLibs.hasSigningBlock(file)
        }
    }

    /**
     * Keeps [sourceFile] as the original of [packageName] unless that version is kept already,
     * see [saveOriginalApk]. Recorded under the file's own version, which a patch may have
     * renamed in the patched build, or [fallbackVersion] where it declares none.
     *
     * @return The kept file, null where nothing was saved.
     */
    suspend fun saveIfNotKept(
        packageName: String,
        sourceFile: File,
        fallbackVersion: String,
        moveSource: Boolean,
        forMount: Boolean
    ): File? {
        val version = withContext(Dispatchers.IO) { identityOf(sourceFile) }.declaredVersion() ?: fallbackVersion
        if (hasOriginal(packageName, version, sourceFile)) return null
        return saveOriginalApk(packageName, version, sourceFile, moveSource, forMount)
    }

    /**
     * Save original APK file for later repatching.
     * Automatically deletes old version if exists.
     * Returns null and skips persistence when the user has disabled original APK retention.
     *
     * @param moveSource whether [sourceFile] is a temporary file the caller has no further use
     *                   for, so it can be moved into place rather than copied.
     * @param forMount whether a mount restores the stock app from the APK, which needs it signed
     *                 as it came, so its native libraries are kept even where runs strip them.
     */
    suspend fun saveOriginalApk(
        packageName: String,
        version: String,
        sourceFile: File,
        moveSource: Boolean = false,
        forMount: Boolean = false
    ): File? = withContext(Dispatchers.IO) {
        if (!prefs.saveOriginalApks.get()) {
            Log.d(TAG, "Original APK retention disabled, skipping save for $packageName")
            return@withContext null
        }
        // Create new file path
        val safePackage = FilenameUtils.sanitize(packageName)
        val safeVersion = FilenameUtils.sanitize(version.ifBlank { UNSPECIFIED_VERSION })
        val targetFile = originalApksDir.resolve("${safePackage}_${safeVersion}_original.apk")

        try {
            val existing = dao.get(packageName)

            // A split archive is kept only for a mount or for its OBB files, both of which need it whole
            val strips = !forMount && prefs.stripUnusedNativeLibs.get() &&
                !SplitArchive.isSplitArchive(sourceFile)
            val stripped = strips && runCatching {
                stripThroughStaging(sourceFile, targetFile, Build.SUPPORTED_ABIS.toList())
            }.onFailure {
                Log.w(TAG, "Failed to strip native libraries of $packageName, keeping them", it)
            }.getOrDefault(false)

            when {
                !stripped -> retainOriginalApk(sourceFile, targetFile, moveSource)
                // Written anew rather than moved, so the temporary input goes as a move would take it
                moveSource && sourceFile != targetFile -> sourceFile.delete()
            }

            // Save to database
            val originalApk = OriginalApk(
                packageName = packageName,
                version = version,
                filePath = targetFile.absolutePath,
                lastUsed = System.currentTimeMillis(),
                fileSize = targetFile.length()
            )
            dao.upsert(originalApk)

            // The archive this one replaces goes last, so the package is never left without one.
            // The file just written and the file being copied from are not candidates: the first
            // is what the record now points at, the second is the caller's.
            existing?.let {
                val oldFile = File(it.filePath)
                if (oldFile.exists() && oldFile != sourceFile && oldFile != targetFile) {
                    oldFile.delete()
                    Log.d(TAG, "Deleted old original APK for $packageName")
                }
            }

            Log.d(TAG, "Saved original APK for $packageName v$version")
            targetFile
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save original APK for $packageName", e)
            // Nothing to undo: whatever sits at the target is either the archive that was already
            // there or the one this call finished writing, and the staged copy cleans up after itself
            null
        }
    }

    /**
     * Update last used timestamp for tracking
     */
    suspend fun markUsed(packageName: String) {
        dao.updateLastUsed(packageName)
    }

    /**
     * Drops records whose retained file is gone, along with copies a save never finished writing.
     * A record here is only a pointer to its archive, so without the file it has nothing left to
     * describe and would otherwise keep reporting its old size and offering actions that no-op.
     * A staged copy has no record at all, so nothing but this pass would ever reclaim its space.
     */
    suspend fun pruneMissingApks() = withContext(Dispatchers.IO) {
        dao.getAll().first().forEach { originalApk ->
            if (File(originalApk.filePath).exists()) return@forEach
            dao.delete(originalApk)
            Log.d(TAG, "Dropped original APK record without a file for ${originalApk.packageName}")
        }
        originalApksDir.listFiles { file -> file.name.endsWith(STAGING_SUFFIX) }.orEmpty().forEach { staged ->
            staged.delete()
            Log.d(TAG, "Dropped staged original APK left by an interrupted save: ${staged.name}")
        }
    }

    /**
     * Delete original APK for package
     */
    suspend fun delete(packageName: String) = withContext(Dispatchers.IO) {
        val existing = dao.get(packageName) ?: return@withContext
        val file = File(existing.filePath)
        if (file.exists()) {
            file.delete()
        }
        dao.deleteByPackage(packageName)
        Log.d(TAG, "Deleted original APK for $packageName")
    }

    /**
     * Delete original APK entry
     */
    suspend fun delete(originalApk: OriginalApk) = withContext(Dispatchers.IO) {
        val file = File(originalApk.filePath)
        if (file.exists()) {
            file.delete()
        }
        dao.delete(originalApk)
    }
}
