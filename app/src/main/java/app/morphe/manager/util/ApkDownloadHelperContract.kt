/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.util

import android.content.ComponentName
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build

/**
 * Public intent contract for optional third-party APK download helpers.
 *
 * Morphe only describes the original APK it needs. The helper owns provider lookup,
 * download UI, and file sharing, then returns either the downloaded archive or a request to use
 * the package that the user installed outside Morphe.
 *
 * A helper declares an exported activity with an intent filter for
 * `ACTION_DOWNLOAD_ORIGINAL_APK` and [Intent.CATEGORY_DEFAULT]. It answers with
 * [android.app.Activity.RESULT_OK]. File results put the archive in `Intent.setData` and grant
 * read access via [Intent.FLAG_GRANT_READ_URI_PERMISSION]. Installed-app results set
 * [EXTRA_RESULT_USE_INSTALLED_APP] and [EXTRA_RESULT_PACKAGE_NAME], after which Morphe re-checks
 * the installed package before patching.
 *
 * Requests go to the explicit component the user picked, and everything a helper returns still
 * runs through the normal package, version and signature checks. A helper is a download
 * convenience, never a trusted source.
 */
object ApkDownloadHelperContract {
    const val ACTION_DOWNLOAD_ORIGINAL_APK = "app.morphe.manager.action.DOWNLOAD_ORIGINAL_APK"

    /**
     * Bumped whenever the extras below change in a way helpers have to react to.
     * Version 2 added the installed-app result, so a helper can tell whether Morphe accepts one.
     * Version 3 added [EXTRA_FORM_FACTOR], [EXTRA_DEVICE_VERSION_CODE], [EXTRA_MIN_SDK],
     * [EXTRA_APP_COLOR] and [EXTRA_WEB_SEARCH_URL].
     */
    const val PROTOCOL_VERSION = 3

    const val EXTRA_PROTOCOL_VERSION = "app.morphe.manager.extra.PROTOCOL_VERSION"

    /**
     * Informational only. Any app can send this action, so a helper that gates on who asked has to
     * read `Activity.getCallingPackage()` instead of trusting this value.
     */
    const val EXTRA_CALLER_PACKAGE = "app.morphe.manager.extra.CALLER_PACKAGE"

    const val EXTRA_PACKAGE_NAME = "app.morphe.manager.extra.PACKAGE_NAME"
    const val EXTRA_APP_NAME = "app.morphe.manager.extra.APP_NAME"

    /**
     * Accent color of the app as the patch bundle declares it, as an `int` in 0xAARRGGBB form with
     * full alpha, ready to use as an Android color. Absent when the bundle declares none. Lets a
     * helper theme its screen to match the app Morphe shows.
     */
    const val EXTRA_APP_COLOR = "app.morphe.manager.extra.APP_COLOR"

    /** Version the user asked for. Absent when any compatible version will do. */
    const val EXTRA_VERSION_NAME = "app.morphe.manager.extra.VERSION_NAME"

    /** Build codes of [EXTRA_VERSION_NAME] as a `long[]`. Empty when the bundle declares none. */
    const val EXTRA_VERSION_CODES = "app.morphe.manager.extra.VERSION_CODES"

    /**
     * Build code of [EXTRA_VERSION_NAME] for the first of [EXTRA_SUPPORTED_ABIS] the bundle
     * declares one for, as a `long`. Absent when it declares none, in which case any of
     * [EXTRA_VERSION_CODES] may be right. Providers list one build per ABI, so this is the one
     * that runs on the device.
     */
    const val EXTRA_DEVICE_VERSION_CODE = "app.morphe.manager.extra.DEVICE_VERSION_CODE"

    /**
     * Lowest Android API level [EXTRA_VERSION_NAME] runs on, as an `int`, as the bundle declares
     * it. Absent when it declares none. A helper can use it to skip a build the device cannot
     * install, which Morphe would otherwise reject after the download.
     */
    const val EXTRA_MIN_SDK = "app.morphe.manager.extra.MIN_SDK"

    /** Other version names Morphe can patch, for when the requested one is no longer available. */
    const val EXTRA_COMPATIBLE_VERSION_NAMES = "app.morphe.manager.extra.COMPATIBLE_VERSION_NAMES"

    /** Device ABIs in preference order, mirroring [Build.SUPPORTED_ABIS]. */
    const val EXTRA_SUPPORTED_ABIS = "app.morphe.manager.extra.SUPPORTED_ABIS"

    /** Archive format the patch bundle expects, one of the `FILE_TYPE_` constants. */
    const val EXTRA_FILE_TYPE = "app.morphe.manager.extra.FILE_TYPE"

    /**
     * Device the build of the app is for, one of the `FORM_FACTOR_` constants. Always present,
     * and [FORM_FACTOR_MOBILE] when the patch bundle does not name one. Providers list builds
     * for TV, wearables and cars apart from the phone build, so a helper that ignores this can
     * hand back the wrong one.
     */
    const val EXTRA_FORM_FACTOR = "app.morphe.manager.extra.FORM_FACTOR"

    /** Whether a split archive is acceptable. False when the bundle requires a plain APK. */
    const val EXTRA_ALLOW_SPLIT_ARCHIVE = "app.morphe.manager.extra.ALLOW_SPLIT_ARCHIVE"

    /**
     * Informational hint that the unpatched app still has to be installed for a mount install.
     * Morphe performs that installation itself; a helper may only hand the user to an app store.
     */
    const val EXTRA_STOCK_INSTALL_REQUIRED = "app.morphe.manager.extra.STOCK_INSTALL_REQUIRED"

    /**
     * Plain search engine query for the app, with nothing narrowing it to a build. Meant as the
     * last resort when [EXTRA_WEB_SEARCH_URL] leads nowhere.
     */
    const val EXTRA_FALLBACK_WEB_URL = "app.morphe.manager.extra.FALLBACK_WEB_URL"

    /**
     * Morphe's web-search URL for the requested build, the one Morphe opens itself. It names the
     * build code for the device ABI and the form factor where the bundle declares them, and
     * answers with a redirect to a download page, so a helper has to follow redirects. Always
     * present. Prefer it to [EXTRA_FALLBACK_WEB_URL].
     */
    const val EXTRA_WEB_SEARCH_URL = "app.morphe.manager.extra.WEB_SEARCH_URL"

    // Archive formats for EXTRA_FILE_TYPE. Kept separate from APK_EXTENSIONS because helpers are
    // built against these strings, so they must stay stable even if Morphe accepts new extensions
    const val FILE_TYPE_APK = "apk"
    const val FILE_TYPE_APKM = "apkm"
    const val FILE_TYPE_APKS = "apks"
    const val FILE_TYPE_XAPK = "xapk"

    // Device types for EXTRA_FORM_FACTOR. Spelled out for the same reason as the file types
    const val FORM_FACTOR_MOBILE = "mobile"
    const val FORM_FACTOR_TV = "tv"
    const val FORM_FACTOR_WEARABLE = "wearable"
    const val FORM_FACTOR_AUTOMOTIVE = "automotive"

    /**
     * Set by a helper that handed the user to an app store instead of downloading a file,
     * asking Morphe to continue from the package the user installed there.
     */
    const val EXTRA_RESULT_USE_INSTALLED_APP = "app.morphe.manager.extra.RESULT_USE_INSTALLED_APP"

    /** The package an installed-app result refers to. Must be the one Morphe asked for. */
    const val EXTRA_RESULT_PACKAGE_NAME = "app.morphe.manager.extra.RESULT_PACKAGE_NAME"

    /** An installed activity that can serve [ACTION_DOWNLOAD_ORIGINAL_APK]. */
    data class Helper(
        val componentName: ComponentName,
        val label: String
    )

    /**
     * Installed helpers, sorted by label so the picker order stays stable.
     *
     * Queries PackageManager, so call it off the main thread.
     */
    fun findHelpers(context: Context): List<Helper> {
        val intent = Intent(ACTION_DOWNLOAD_ORIGINAL_APK).addCategory(Intent.CATEGORY_DEFAULT)
        val packageManager = context.packageManager

        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentActivities(
                intent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }

        return resolved
            .mapNotNull { info ->
                val activity = info.activityInfo ?: return@mapNotNull null
                Helper(
                    componentName = ComponentName(activity.packageName, activity.name),
                    label = info.loadLabel(packageManager).toString().asHelperLabel(activity.packageName)
                )
            }
            .sortedBy { it.label.lowercase() }
    }

    private const val MAX_LABEL_LENGTH = 50
    private val LABEL_WHITESPACE = Regex("\\s+")

    /**
     * Bounds the name a helper gave itself, because the picker weighs it against a warning that an
     * oversized label would push out of view. Falls back to [packageName] when nothing is left.
     */
    private fun String.asHelperLabel(packageName: String): String {
        val collapsed = replace(LABEL_WHITESPACE, " ").trim()
        return when {
            collapsed.isEmpty() -> packageName
            collapsed.length > MAX_LABEL_LENGTH -> collapsed.take(MAX_LABEL_LENGTH).trimEnd() + "…"
            else -> collapsed
        }
    }

    fun createRequestIntent(
        component: ComponentName,
        callerPackage: String,
        packageName: String,
        appName: String,
        appColor: Int?,
        versionName: String?,
        versionCodes: LongArray,
        deviceVersionCode: Long?,
        minSdk: Int?,
        compatibleVersionNames: List<String>,
        supportedAbis: Array<String>,
        formFactor: String,
        fileType: String?,
        allowSplitArchive: Boolean,
        stockInstallRequired: Boolean,
        webSearchUrl: String,
        fallbackWebUrl: String
    ) = Intent(ACTION_DOWNLOAD_ORIGINAL_APK).apply {
        setComponent(component)
        addCategory(Intent.CATEGORY_DEFAULT)
        putExtra(EXTRA_PROTOCOL_VERSION, PROTOCOL_VERSION)
        putExtra(EXTRA_CALLER_PACKAGE, callerPackage)
        putExtra(EXTRA_PACKAGE_NAME, packageName)
        putExtra(EXTRA_APP_NAME, appName)
        appColor?.let { putExtra(EXTRA_APP_COLOR, it) }
        versionName?.let { putExtra(EXTRA_VERSION_NAME, it) }
        putExtra(EXTRA_VERSION_CODES, versionCodes)
        deviceVersionCode?.let { putExtra(EXTRA_DEVICE_VERSION_CODE, it) }
        minSdk?.let { putExtra(EXTRA_MIN_SDK, it) }
        putStringArrayListExtra(EXTRA_COMPATIBLE_VERSION_NAMES, ArrayList(compatibleVersionNames))
        putExtra(EXTRA_SUPPORTED_ABIS, supportedAbis)
        putExtra(EXTRA_FORM_FACTOR, formFactor)
        fileType?.let { putExtra(EXTRA_FILE_TYPE, it) }
        putExtra(EXTRA_ALLOW_SPLIT_ARCHIVE, allowSplitArchive)
        putExtra(EXTRA_STOCK_INSTALL_REQUIRED, stockInstallRequired)
        putExtra(EXTRA_WEB_SEARCH_URL, webSearchUrl)
        putExtra(EXTRA_FALLBACK_WEB_URL, fallbackWebUrl)
    }

    /**
     * The archive a helper handed back, or null when it answered with anything else.
     *
     * Only `content://` is accepted. A `file://` answer would make Morphe read a path under its
     * own UID on behalf of the helper, which the contract never asks for.
     */
    fun resultUri(intent: Intent?): Uri? =
        intent?.data?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT }

    /**
     * Whether the helper granted read access to what it returned.
     *
     * Reported separately from [resultUri] so a helper that forgets the flag gets a message
     * naming the real cause, instead of a generic read failure the user cannot act on.
     */
    fun grantsReadAccess(intent: Intent?): Boolean =
        intent != null && intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0

    /** Whether the helper answered with an installed app rather than a file. */
    fun isInstalledAppResult(intent: Intent?): Boolean =
        intent != null && intent.getBooleanExtra(EXTRA_RESULT_USE_INSTALLED_APP, false)

    /**
     * The package an installed-app result names, or null when the helper named none.
     *
     * Read only after [isInstalledAppResult], so a helper that sets the flag without a package
     * gets a message naming the real cause instead of one about a missing file.
     */
    fun resultInstalledPackageName(intent: Intent?): String? =
        intent?.getStringExtra(EXTRA_RESULT_PACKAGE_NAME)?.takeIf { it.isNotBlank() }
}
