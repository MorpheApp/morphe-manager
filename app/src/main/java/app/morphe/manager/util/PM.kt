/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/util/PM.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.util

import android.annotation.SuppressLint
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PackageManager.ApplicationInfoFlags
import android.content.pm.PackageManager.NameNotFoundException
import android.content.pm.PackageManager.PackageInfoFlags
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.content.ContextCompat
import androidx.core.content.pm.PackageInfoCompat
import app.morphe.manager.domain.apk.ApkIdentity
import app.morphe.manager.domain.apk.ApkSignatureCache
import app.morphe.patcher.apk.ApkManifest
import app.morphe.patcher.apk.ApkUtils
import app.morphe.patcher.patch.FormFactor
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

@SuppressLint("QueryPermissionsNeeded")
class PM(
    private val app: Application,
    // Certificate extraction verifies the whole archive, so repeating it for every home refresh
    // is the single most expensive thing this class can do
    private val signatureCache: ApkSignatureCache
) {
    private companion object {
        const val TAG = "Morphe PM"

        // Declares the permissions of the platform, whose redeclaration the system drops instead of refusing
        const val PLATFORM_PACKAGE = "android"

        // Other managers whose installs are always patched.
        // Morphe's own id comes from the application at runtime so debug builds are covered too.
        val PATCH_MANAGER_PACKAGES = setOf(
            "app.revanced.manager",
            "app.revanced.manager.flutter",
            "app.rvx.manager",
            "app.rvx.manager.flutter",
            "app.universal.revanced.manager"
        )
    }

    val application: Application get() = app

    /** The name of each package installed, updated or removed while this is collected. */
    val packageChanges: Flow<String> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                intent?.data?.schemeSpecificPart?.let { trySend(it) }
            }
        }
        ContextCompat.registerReceiver(
            app,
            receiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
            },
            // Only the system can send these protected broadcasts, so the receiver never has to
            // be reachable by other apps.
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        awaitClose { app.unregisterReceiver(receiver) }
    }

    fun getPackageInfo(packageName: String, flags: Int = 0): PackageInfo? =
        packageInfo(packageName, flags.toLong())

    @Suppress("DEPRECATION")
    fun getApplicationInfo(packageName: String, flags: Int = 0): ApplicationInfo? =
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                app.packageManager.getApplicationInfo(packageName, ApplicationInfoFlags.of(flags.toLong()))
            else
                app.packageManager.getApplicationInfo(packageName, flags)
        } catch (_: NameNotFoundException) {
            null
        }

    // Also finds packages not installed for this user: in another profile or user, archived, or
    // uninstalled with their data kept, whose signers the system holds all the same. Archived ones
    // are only asked for where the Long flags API exists, which the Int range cannot carry
    private fun knownPackageFlags(flags: Int): Long {
        val archived = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            PackageManager.MATCH_ARCHIVED_PACKAGES
        } else {
            0L
        }
        return (flags or PackageManager.MATCH_UNINSTALLED_PACKAGES).toLong() or archived
    }

    /** [getPackageInfo] that also finds the package where it is not installed for this user. */
    fun getKnownPackageInfo(packageName: String, flags: Int = 0): PackageInfo? =
        packageInfo(packageName, knownPackageFlags(flags))

    @Suppress("DEPRECATION")
    private fun packageInfo(packageName: String, flags: Long): PackageInfo? =
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                app.packageManager.getPackageInfo(packageName, PackageInfoFlags.of(flags))
            } else {
                app.packageManager.getPackageInfo(packageName, flags.toInt())
            }
        } catch (_: NameNotFoundException) {
            null
        }

    private fun getKnownPackagesWithPermissions(): List<PackageInfo> =
        installedPackages(knownPackageFlags(PackageManager.GET_PERMISSIONS))

    /** Who holds [packageName] on this device, or null when the system knows no such package. */
    fun packageOwner(packageName: String): PackageOwner? {
        val info = getKnownPackageInfo(packageName)?.applicationInfo ?: return null
        val archived = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM && info.isArchived
        return when {
            info.isSystemApp -> PackageOwner.SYSTEM
            archived || info.flags and ApplicationInfo.FLAG_INSTALLED != 0 -> PackageOwner.USER
            else -> PackageOwner.ELSEWHERE
        }
    }

    /**
     * The apps other than the one in [apk] that declare a permission it declares while signed unlike it,
     * which the system refuses to install it beside. Removing the app holding a permission hands it to the
     * next one, so each counts. A permission of the platform itself is no conflict.
     *
     * @param apkInfo [apk] read with [PackageManager.GET_PERMISSIONS].
     */
    fun foreignPermissionHolders(apkInfo: PackageInfo, apk: File): List<PackageInfo> {
        val packageName = apkInfo.packageName
        val held = apkInfo.permissions.orEmpty().mapNotNull { permission ->
            permissionHolder(permission.name)
                ?.takeIf { it != packageName && it != PLATFORM_PACKAGE }
                ?.let { permission.name to it }
        }
        if (held.isEmpty()) return emptyList()

        val signer = getArchiveSignature(apk) ?: return emptyList()
        val contested = held.filter { (_, holder) -> getSignature(holder) != signer }.mapTo(HashSet()) { it.first }
        if (contested.isEmpty()) return emptyList()

        return getKnownPackagesWithPermissions().filter { info ->
            info.packageName != packageName &&
                    info.permissions?.any { it.name in contested } == true &&
                    getSignature(info.packageName) != signer
        }
    }

    private fun permissionHolder(permission: String): String? =
        try {
            app.packageManager.getPermissionInfo(permission, 0).packageName
        } catch (_: NameNotFoundException) {
            null
        }

    /**
     * [file] read as a package, its label and icon loadable. [flags] widens what is parsed, which
     * leaves out components by default, as parsing them is the slow part of a large APK.
     */
    fun getPackageInfo(
        file: File,
        flags: Int = PackageManager.GET_META_DATA
    ): PackageInfo? {
        val path = file.absolutePath
        val pkgInfo = app.packageManager.getPackageArchiveInfo(path, flags) ?: return null

        // This is needed in order to load label and icon.
        pkgInfo.applicationInfo?.apply {
            sourceDir = path
            publicSourceDir = path
        }

        return pkgInfo
    }

    /**
     * Package and version of [file] from [packageInfo], or from its manifest when the platform
     * refuses it for requiring a newer Android.
     *
     * @param resolveLabel Whether a read of the manifest also looks up [ApkIdentity.label].
     */
    fun getApkIdentity(
        file: File,
        packageInfo: PackageInfo? = getPackageInfo(file),
        resolveLabel: Boolean = false
    ): ApkIdentity? =
        packageInfo?.let { ApkIdentity(it.packageName, it.versionName, getVersionCode(it)) }
            ?: newerSdkApkIdentity(file, resolveLabel)

    // Only an APK held back by its minimum Android version is read past the platform, so any other
    // file the platform refuses is still not taken for an app
    private fun newerSdkApkIdentity(file: File, resolveLabel: Boolean): ApkIdentity? {
        val manifest = try {
            ApkManifest.of(file, resolveLabel)
        } catch (_: Exception) {
            return null
        }
        val minSdk = manifest.minSdkVersion ?: return null
        if (minSdk <= Build.VERSION.SDK_INT) return null
        return ApkIdentity(manifest.packageName, manifest.versionName, manifest.versionCode, manifest.label)
    }

    /** [getPackageInfo] of [file], failing when the archive cannot be read as an app. */
    fun requirePackageInfo(file: File, flags: Int = PackageManager.GET_META_DATA): PackageInfo =
        checkNotNull(getPackageInfo(file, flags)) { "Failed to load application info" }

    fun getInstalledPackages(flags: Int = 0): List<PackageInfo> = installedPackages(flags.toLong())

    @Suppress("DEPRECATION", "QueryPermissionsNeeded")
    private fun installedPackages(flags: Long): List<PackageInfo> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            app.packageManager.getInstalledPackages(PackageInfoFlags.of(flags))
        } else {
            app.packageManager.getInstalledPackages(flags.toInt())
        }

    fun PackageInfo.label(): String {
        val raw = this.applicationInfo!!.loadLabel(app.packageManager).toString()
        return cleanPackageLabel(raw, this.packageName)
    }

    fun getVersionCode(packageInfo: PackageInfo) = PackageInfoCompat.getLongVersionCode(packageInfo)

    /** The device this is, told by the same features an APK's own form factor is read from. */
    fun deviceFormFactor(): FormFactor = with(app.packageManager) {
        when {
            hasSystemFeature(PackageManager.FEATURE_WATCH) -> FormFactor.WEARABLE
            hasSystemFeature(PackageManager.FEATURE_AUTOMOTIVE) -> FormFactor.AUTOMOTIVE
            hasSystemFeature(PackageManager.FEATURE_LEANBACK) -> FormFactor.TV
            else -> FormFactor.MOBILE
        }
    }

    // A TV build opens only from the TV launcher, yet a phone can still start it
    private fun launchIntent(pkg: String) = with(app.packageManager) {
        getLaunchIntentForPackage(pkg) ?: getLeanbackLaunchIntentForPackage(pkg)
    }

    fun canLaunch(pkg: String) = launchIntent(pkg) != null

    fun launch(pkg: String) = launchIntent(pkg)?.let {
        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        app.startActivity(it)
    }

    fun canInstallPackages() = app.packageManager.canRequestPackageInstalls()

    /**
     * Returns the first signing certificate of [packageName] wherever the system holds it, or null if not found.
     */
    @Suppress("DEPRECATION")
    fun getSignature(packageName: String): Signature? {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        return getKnownPackageInfo(packageName, flags)?.firstSigner()
    }

    /**
     * Returns the first signing certificate of an APK file, or null if not found.
     */
    @Suppress("DEPRECATION")
    fun getArchiveSignature(file: File): Signature? {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        } else {
            PackageManager.GET_SIGNATURES
        }
        return app.packageManager.getPackageArchiveInfo(file.absolutePath, flags)?.firstSigner()
    }

    /** The first certificate the package is signed with, from the signing info where there is one. */
    @Suppress("DEPRECATION")
    private fun PackageInfo.firstSigner(): Signature? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            signingInfo?.apkContentsSigners?.firstOrNull() ?: signatures?.firstOrNull()
        } else {
            signatures?.firstOrNull()
        }

    /**
     * Returns true if the signing certificate of [file] differs from the installed package.
     * Returns false if either signature cannot be read.
     */
    fun hasSignatureMismatch(packageName: String, file: File): Boolean {
        val installed = getSignature(packageName)?.toByteArray() ?: return false
        val archive = getArchiveSignature(file)?.toByteArray() ?: return false
        return !installed.contentEquals(archive)
    }

    /**
     * Extracts SHA-256 certificate fingerprints from the installed [packageName].
     * Returns an empty set if the package is not found or signatures cannot be read.
     * Uses full signing history to handle apps with certificate rotation.
     *
     * Falls back to parsing the APK on disk: the package manager query travels through binder
     * and comes back empty on transaction failures, while the archive is parsed in-process.
     */
    fun getInstalledSignatureHashes(packageName: String): Set<String> {
        val recorded = recordedSignatureHashes(packageName)
        if (recorded.isNotEmpty()) return recorded

        val sourceDir = getApplicationInfo(packageName)?.sourceDir ?: return emptySet()
        return getApkFileSignatureHashes(File(sourceDir))
    }

    /**
     * Returns true if the APK on disk is signed differently from what the system recorded for
     * [packageName]. A mounted install looks exactly like that: the package manager keeps reporting
     * the stock certificate while [ApplicationInfo.sourceDir] is bind-mounted onto the patched APK.
     * Returns false when either side cannot be read, so an unreadable certificate is never a
     * mismatch on its own.
     */
    fun hasSourceApkSignatureMismatch(packageName: String): Boolean {
        val recorded = recordedSignatureHashes(packageName)
        if (recorded.isEmpty()) return false
        val sourceDir = getApplicationInfo(packageName)?.sourceDir ?: return false
        val onDisk = getApkFileSignatureHashes(File(sourceDir))
        return onDisk.isNotEmpty() && onDisk.none { it in recorded }
    }

    /** Certificate fingerprints the package manager holds for [packageName], without disk access. */
    private fun recordedSignatureHashes(packageName: String): Set<String> =
        try {
            getPackageInfo(packageName, signingFlags())?.let(::signatureHashes).orEmpty()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read installed signatures for $packageName", e)
            emptySet()
        }

    /**
     * Package that installed [packageName], or null when unknown.
     * Unlike the installed-app database this survives clearing Morphe's data, so it is the last
     * remaining hint that an app was put there by a patch manager.
     */
    @Suppress("DEPRECATION")
    fun getInstallerPackageName(packageName: String): String? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            app.packageManager.getInstallSourceInfo(packageName).installingPackageName
        else
            app.packageManager.getInstallerPackageName(packageName)
    } catch (e: Exception) {
        Log.e(TAG, "Failed to read install source for $packageName", e)
        null
    }

    /**
     * Whether [packageName] was installed by a patch manager, as those only install patched APKs.
     * Reinstalling from another source (Play, a store, adb) replaces the installer, so this does
     * not linger after the user goes back to the original app.
     */
    fun isInstalledByPatchManager(packageName: String): Boolean =
        isPatchManagerInstaller(getInstallerPackageName(packageName))

    /** [isInstalledByPatchManager] for callers that already resolved the installer. */
    fun isPatchManagerInstaller(installer: String?): Boolean =
        installer != null && (installer == app.packageName || installer in PATCH_MANAGER_PACKAGES)

    /**
     * Extracts SHA-256 certificate fingerprints from an APK file.
     * Returns an empty set if the file cannot be read or has no signatures.
     * Uses full signing history to handle apps with certificate rotation.
     */
    fun getApkFileSignatureHashes(file: File): Set<String> {
        val stamp = signatureCache.stamp(file) ?: return emptySet()
        signatureCache.get(stamp)?.let { return it }

        // Some builds report no signers for an archive they would install, so an empty answer is
        // settled by verifying the archive itself rather than remembered as unsigned
        val hashes = platformSignatureHashes(file).ifEmpty {
            verifiedSignatureHashes(file) ?: return emptySet()
        }
        signatureCache.putIfUnchanged(file, stamp, hashes)
        return hashes
    }

    /** Fingerprints the package manager reports for [file], empty where it reports none. */
    private fun platformSignatureHashes(file: File): Set<String> = try {
        app.packageManager.getPackageArchiveInfo(file.absolutePath, signingFlags())
            ?.let(::signatureHashes)
            .orEmpty()
    } catch (e: Exception) {
        Log.e(TAG, "Failed to read APK file signatures", e)
        emptySet()
    }

    /**
     * Fingerprints of [file] once it verifies as this device checks it on install. Empty for an
     * archive that does not verify, and null for one that could not be read, which is not worth
     * remembering.
     */
    private fun verifiedSignatureHashes(file: File): Set<String>? =
        ApkUtils.verifiedSigningCertificates(file, Build.VERSION.SDK_INT)
            ?.mapTo(mutableSetOf()) { it.encoded.sha256Fingerprint() }

    /**
     * Parsed [file] when it is the signed APK the record describes, or null otherwise.
     *
     * A path alone is not a usable saved copy: an interrupted write, corrupt archive or a file
     * left behind by another package or version must not enable install, export or mount actions,
     * and must never stand in as the certificate that proves an install is the patched build.
     *
     * The identity is read from the manifest alone, so an archive that is not the recorded
     * artifact is rejected before its certificate is ever extracted.
     */
    fun readSavedApkInfo(file: File, version: String, vararg packageNames: String): PackageInfo? {
        if (!file.isFile) return null
        return try {
            val info = app.packageManager.getPackageArchiveInfo(file.absolutePath, 0) ?: return null

            val matches = matchesSavedApkRecord(
                archivePackageName = info.packageName,
                archiveVersionName = info.versionName,
                trackedPackageNames = packageNames.asList(),
                trackedVersion = version,
                isSigned = { getApkFileSignatureHashes(file).isNotEmpty() }
            )
            if (!matches) return null

            // Needed by callers that read the label or icon straight off the archive
            info.applicationInfo?.apply {
                sourceDir = file.absolutePath
                publicSourceDir = file.absolutePath
            }
            info
        } catch (e: Exception) {
            Log.e(TAG, "Failed to validate APK file: ${file.absolutePath}", e)
            null
        }
    }

    /** SHA-256 certificate fingerprints of an already parsed [packageInfo]. */
    private fun signatureHashes(packageInfo: PackageInfo): Set<String> =
        packageInfo.extractSignatures()?.toSha256Hashes().orEmpty()

    @Suppress("DEPRECATION")
    private fun signingFlags() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
        PackageManager.GET_SIGNING_CERTIFICATES
    else
        PackageManager.GET_SIGNATURES

    @Suppress("DEPRECATION")
    private fun PackageInfo.extractSignatures(): Array<Signature>? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = signingInfo ?: return null
            if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners
            else signingInfo.signingCertificateHistory
        } else {
            signatures
        }
    }

    private fun Array<Signature>.toSha256Hashes(): Set<String> =
        mapTo(mutableSetOf()) { it.toByteArray().sha256Fingerprint() }
}

/**
 * Whether a label is an identifier the app never meant to show, rather than a name it chose.
 *
 * Apps without a real label fall back to their package or a launcher class, and only those are
 * worth reducing to a last segment. A brand that simply contains a dot must survive, so a dotted
 * label only qualifies with the shape of a package: no spaces, three or more segments that each
 * start with a letter or underscore, and a lowercase top-level domain in front.
 */
private fun looksLikeIdentifierLabel(label: String, packageName: String): Boolean {
    if (label.any(Char::isWhitespace)) return false
    if (packageName.isNotEmpty() && label.contains(packageName)) return true
    val segments = label.split('.')
    if (segments.size < 3) return false
    if (!segments.all(::isIdentifierSegment)) return false
    return segments.first().none(Char::isUpperCase)
}

private fun isIdentifierSegment(segment: String): Boolean {
    val first = segment.firstOrNull() ?: return false
    return (first.isLetter() || first == '_') && segment.all { it.isLetterOrDigit() || it == '_' }
}

/**
 * Reduces a launcher label to the part worth showing.
 * Kept free of Android APIs so the identifier rules can be tested directly.
 */
internal fun cleanPackageLabel(raw: String, packageName: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return trimmed
    if (!looksLikeIdentifierLabel(trimmed, packageName)) return trimmed

    val base = trimmed.substringAfterLast('.')
    val withoutSuffix = base.removeSuffix("Application")
    val candidate = withoutSuffix.ifBlank { base }
    return candidate.ifBlank { trimmed }
}

/**
 * Whether a parsed archive is the artifact a saved-APK record describes.
 *
 * The version is compared rather than inferred from the file name: the patcher persists the
 * version it produced both as the record's version and in the retained file name, so an archive
 * that reports a different one is not the build the record was written for. Accepting it would
 * hand its certificate to the tracked-install check as proof that an install is patched.
 *
 * [isSigned] is evaluated last and only when the identity already matches, because reading a
 * certificate means verifying the entire archive.
 */
internal fun matchesSavedApkRecord(
    archivePackageName: String?,
    archiveVersionName: String?,
    trackedPackageNames: Collection<String>,
    trackedVersion: String,
    isSigned: () -> Boolean
): Boolean =
    archivePackageName in trackedPackageNames &&
            archiveVersionName == trackedVersion &&
            isSigned()

/** Lowercase hex of these bytes, the form every digest and fingerprint here is compared in. */
private fun ByteArray.toHex(): String = joinToString("") { byte -> "%02x".format(byte) }

/** SHA-256 fingerprint of an encoded certificate, alike from the platform, the APK signer or a keystore. */
fun ByteArray.sha256Fingerprint(): String = MessageDigest.getInstance("SHA-256").digest(this).toHex()

/**
 * A short form of a [sha256Fingerprint] for people to compare, its first 8 bytes in groups of
 * four. The same form `PatchBundleSignature.fingerprint` gives a patch bundle key, which hashes
 * the key itself first, so the two read alike side by side.
 */
fun shortFingerprint(fingerprint: String): String = fingerprint.take(16).chunked(4).joinToString(" ")

/** Reads this stream to its end, handing each chunk to [onChunk] as it goes, and returns its SHA-256. */
inline fun InputStream.sha256Digest(onChunk: (buffer: ByteArray, read: Int) -> Unit = { _, _ -> }): ByteArray {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(256 * 1024)
    while (true) {
        val read = read(buffer)
        if (read == -1) break
        digest.update(buffer, 0, read)
        onChunk(buffer, read)
    }
    return digest.digest()
}

/** SHA-256 of this file, or null when it cannot be read. Stops reading as soon as its caller is canceled. */
suspend fun File.sha256OrNull(): String? {
    if (!isFile) return null
    return try {
        inputStream().use { input -> input.sha256Digest { _, _ -> currentCoroutineContext().ensureActive() } }.toHex()
    } catch (_: IOException) {
        null
    }
}

/** Opens the system screen that lets the user grant the "install unknown apps" permission. */
object RequestInstallAppsContract : ActivityResultContract<String, Boolean>(), KoinComponent {
    private val pm: PM by inject()
    override fun createIntent(context: Context, input: String) =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", input, null))

    override fun parseResult(resultCode: Int, intent: Intent?): Boolean {
        return pm.canInstallPackages()
    }
}

/**
 * Whether the app ships on the system image. An update keeps it one, as uninstalling only goes back
 * to the copy on the image, so a package of another signer can never take its place.
 */
val ApplicationInfo.isSystemApp: Boolean get() = flags and ApplicationInfo.FLAG_SYSTEM != 0

/** Who holds a package on this device, which decides whether uninstalling it here makes way for another signer. */
enum class PackageOwner {
    /** Installed or archived for this user, which uninstalling here removes. */
    USER,

    /** Shipped on the system image, which no uninstall removes. */
    SYSTEM,

    /** Installed only in another profile or user, or uninstalled with its data kept. */
    ELSEWHERE
}
