/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import app.morphe.manager.R
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.util.BIN_MIMETYPE
import app.morphe.manager.util.LOG_TAG
import app.morphe.manager.util.displayName
import org.koin.compose.koinInject
import java.io.File

/**
 * Asks where a new [mimeType] file goes, offering it under the name it is called with, and hands
 * [onTarget] the place picked. Where the system has no screen to ask on, as on TV, the file is
 * made in Downloads under that name instead, and the user is told what it is called there.
 */
@Composable
fun rememberDocumentSaver(mimeType: String, onTarget: (Uri) -> Unit): (String) -> Unit {
    val context = LocalContext.current
    val isTV = rememberIsAndroidTv()
    val messages: UserMessages = koinInject()
    val currentOnTarget by rememberUpdatedState(onTarget)
    val contract = remember(mimeType) { ActivityResultContracts.CreateDocument(mimeType) }
    val launcher = rememberLauncherForActivityResult(contract) { uri -> uri?.let(currentOnTarget) }

    return remember(isTV, launcher, mimeType) {
        { name ->
            if (isTV || !launcher.tryLaunch(name)) {
                val target = context.newDownloadsFile(name, mimeType)
                if (target == null) {
                    messages.show(R.string.file_saver_downloads_failed)
                } else {
                    // MediaStore can rename the file, as it does to keep names unique
                    val savedName = target.displayName(context.contentResolver) ?: name
                    messages.show(R.string.file_saver_saving_to_downloads, savedName, long = true)
                    currentOnTarget(target)
                }
            }
        }
    }
}

/**
 * A new file in the public Downloads folder, named [name] or a free variant of it. MediaStore
 * needs no storage access from Android 10, older versions write the folder directly.
 */
private fun Context.newDownloadsFile(name: String, mimeType: String): Uri? = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            // A wildcard only says what the save screen lists, MediaStore wants a real type
            put(MediaStore.Downloads.MIME_TYPE, mimeType.takeUnless { '*' in it } ?: BIN_MIMETYPE)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }
        contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
    } else {
        @Suppress("DEPRECATION")
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        dir.mkdirs()
        Uri.fromFile(File(dir, name))
    }
}.onFailure { Log.e(LOG_TAG, "Could not create $name in Downloads", it) }.getOrNull()
