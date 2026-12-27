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

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContract

/**
 * Opens the system screen that lets the user grant the "install unknown apps" permission. That
 * screen reports nothing back, so whoever needs the permission checks it once the user returns.
 */
object RequestInstallAppsContract : ActivityResultContract<String, Unit>() {
    override fun createIntent(context: Context, input: String) =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", input, null))

    override fun parseResult(resultCode: Int, intent: Intent?) = Unit
}
