/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.util

import android.content.ContentResolver
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.File

/**
 * The file-system path behind a URI, for options the patcher reads by path. Only internal storage
 * and raw Downloads URIs map to one; anything else comes back as the decoded URI.
 */
fun Uri.toFilePath(): String {
    // file:// URIs from the custom file picker - extract the path directly
    if (scheme == "file") return path ?: Uri.decode(toString())

    val docId: String? = when {
        DocumentsContract.isTreeUri(this) ->
            // Child document URI contains the full path; root tree URI contains only the root
            runCatching { DocumentsContract.getDocumentId(this) }
                .recoverCatching { DocumentsContract.getTreeDocumentId(this) }
                .getOrNull()
        else ->
            runCatching { DocumentsContract.getDocumentId(this) }.getOrNull()
    }

    return when {
        // "primary:Download/subfolder" → "/storage/emulated/<user>/Download/subfolder", the user
        // being whoever runs the manager, as a work profile or second user has storage of its own
        docId?.startsWith("primary:") == true ->
            "${Environment.getExternalStorageDirectory().absolutePath}/${docId.removePrefix("primary:")}"
        // "raw:/storage/emulated/0/Download/file" → "/storage/emulated/0/Download/file"
        docId?.startsWith("raw:") == true ->
            docId.removePrefix("raw:")
        else -> Uri.decode(this.toString())
    }
}

/** The name a URI is shown under, or its last path segment where the provider gives none. */
fun Uri.displayName(contentResolver: ContentResolver): String? =
    runCatching {
        contentResolver.query(this, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                val col = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (col != -1 && cursor.moveToFirst()) cursor.getString(col) else null
            }
    }.getOrNull() ?: lastPathSegment

/**
 * Copies the APK behind this URI to a new file in [dir], named [prefix] plus the extension it is
 * shown under. Null when the provider has nothing to read, and a copy cut short is deleted.
 */
fun Uri.copyApkInto(dir: File, prefix: String, contentResolver: ContentResolver): File? {
    val extension = displayName(contentResolver)?.substringAfterLast('.', "apk")?.lowercase() ?: "apk"
    val target = dir.resolve("${prefix}_${System.currentTimeMillis()}.$extension")
    val copied = try {
        // Null when the provider is unavailable, e.g. Samsung storage held back by battery optimization
        contentResolver.openInputStream(this)?.use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
    } catch (e: Exception) {
        target.delete()
        throw e
    }
    if (copied == null || copied == 0L) {
        target.delete()
        return null
    }
    return target
}
