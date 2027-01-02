/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.util

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.core.net.toUri

/** Opens the system app info screen of [packageName], Morphe's own unless told otherwise. */
fun Context.openAppDetailsSettings(packageName: String = this.packageName) {
    startSettings(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
    )
}

/**
 * Opens the system notification settings for Morphe, where every channel can be tuned on its own.
 * Falls back to app info on OEM builds that drop the dedicated screen.
 */
fun Context.openAppNotificationSettings() {
    val opened = startSettings(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
    )
    if (!opened) openAppDetailsSettings()
}

/** The "Allow management of all files" screen of Morphe. */
@RequiresApi(Build.VERSION_CODES.R)
internal fun Context.allFilesAccessSettingsIntent() =
    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.fromParts("package", packageName, null))

/**
 * Opens [allFilesAccessSettingsIntent], falling back to app info below Android 11 and on builds
 * that drop the screen, as TV and some OEM builds do.
 */
fun Context.openAllFilesAccessSettings() {
    val opened = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && startSettings(allFilesAccessSettingsIntent())
    if (!opened) openAppDetailsSettings()
}

/**
 * Asks the system to exempt Morphe from battery optimization.
 * Patching runs long in a background worker, which Doze would otherwise cut short.
 */
@SuppressLint("BatteryLife")
fun Context.requestIgnoreBatteryOptimizations() {
    startSettings(
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", packageName, null))
    )
}

/**
 * Opens the system "Open by default" screen of [targetPackageName], where its web links are
 * selected. Falls back to the app info screen on builds without it.
 */
fun Context.openAppOpenByDefaultSettings(targetPackageName: String): Boolean {
    val uri = Uri.fromParts("package", targetPackageName, null)
    return (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            startSettings(
                Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, uri)
                    // One UI 4 reads the screen's fragment arguments without a null check and
                    // crashes when the intent carries none, so they are passed as Settings itself does
                    .putExtra(SETTINGS_FRAGMENT_ARGS, Bundle().apply { putString(SETTINGS_ARG_PACKAGE, targetPackageName) })
            )) ||
            startSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
}

/** Extra whose bundle Settings hands the fragment of the screen it opens as arguments. */
private const val SETTINGS_FRAGMENT_ARGS = ":settings:show_fragment_args"

/** Argument the app screens of Settings read their package from. */
private const val SETTINGS_ARG_PACKAGE = "package"

/**
 * Opens the Google Play page of [targetPackageName], where its auto-updates are turned off.
 * Falls back to the web page when no store app takes the link.
 */
fun Context.openPlayStorePage(targetPackageName: String) {
    val opened = startSettings(
        Intent(Intent.ACTION_VIEW, "market://details?id=$targetPackageName".toUri())
            .setPackage(PLAY_STORE_INSTALLER_PACKAGE)
    )
    if (!opened) {
        startSettings(
            Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=$targetPackageName".toUri())
        )
    }
}

private fun Context.startSettings(intent: Intent): Boolean = try {
    startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (_: ActivityNotFoundException) {
    false
}
