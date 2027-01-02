/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.apk

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.util.Log
import app.morphe.manager.data.room.apps.installed.InstallType
import app.morphe.manager.data.room.apps.installed.InstalledApp
import app.morphe.manager.domain.installer.RootInstaller
import app.morphe.manager.domain.manager.KeystoreManager
import app.morphe.manager.domain.repository.InstalledAppRepository
import app.morphe.manager.domain.repository.OriginalApkRepository
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.patcher.util.NativeLibs
import app.morphe.manager.util.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

// The record is written once the install finished, so only clock skew separates the two stamps
private const val INSTALL_TIME_TOLERANCE_MS = 60_000L

/**
 * A kept original as its file describes it.
 *
 * @param version The version the file declares, or the recorded one where it declares none.
 * @param versionCode Null where the file cannot be read.
 */
data class SavedApkInfo(
    val filePath: String,
    val version: String,
    val versionCode: Long? = null
)

/** Installed APK information for display where the APK of a run is picked. */
data class InstalledApkInfo(
    val version: String,
    val versionCode: Long? = null,
    val apkPath: String,
    val splitPaths: List<String> = emptyList(),
    val patchStateUnknown: Boolean = false
) {
    companion object {
        /** The archive behind the installed [packageInfo], null where it is gone or has no version. */
        fun of(packageInfo: PackageInfo, pm: PM, patchStateUnknown: Boolean = false): InstalledApkInfo? {
            val appInfo = packageInfo.applicationInfo ?: return null
            val sourceDir = appInfo.sourceDir?.takeIf { File(it).exists() } ?: return null
            val version = packageInfo.versionName?.takeUnless { it.isBlank() } ?: return null
            return InstalledApkInfo(
                version = version,
                versionCode = pm.getVersionCode(packageInfo),
                apkPath = sourceDir,
                splitPaths = appInfo.splitSourceDirs?.filter { File(it).exists() }.orEmpty(),
                patchStateUnknown = patchStateUnknown
            )
        }
    }
}

/**
 * What the device itself holds for one app: whether the app is still the one under that name, the
 * archive behind it as a patching source, and the version it reports.
 *
 * [apk] and [version] are both withheld from a patched install, so neither the patcher nor the UI
 * can take Morphe's own output for the app it was built from. [hasStockInstall] outlives them,
 * because a mount install overlays the app rather than replacing it. [version] is also withheld
 * from an app that is disabled or still at the version its system image shipped, which tells
 * nothing about where the app is now.
 */
data class InstalledAppSource(
    val hasStockInstall: Boolean = false,
    val apk: InstalledApkInfo? = null,
    val version: String? = null
) {
    companion object {
        /** Nothing under that package name, or nothing that could be read. */
        val None = InstalledAppSource()
    }
}

/**
 * A patched app installed, which only takes an update from a key it is signed with.
 *
 * @param isTracked Whether Morphe has a record of it, lost once its data is cleared.
 * @param certificates Fingerprints of the certificates it carries.
 */
data class SignedInstall(
    val packageName: String,
    val name: String,
    val isTracked: Boolean,
    val certificates: Set<String>
)

/** Whether an installed app has already been patched. */
enum class InstalledPatchState {
    Patched,
    NotPatched,
    Unknown
}

/**
 * Everything a UI action needs to know about a tracked app, resolved in one pass.
 *
 * [patchState] is null exactly when nothing is installed under the tracked package name, and
 * [savedPatchedApkInfo] is the archive parse behind [savedPatchedApk] so callers can read the
 * label or version without opening the file again. [mounted] is only known for a mount install
 * whose mount table could be read. [installedAbis] are those the installed APK ships native
 * libraries for.
 */
data class TrackedAppSnapshot(
    val installedPackageInfo: PackageInfo?,
    val savedPatchedApk: File?,
    val savedPatchedApkInfo: PackageInfo?,
    val patchState: InstalledPatchState?,
    val mounted: Boolean? = null,
    val installedAbis: List<String> = emptyList()
)

/**
 * Weighs the evidence that the installed package still is the build Morphe patched.
 * Kept free of Android APIs so the ordering between the signals can be tested directly.
 */
internal fun resolveTrackedPatchState(
    installedHashes: Set<String>,
    savedPatchedHashes: Set<String>,
    originalHashes: Set<String>,
    managerSigningHashes: Set<String>,
    installedByPatchManager: Boolean,
    installerAttributionMatches: Boolean,
    installedAfterPatching: Boolean
): InstalledPatchState {
    // A mismatch only proves that the installed package is not the reference artifact; it does
    // not identify what replaced it. Only positive matches and trusted installer evidence can
    // confirm either state.
    if (installedHashes.any { it in savedPatchedHashes }) {
        return InstalledPatchState.Patched
    }

    if (installedHashes.any { it in originalHashes }) {
        return InstalledPatchState.NotPatched
    }

    // Patching signs with Morphe's own keystore, so its certificate outlives both archives and
    // still identifies the build after the retained APKs have been deleted
    if (installedHashes.any { it in managerSigningHashes }) {
        return InstalledPatchState.Patched
    }

    if (installedByPatchManager) return InstalledPatchState.Patched

    // The record knows which installer Morphe would have attributed its own install to. A
    // different installer on a package that only appeared after the patch is somebody else's
    // installation, which is the one case certificates cannot describe when nothing was retained.
    if (!installerAttributionMatches && installedAfterPatching) {
        return InstalledPatchState.NotPatched
    }

    return InstalledPatchState.Unknown
}

/**
 * Whether the tracked record can still be removed from the app detail view.
 *
 * The record outlives the build it describes, so cleanup has to stay reachable whenever the
 * patched build is no longer accounted for. The one case with nothing to clean up is a confirmed
 * patched install that retained no APK, since the record then describes the app on the device.
 */
internal fun canRemoveTrackedRecord(
    installType: InstallType,
    patchState: InstalledPatchState?,
    hasSavedApk: Boolean
): Boolean =
    hasSavedApk ||
            installType == InstallType.SAVED ||
            patchState != InstalledPatchState.Patched

/** What deleting an app takes, besides its record and the APKs kept for it. */
internal enum class AppRemoval {
    /** The patched build is on the device and has to leave it first. */
    Uninstall,

    /** Nothing of the record is on the device, so only what Morphe keeps goes. */
    Forget,

    /** The device holds a build that may not be the patched one, so the app is left alone. */
    Keep
}

/** How to delete an app tracked as [installType], whose package is in [patchState], null when absent. */
internal fun appRemoval(installType: InstallType, patchState: InstalledPatchState?): AppRemoval = when {
    // Lifting a mount never touches the package, and its module may outlast the app under it
    installType == InstallType.MOUNT -> AppRemoval.Uninstall
    patchState == InstalledPatchState.Patched -> AppRemoval.Uninstall
    // A saved-only record claims nothing on the device, whatever is installed under its name
    patchState == null || installType == InstallType.SAVED -> AppRemoval.Forget
    else -> AppRemoval.Keep
}

/**
 * The APKs already on the device that an app could be patched from: the original Morphe kept
 * from a previous run, and the app as the system has it installed.
 */
class LocalApkSources(
    private val originalApkRepository: OriginalApkRepository,
    private val installedAppRepository: InstalledAppRepository,
    private val patchBundleRepository: PatchBundleRepository,
    private val keystoreManager: KeystoreManager,
    private val rootInstaller: RootInstaller,
    private val pm: PM
) {
    // Keyed by the tracked package, kept only while the evidence behind it is unchanged
    private val snapshotCache = mutableMapOf<String, CachedSnapshot>()
    private val binderQuerySemaphore = Semaphore(4)

    private data class CachedSnapshot(val fingerprint: String, val snapshot: TrackedAppSnapshot)

    /** The original APK kept after a previous patch, or null when there is none on disk. */
    suspend fun saved(packageName: String): SavedApkInfo? = try {
        originalApkRepository.saved(packageName)
    } catch (e: Exception) {
        Log.e(LOG_TAG, "Failed to load saved APK info", e)
        null
    }

    /**
     * What the device offers for [packageName], resolved in one pass so every flow asks the
     * patch state once.
     *
     * A patched install yields no APK and no version: copying the archive would feed a patched
     * build back into the patcher, and a patch that keeps the package name installs over the app
     * it patched, so the version describes Morphe's own output. When the certificate cannot be
     * read the APK is returned with [InstalledApkInfo.patchStateUnknown] so the caller can say the
     * check did not happen rather than imply it passed.
     */
    suspend fun installed(packageName: String): InstalledAppSource = try {
        val pkgInfo = pm.getPackageInfo(packageName)
        val version = pkgInfo?.versionName?.takeUnless { it.isBlank() }
        // Read here rather than inside the patch state, because it is the one patched install
        // that leaves the app itself in place: the module overlays the archive, nothing else
        val mounted = pkgInfo != null && pm.hasSourceApkSignatureMismatch(packageName)

        if (pkgInfo == null) {
            InstalledAppSource.None
        } else when (val patchState = patchState(packageName, version, mounted)) {
            InstalledPatchState.Patched -> InstalledAppSource(hasStockInstall = mounted)

            else -> {
                val appInfo = pkgInfo.applicationInfo
                val apk = InstalledApkInfo.of(
                    pkgInfo, pm, patchStateUnknown = patchState == InstalledPatchState.Unknown
                )

                // Only the version is withheld, the archive of such an app still patches
                val inUse = appInfo?.enabled != false && !isUnmodifiedSystemApp(appInfo?.flags)
                InstalledAppSource(hasStockInstall = true, apk = apk, version = version.takeIf { inUse })
            }
        }
    } catch (e: Exception) {
        Log.e(LOG_TAG, "Failed to load installed app info", e)
        InstalledAppSource.None
    }

    /**
     * The packages among [installed] that are patched builds rather than the apps themselves.
     *
     * Patching such a build again yields a broken APK, and the result would be tracked as an app
     * of its own beside the install it came from. Meant for a sweep over every app on the device,
     * so the archive on disk is only read for a tracked package, the only kind a mount overlays.
     */
    suspend fun patchedInstalls(installed: List<PackageInfo>): Set<String> = withContext(Dispatchers.IO) {
        val records = installedAppRepository.getAll().first().associateBy { it.currentPackageName }
        filterPatchedInstalls(
            targets = installed.map { it.toInspectionTarget() },
            records = records,
            hasSourceApkSignatureMismatch = pm::hasSourceApkSignatureMismatch,
            resolvePatchState = { pkg, version, mounted, record ->
                patchState(pkg, version, mounted, record)
            },
            semaphore = binderQuerySemaphore
        )
    }

    /**
     * The patched apps on the device, each with the certificates its updates have to match. One mounted
     * over the app it patches is left out, as that app keeps its own certificate and needs no key.
     */
    suspend fun signedInstalls(): List<SignedInstall> = withContext(Dispatchers.IO) {
        val records = installedAppRepository.getAll().first().associateBy { it.currentPackageName }
        val installed = pm.getInstalledPackages().filter {
            it.packageName != pm.application.packageName &&
                    records[it.packageName]?.installType != InstallType.MOUNT
        }
        val patched = patchedInstalls(installed)
        installed.filter { it.packageName in patched }.mapNotNull { info ->
            val record = records[info.packageName]
            SignedInstall(
                packageName = info.packageName,
                name = record?.appLabel ?: with(pm) { info.label() },
                isTracked = record != null,
                // One that cannot be read tells nothing about the key
                certificates = pm.getInstalledSignatureHashes(info.packageName).ifEmpty { return@mapNotNull null }
            )
        }
    }

    /**
     * Whether [apk], a plain APK of [packageName], is a patched build: it carries Morphe's own
     * signature, or a package name only a patch gives an app.
     */
    suspend fun isPatchedApk(apk: File, packageName: String): Boolean = withContext(Dispatchers.IO) {
        if (installedAppRepository.get(packageName).isRenamedByPatch) return@withContext true
        val signingHashes = keystoreManager.signingCertificateHashes()
        pm.getApkFileSignatureHashes(apk).any { it in signingHashes }
    }

    /** Whether the app installed as [packageName] is itself a patched build, not one with a mount over it. */
    suspend fun isPatchedInstall(packageName: String): Boolean = withContext(Dispatchers.IO) {
        val installed = pm.getPackageInfo(packageName) ?: return@withContext false
        !pm.hasSourceApkSignatureMismatch(packageName) &&
                patchState(packageName, installed.versionName, mounted = false) == InstalledPatchState.Patched
    }

    /**
     * Identifies whether the package currently occupying a tracked app's package name is still
     * the patched build Morphe recorded.
     *
     * The installed-app row is deliberately not evidence here: it survives an uninstall so the
     * user can retain patch settings. A stock reinstall with the same package and version must
     * therefore be checked against the saved patched APK, the original certificate, bundle
     * certificates, or the installer rather than being accepted merely because the row exists.
     * Null means the package is no longer installed.
     */
    suspend fun trackedPatchState(app: InstalledApp): InstalledPatchState? =
        trackedAppSnapshot(app).patchState

    /**
     * Resolves the saved APK and installed identity together for UI action gating.
     *
     * Repeated calls for an unchanged app are answered from the previous result, so a refresh can
     * ask about every tracked app without paying for the inspection again.
     */
    suspend fun trackedAppSnapshot(app: InstalledApp): TrackedAppSnapshot = withContext(Dispatchers.IO) {
        val installedPackageInfo = pm.getPackageInfo(app.currentPackageName)
        val installer = installedPackageInfo?.let {
            pm.getInstallerPackageName(app.currentPackageName)
        }
        val signingHashes = keystoreManager.signingCertificateHashes()
        val mounted = mountState(app, installedPackageInfo)
        val fingerprint = trackedAppFingerprint(app, installedPackageInfo, installer, signingHashes, mounted)
        cachedSnapshot(app.currentPackageName, fingerprint)?.let { return@withContext it }

        val snapshot = resolveTrackedAppSnapshot(app, installedPackageInfo, installer, signingHashes, mounted)
        cacheSnapshot(app.currentPackageName, fingerprint, snapshot)
        snapshot
    }

    /**
     * Whether the bind mount or redirect behind a mount install is active, read through root from
     * the global mount table, NoMount's rules or the APK the stock path serves. Morphe's own
     * namespace is not asked, because root managers can hide module mounts from it while the
     * patched app still runs. Null when root is unavailable.
     */
    private suspend fun mountState(app: InstalledApp, installedPackageInfo: PackageInfo?): Boolean? {
        if (app.installType != InstallType.MOUNT || installedPackageInfo == null) return null
        if (!rootInstaller.hasRootAccess()) return null
        return try {
            rootInstaller.isAppMounted(app.currentPackageName)
        } catch (e: CancellationException) {
            // A superseded refresh is not a failure to read the table
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, "Failed to read the mount table", e)
            null
        }
    }

    /**
     * Drops the record of [app] with its patched APK, and the original APK once no other record can
     * repatch from it. The patch selection and options stay for the next time the app is patched.
     */
    suspend fun forget(app: InstalledApp) {
        // The archive is kept under the app's own package name and answers for every record of it
        val keepsOriginalApk = installedAppRepository.hasSiblingRecords(app)
        installedAppRepository.delete(app)
        if (!keepsOriginalApk) originalApkRepository.delete(app.originalPackageName)
    }

    /** Drops the remembered snapshot of [packageName] so the next read inspects the disk again. */
    fun invalidate(packageName: String) {
        synchronized(snapshotCache) { snapshotCache.remove(packageName) }
    }

    private suspend fun resolveTrackedAppSnapshot(
        app: InstalledApp,
        installedPackageInfo: PackageInfo?,
        installer: String?,
        signingHashes: Set<String>,
        mounted: Boolean?
    ): TrackedAppSnapshot {
        val savedPatched = installedAppRepository.savedPatchedApk(app)
        val savedPatchedApk: File? = savedPatched?.first
        val savedPatchedInfo: PackageInfo? = savedPatched?.second

        if (installedPackageInfo == null) {
            return TrackedAppSnapshot(null, savedPatchedApk, savedPatchedInfo, null)
        }

        val patchState = if (app.installType == InstallType.MOUNT) {
            // The package manager reports the stock certificate whether the overlay is
            // active, so certificates say nothing here and only the mount itself decides
            when (mounted) {
                true -> InstalledPatchState.Patched
                false -> InstalledPatchState.NotPatched
                null -> if (pm.hasSourceApkSignatureMismatch(app.currentPackageName)) {
                    InstalledPatchState.Patched
                } else {
                    InstalledPatchState.Unknown
                }
            }
        } else {
            val verdict = resolveTrackedPatchState(
                installedHashes = pm.getInstalledSignatureHashes(app.currentPackageName),
                savedPatchedHashes = savedPatchedApk?.let(pm::getApkFileSignatureHashes).orEmpty(),
                originalHashes = referenceSignatureHashes(app.originalPackageName),
                managerSigningHashes = signingHashes,
                installedByPatchManager = pm.isInstalledByPatchManager(app.currentPackageName, installer),
                installerAttributionMatches = installerMatchesRecord(app.installType, installer),
                installedAfterPatching = installedAfterPatching(app, installedPackageInfo)
            )

            // A mounted install reports the stock certificate while sourceDir points at the
            // patched APK, so it overrides the verdict, and is only read while that is still open
            if (verdict != InstalledPatchState.Patched &&
                pm.hasSourceApkSignatureMismatch(app.currentPackageName)
            ) {
                InstalledPatchState.Patched
            } else {
                verdict
            }
        }

        return TrackedAppSnapshot(
            installedPackageInfo = installedPackageInfo,
            savedPatchedApk = savedPatchedApk,
            savedPatchedApkInfo = savedPatchedInfo,
            patchState = patchState,
            mounted = mounted,
            installedAbis = installedPackageInfo.applicationInfo?.sourceDir
                ?.let { NativeLibs.abisOf(File(it)) }
                .orEmpty()
        )
    }

    private fun cachedSnapshot(packageName: String, fingerprint: String): TrackedAppSnapshot? =
        synchronized(snapshotCache) {
            snapshotCache[packageName]?.takeIf { it.fingerprint == fingerprint }?.snapshot
        }

    private fun cacheSnapshot(packageName: String, fingerprint: String, snapshot: TrackedAppSnapshot) {
        synchronized(snapshotCache) {
            snapshotCache[packageName] = CachedSnapshot(fingerprint, snapshot)
        }
    }

    /**
     * Everything that can change what the snapshot resolves to, read with stat calls alone.
     *
     * A mount swaps the file behind `sourceDir` and a repatch rewrites the saved APK in place.
     * Both archives are therefore described by their own size and timestamp, not by the record.
     */
    private suspend fun trackedAppFingerprint(
        app: InstalledApp,
        installedPackageInfo: PackageInfo?,
        installer: String?,
        signingHashes: Set<String>,
        mounted: Boolean?
    ): String {
        val installedApk = installedPackageInfo?.applicationInfo?.sourceDir?.let(::File)
        val originalApk = originalApkRepository.get(app.originalPackageName)
        val originalFile = originalApk?.let { File(it.filePath) }
        val bundleSignatures = patchBundleRepository.appMetadata.value[app.originalPackageName]
            ?.signatures
            .orEmpty()
        return buildString {
            append(app.currentPackageName).append('|')
            append(app.originalPackageName).append('|')
            append(app.version).append('|')
            append(app.installType).append('|')
            append(app.patchedAt).append('|')
            append(installedPackageInfo?.versionName).append('|')
            append(installedPackageInfo?.firstInstallTime).append('|')
            append(installedPackageInfo?.lastUpdateTime).append('|')
            append(installer).append('|')
            append(fileStamp(installedApk)).append('|')
            append(mounted).append('|')
            installedAppRepository.readablePatchedApkPaths(app).joinTo(this, ";") { fileStamp(it) }
            append('|').append(originalApk?.version).append('|')
            append(originalFile?.absolutePath).append(':').append(fileStamp(originalFile)).append('|')
            bundleSignatures.sorted().joinTo(this, ",")
            append('|')
            signingHashes.sorted().joinTo(this, ",")
        }
    }

    private fun fileStamp(file: File?): String =
        if (file == null) "-" else "${file.length()}:${file.lastModified()}"

    /**
     * Whether the current installer is the one Morphe itself would have set for this record.
     *
     * Play Store-attributed and custom install modes make installer identity inconclusive, so
     * only the modes that leave a predictable attribution can rule an installation out.
     */
    private fun installerMatchesRecord(installType: InstallType, installer: String?): Boolean =
        when (installType) {
            InstallType.ROOT_PLAY_STORE,
            InstallType.SHIZUKU_PLAY_STORE -> installer == PLAY_STORE_INSTALLER_PACKAGE

            // The system installer drops a Play Store attribution asked for without privileges on
            // current Android, leaving the attribution of a plain system install
            InstallType.PLAY_STORE -> installer == PLAY_STORE_INSTALLER_PACKAGE ||
                    installerMatchesRecord(InstallType.DEFAULT, installer)

            // A mounted stock app and a user-picked installer can carry any attribution, and Dhizuku
            // leaves that of the device owner, which may be another app by now
            InstallType.MOUNT, InstallType.CUSTOM, InstallType.DHIZUKU -> true

            // Handing the APK to the system installer can leave either Morphe or the installer
            // itself as the attribution, and the Morphe case was already accepted as proof above
            InstallType.DEFAULT -> installer == null ||
                    installer == AOSP_INSTALLER_PACKAGE ||
                    installer == AOSP_INSTALLER_PACKAGE_LEGACY

            // Shizuku runs as the shell user and root as no package at all, so their installs are
            // attributed either to the shell package or to nothing, and anything else replaced it
            InstallType.ROOT, InstallType.SHIZUKU, InstallType.SAVED -> installer == null ||
                    installer == SHELL_INSTALLER_PACKAGE
        }

    /**
     * Whether the installation on the device is newer than the patch record tracking it.
     * An install Morphe made itself keeps the original record, so this is only trusted next
     * to an installer that Morphe would not have set.
     */
    private fun installedAfterPatching(app: InstalledApp, installedPackageInfo: PackageInfo): Boolean {
        val patchedAt = app.patchedAt ?: return false
        return installedPackageInfo.firstInstallTime > patchedAt + INSTALL_TIME_TOLERANCE_MS
    }


    /** Certificates that identify the stock build: the retained original first, then the bundle. */
    private suspend fun referenceSignatureHashes(packageName: String): Set<String> {
        val savedHashes = originalApkRepository.get(packageName)
            ?.let { File(it.filePath) }
            ?.takeIf { it.exists() }
            ?.let(pm::getApkFileSignatureHashes)
            .orEmpty()

        return savedHashes.ifEmpty {
            patchBundleRepository.appMetadata.value[packageName]?.signatures.orEmpty()
        }
    }

    /**
     * Decided in priority order, most reliable first: a mounted install, Morphe's own signing
     * certificate, the saved original's own certificate, the certificates the bundle declares,
     * Morphe's own records, and finally who installed the package.
     */
    private suspend fun patchState(
        packageName: String,
        installedVersion: String?,
        mounted: Boolean,
        tracked: InstalledApp? = null
    ): InstalledPatchState {
        // Checked first because the certificates below describe the stock app while the file
        // that "Use installed APK" would copy is the patched one
        if (mounted) return InstalledPatchState.Patched

        val installedHashes = pm.getInstalledSignatureHashes(packageName)

        // Morphe's signature identifies its own output even when nothing was kept to compare against
        if (installedHashes.any { it in keystoreManager.signingCertificateHashes() }) {
            return InstalledPatchState.Patched
        }

        val referenceHashes = referenceSignatureHashes(packageName)

        if (referenceHashes.isNotEmpty() && installedHashes.isNotEmpty()) {
            return if (installedHashes.none { it in referenceHashes }) {
                InstalledPatchState.Patched
            } else {
                InstalledPatchState.NotPatched
            }
        }

        val record = tracked ?: installedAppRepository.get(packageName)
        if (record != null && installedVersion == record.version) return InstalledPatchState.Patched
        if (pm.isInstalledByPatchManager(packageName)) return InstalledPatchState.Patched

        // A comparison was possible in principle, so an unreadable certificate leaves the
        // state genuinely unknown rather than clean
        return if (referenceHashes.isNotEmpty()) {
            InstalledPatchState.Unknown
        } else {
            InstalledPatchState.NotPatched
        }
    }
}

// Nothing but a patch gives an app another package name, so whatever goes by it is patched
internal val InstalledApp?.isRenamedByPatch: Boolean
    get() = this != null && currentPackageName != originalPackageName

internal data class AppInspectionTarget(
    val packageName: String,
    val versionName: String? = null,
    val applicationFlags: Int? = null
)

internal fun PackageInfo.toInspectionTarget(): AppInspectionTarget =
    AppInspectionTarget(
        packageName = packageName,
        versionName = versionName?.takeUnless { it.isBlank() },
        applicationFlags = applicationInfo?.flags
    )

/**
 * Whether package flags identify an unmodified preinstalled system image app.
 * Such apps reside on read-only partitions and cannot be third-party patched APKs unless mounted.
 */
internal fun isUnmodifiedSystemApp(flags: Int?): Boolean =
    flags != null &&
            (flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
            (flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0

/**
 * Filters installed packages to identify patched builds, using bounded concurrency and fast paths
 * to avoid unnecessary Binder IPC transactions.
 */
internal suspend fun filterPatchedInstalls(
    targets: List<AppInspectionTarget>,
    records: Map<String, InstalledApp>,
    hasSourceApkSignatureMismatch: (String) -> Boolean,
    resolvePatchState: suspend (packageName: String, version: String?, mounted: Boolean, record: InstalledApp?) -> InstalledPatchState,
    semaphore: Semaphore = Semaphore(4)
): Set<String> = coroutineScope {
    targets.map { target ->
        async {
            val packageName = target.packageName
            val record = records[packageName]
            if (record.isRenamedByPatch) return@async packageName

            if (record == null && isUnmodifiedSystemApp(target.applicationFlags)) {
                return@async null
            }

            semaphore.withPermit {
                val mounted = record != null && hasSourceApkSignatureMismatch(packageName)
                val patchState = resolvePatchState(packageName, target.versionName, mounted, record)
                if (patchState == InstalledPatchState.Patched) packageName else null
            }
        }
    }.awaitAll().filterNotNullTo(HashSet())
}
