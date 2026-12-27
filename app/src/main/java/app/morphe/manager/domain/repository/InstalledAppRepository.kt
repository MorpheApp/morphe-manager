/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/domain/repository/InstalledAppRepository.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.domain.repository

import android.content.pm.PackageInfo
import android.util.Log
import app.morphe.manager.data.platform.Filesystem
import app.morphe.manager.data.room.AppDatabase
import app.morphe.manager.data.room.apps.installed.InstallType
import app.morphe.manager.data.room.apps.installed.InstalledApp
import app.morphe.manager.data.room.apps.installed.SelectionPayload
import app.morphe.manager.domain.apk.PM
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.domain.selection.appliedPatches
import app.morphe.manager.util.PatchSelection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "Morphe InstalledAppRepository"

/** How long a patched APK no record claims yet is left alone, in case its save is still running. */
private const val UNCLAIMED_GRACE_MS = 60 * 60 * 1000L

/**
 * Package names a record keeps its retained copies under, given whether the same app is described
 * by more than one record. A rename leaves a copy under the original package name, but that path
 * is only attributable while a single record can claim it: any sibling record, renamed or not,
 * could have written it just as well.
 */
internal fun retainedPatchedApkOwners(
    currentPackageName: String,
    originalPackageName: String,
    hasSiblingRecords: Boolean
): List<String> = if (originalPackageName == currentPackageName || hasSiblingRecords) {
    listOf(currentPackageName)
} else {
    listOf(currentPackageName, originalPackageName)
}

/**
 * The name a record keeps: the label just read from an artifact, unless it says nothing the
 * package name does not already say, in which case the answer of an earlier write still stands.
 */
internal fun rememberedAppLabel(
    readLabel: String?,
    packageName: String,
    previousLabel: String?
): String? = readLabel?.takeUnless { it.isBlank() || it == packageName } ?: previousLabel

/**
 * Whether the record still describes something once its retained copies are gone.
 * A saved-only record is the archive, so nothing is left to track without it.
 */
internal fun outlivesRetainedPatchedApk(installType: InstallType) =
    installType != InstallType.SAVED

/**
 * Deletes every retained copy in [files] and returns those still on storage afterward.
 * Storage has the last word rather than the return value of the delete call: a path something else
 * cleared in the meantime reports failure while being gone all the same.
 */
internal fun deleteRetainedCopies(files: List<File>): List<File> = files.filter { file ->
    runCatching { file.delete() }
    file.exists()
}

/** What became of the retained copies a record owned after a delete pass over them. */
private enum class SavedApkDeletion {
    /** The record owned no copy on storage. */
    Nothing,

    /** Every copy the record owned is gone. */
    Deleted,

    /** At least one copy survived and still occupies storage. */
    Failed
}

class InstalledAppRepository(
    db: AppDatabase,
    private val patchBundleRepository: PatchBundleRepository,
    private val filesystem: Filesystem,
    private val pm: PM,
    private val prefs: PreferencesManager
) {
    private val dao = db.installedAppDao()

    private val _savedPatchedApkChanges = MutableSharedFlow<Set<String>>(extraBufferCapacity = 1)

    /** Package names whose retained patched APK evidence changed without changing its record. */
    val savedPatchedApkChanges = _savedPatchedApkChanges.asSharedFlow()

    private val _appStateChanges = MutableSharedFlow<String>(extraBufferCapacity = 16)

    /**
     * Packages whose install changed on the device in a way no record shows, so what is known
     * about them is stale, see [notifyAppStateChanged].
     */
    val appStateChanges = _appStateChanges.asSharedFlow()

    /** Reports [packageName] installed, removed or replaced by something that changed no record. */
    fun notifyAppStateChanged(packageName: String) {
        _appStateChanges.tryEmit(packageName)
    }

    fun getAll() = dao.getAll().distinctUntilChanged()

    suspend fun get(packageName: String) = dao.get(packageName)

    fun getAsFlow(packageName: String): Flow<InstalledApp?> =
        dao.getAsFlow(packageName).distinctUntilChanged()

    /** The sources each install was patched from, keyed by its current package name. */
    val patchedFromBundles: Flow<Map<String, Set<Int>>> =
        dao.getAll()
            .map { apps ->
                apps.associate { it.currentPackageName to it.appliedPatches.keys }.filterValues { it.isNotEmpty() }
            }
            .distinctUntilChanged()

    /**
     * Records [app] installed again from its saved APK, as [packageName] by [installType], with
     * the patches and sources it was built with, since the APK is the same build.
     */
    suspend fun recordReinstall(app: InstalledApp, packageName: String, installType: InstallType) =
        save(
            currentPackageName = packageName,
            originalPackageName = app.originalPackageName,
            isClone = app.isClone,
            version = app.version,
            installType = installType,
            selection = app.selectionPayload,
            patchedAt = app.patchedAt
        )

    /**
     * Records a patched build under the package name it ended up with, as [installType], and keeps
     * a copy of [apk] beside the record while patched APKs are retained.
     *
     * A run that renamed the package describes a second install rather than a replacement: the
     * rename leaves the previous copy on the device, so it keeps the record that tracks it and
     * goes on receiving updates of its own.
     *
     * A build that is only saved is recorded only with a copy, which is all such a record stands
     * for, and never in place of a record whose install is still on the device: that record and
     * its copy describe what runs there.
     *
     * @param apk Taken as the copy itself when it already sits at the retained path.
     * @param isClone Whether the install is a copy the user asked for.
     * @param patchSelection Recorded with the name and version each of its sources has now.
     * @return the retained copy, or null when none is kept.
     */
    suspend fun recordPatchedBuild(
        apk: File,
        currentPackageName: String,
        originalPackageName: String,
        isClone: Boolean,
        version: String,
        installType: InstallType,
        patchSelection: PatchSelection
    ): File? = withContext(Dispatchers.IO) {
        val savedOnly = installType == InstallType.SAVED
        if (savedOnly && tracksInstallOnDevice(currentPackageName)) return@withContext null

        val copy = if (prefs.savePatchedApks.get()) retainCopy(apk, currentPackageName, version) else null
        if (savedOnly && copy == null) return@withContext null

        save(
            currentPackageName = currentPackageName,
            originalPackageName = originalPackageName,
            isClone = isClone,
            version = version,
            installType = installType,
            selection = patchBundleRepository.snapshotSelection(patchSelection),
            patchedAt = System.currentTimeMillis()
        )
        copy
    }

    private fun retainCopy(apk: File, packageName: String, version: String): File? {
        val target = filesystem.getPatchedAppFile(packageName, version)
        if (apk == target) return target.takeIf { it.exists() }

        return runCatching {
            target.parentFile?.mkdirs()
            // Staged, so a reader that refreshes while the copy runs never opens a half
            // written archive at the path the app already reports as the saved build
            copyThroughStaging(apk, target)
            target
        }.onFailure {
            Log.w(TAG, "Failed to retain patched APK for $packageName", it)
        }.getOrNull()
    }

    /** Whether a record of [packageName] describes an install that is still on the device. */
    private suspend fun tracksInstallOnDevice(packageName: String): Boolean {
        val record = dao.get(packageName) ?: return false
        return outlivesRetainedPatchedApk(record.installType) && pm.getPackageInfo(packageName) != null
    }

    private suspend fun save(
        currentPackageName: String,
        originalPackageName: String,
        isClone: Boolean,
        version: String,
        installType: InstallType,
        selection: SelectionPayload?,
        patchedAt: Long?
    ) {
        // Nothing names the copies of the version a record moves past, so they go with the move
        dao.get(currentPackageName)
            ?.takeIf { it.version != version }
            ?.let { deleteSavedPatchedApkFiles(it) }

        dao.upsertApp(
            InstalledApp(
                currentPackageName = currentPackageName,
                originalPackageName = originalPackageName,
                version = version,
                installType = installType,
                selectionPayload = selection,
                patchedAt = patchedAt,
                appLabel = resolveAppLabel(currentPackageName, version),
                isClone = isClone
            )
        )
    }

    /**
     * Reads the app's own name while the artifacts carrying it are still around: the install that
     * was just made, otherwise the patched APK kept beside the record.
     *
     * A record whose name was already resolved keeps it, since the sources are read in the order
     * they disappear and the last known name beats falling back to the package.
     */
    private suspend fun resolveAppLabel(currentPackageName: String, version: String): String? =
        withContext(Dispatchers.IO) {
            val labeled = readLabel { pm.getPackageInfo(currentPackageName) }
                ?: readLabel {
                    val file = filesystem.getPatchedAppFile(currentPackageName, version)
                    pm.readSavedApkInfo(file, version, currentPackageName)
                }

            rememberedAppLabel(
                readLabel = labeled,
                packageName = currentPackageName,
                previousLabel = dao.get(currentPackageName)?.appLabel
            )
        }

    /** Loading a label reaches into an archive that may have no application entry to read. */
    private fun readLabel(packageInfo: () -> PackageInfo?): String? =
        runCatching { packageInfo()?.let { with(pm) { it.label() } } }.getOrNull()

    /**
     * Update only the [InstalledApp.version] of an existing record and drop the orphan
     * patched APKs it owned at the old version path. The patches it records are left untouched.
     */
    suspend fun updateInstalledVersion(app: InstalledApp, newVersion: String) =
        withContext(Dispatchers.IO) {
            if (app.version == newVersion) return@withContext
            dao.upsertApp(app.copy(version = newVersion))
            deleteSavedPatchedApkFiles(app)
            Log.i(TAG, "Reconciled version for ${app.currentPackageName}: ${app.version} → $newVersion")
        }

    /**
     * Whether another record describes an install of the same app, which is what keeps the
     * artifacts they share alive once one of those records goes.
     */
    suspend fun hasSiblingRecords(installedApp: InstalledApp): Boolean =
        dao.countSiblings(
            originalPackageName = installedApp.originalPackageName,
            currentPackageName = installedApp.currentPackageName
        ) > 0

    /** Every storage path this record owns a retained copy at, current and legacy. */
    suspend fun savedPatchedApkFiles(installedApp: InstalledApp): List<File> =
        retainedPatchedApkOwners(
            currentPackageName = installedApp.currentPackageName,
            originalPackageName = installedApp.originalPackageName,
            hasSiblingRecords = hasSiblingRecords(installedApp)
        ).map { packageName ->
            filesystem.getPatchedAppFile(packageName, installedApp.version)
        }

    /**
     * The retained copy of [installedApp] with the package it holds, null without a usable one.
     * Both storage paths are searched, as readers still open a copy under the original name, but
     * only an archive the record describes is taken: a renamed app never falls back to one whose
     * embedded id is the original package, and the file name alone proves nothing.
     */
    fun savedPatchedApk(installedApp: InstalledApp): Pair<File, PackageInfo>? =
        readablePatchedApkPaths(installedApp).firstNotNullOfOrNull { file ->
            pm.readSavedApkInfo(file, installedApp.version, installedApp.currentPackageName)?.let { file to it }
        }

    /** Every path a copy of [installedApp] may be read from, both names whatever the siblings. */
    fun readablePatchedApkPaths(installedApp: InstalledApp): List<File> =
        retainedPatchedApkOwners(
            currentPackageName = installedApp.currentPackageName,
            originalPackageName = installedApp.originalPackageName,
            hasSiblingRecords = false
        ).map { filesystem.getPatchedAppFile(it, installedApp.version) }

    /** Deletes every retained copy this record owns and reports what became of them. */
    private suspend fun deleteSavedPatchedApkFiles(installedApp: InstalledApp): SavedApkDeletion {
        val savedFiles = savedPatchedApkFiles(installedApp).filter { it.exists() }
        if (savedFiles.isEmpty()) {
            Log.d(TAG, "No saved APK found for ${installedApp.currentPackageName} v${installedApp.version}")
            return SavedApkDeletion.Nothing
        }

        val survivors = deleteRetainedCopies(savedFiles)
        if (survivors.isNotEmpty()) {
            Log.w(TAG, "Patched APKs left behind: ${survivors.map { it.absolutePath }}")
            return SavedApkDeletion.Failed
        }

        Log.d(TAG, "Deleted patched APKs for ${installedApp.currentPackageName} v${installedApp.version}")
        return SavedApkDeletion.Deleted
    }

    /**
     * Deletes retained patched APK files while preserving the records that describe an install.
     * A saved-only record describes nothing once its archive is gone, so it goes with the file.
     * A copy that survives the attempt keeps its record: the listing is built from records, so
     * dropping one would leave the file occupying storage with nothing left to remove it with.
     * Consumers are notified because this changes the evidence used to verify live installs.
     *
     * @return whether every copy the given records owned is gone.
     */
    suspend fun deleteSavedPatchedApks(installedApps: Collection<InstalledApp>): Boolean =
        withContext(Dispatchers.IO) {
            var deletedEverything = true
            val changedPackages = buildSet {
                installedApps.forEach { installedApp ->
                    when (deleteSavedPatchedApkFiles(installedApp)) {
                        SavedApkDeletion.Nothing -> return@forEach
                        SavedApkDeletion.Failed -> deletedEverything = false
                        SavedApkDeletion.Deleted ->
                            if (!outlivesRetainedPatchedApk(installedApp.installType)) {
                                dao.delete(installedApp)
                            }
                    }
                    add(installedApp.currentPackageName)
                    add(installedApp.originalPackageName)
                }
            }
            if (changedPackages.isNotEmpty()) {
                _savedPatchedApkChanges.emit(changedPackages)
            }
            deletedEverything
        }

    /**
     * Deletes patched APKs no record claims, as the listing is built from records and could never offer them.
     * Recent files stay, since a save writes its file before the record that claims it.
     */
    suspend fun pruneUnclaimedPatchedApks() = withContext(Dispatchers.IO) {
        val claimed = dao.getAll().first().flatMapTo(mutableSetOf(), ::readablePatchedApkPaths)
        val cutoff = System.currentTimeMillis() - UNCLAIMED_GRACE_MS
        filesystem.patchedAppFiles()
            .filter { it !in claimed && it.lastModified() < cutoff }
            .forEach { file ->
                if (file.delete()) Log.i(TAG, "Deleted unclaimed patched APK ${file.name}")
            }
    }

    /**
     * Deletes an installed app record together with every retained patched APK copy.
     * This is the explicit "forget app" operation, not storage-only APK cleanup.
     */
    suspend fun delete(installedApp: InstalledApp) = withContext(Dispatchers.IO) {
        deleteSavedPatchedApkFiles(installedApp)

        dao.delete(installedApp)
    }
}
