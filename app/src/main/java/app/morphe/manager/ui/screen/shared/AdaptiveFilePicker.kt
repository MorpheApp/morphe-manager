/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.content.ActivityNotFoundException
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.data.platform.Filesystem
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.util.IMAGE_MIMETYPE
import app.morphe.manager.util.LOG_TAG
import app.morphe.manager.util.WILDCARD_MIMETYPE
import app.morphe.manager.util.decodeSampledBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

/**
 * Folder picker for a folder used by path, as the patcher reads it through the File API. Storage
 * access comes first, then Morphe's own [FilePicker] where it is chosen or on TV, else the system one.
 */
@Composable
fun rememberFolderPickerWithPermission(onFolderPicked: (Uri) -> Unit): () -> Unit =
    rememberFolderPicker(byPath = true, suggestedFolderName = null, onFolderPicked)

/**
 * Folder picker for a folder written through DocumentFile, see `Context.pickedFolder`. The system picker
 * grants such a folder by itself, so storage access is only asked for Morphe's own [FilePicker].
 * [suggestedFolderName] names a folder made in Morphe's own picker until the user types another.
 */
@Composable
fun rememberDocumentFolderPicker(
    suggestedFolderName: String? = null,
    onFolderPicked: (Uri) -> Unit
): () -> Unit = rememberFolderPicker(byPath = false, suggestedFolderName, onFolderPicked)

@Composable
private fun rememberFolderPicker(
    byPath: Boolean,
    suggestedFolderName: String?,
    onFolderPicked: (Uri) -> Unit
): () -> Unit {
    val systemLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri -> uri?.let(onFolderPicked) }

    return rememberPicker(
        systemLauncher = systemLauncher,
        systemInput = null,
        mimeTypes = arrayOf(WILDCARD_MIMETYPE),
        allowFolderSelection = true,
        suggestedFolderName = suggestedFolderName,
        byPath = byPath,
        onResult = { folders -> folders.firstOrNull()?.let(onFolderPicked) }
    )
}

/**
 * File picker that is Morphe's own [FilePicker] where it is chosen or on TV, else the system one.
 * [customPickerMimeTypes] filters the own picker more tightly. [onResult] is called exactly once
 * per launch, with null when nothing was picked, so callers never wait on a finished request.
 */
@Composable
fun rememberAdaptiveFilePicker(
    mimeTypes: Array<String>,
    customPickerMimeTypes: Array<String> = mimeTypes,
    onResult: (Uri?) -> Unit,
    allowFolderSelection: Boolean = false
): () -> Unit = rememberAdaptivePicker(
    mimeTypes = mimeTypes,
    customPickerMimeTypes = customPickerMimeTypes,
    multiple = false,
    allowFolderSelection = allowFolderSelection,
    onResult = { uris -> onResult(uris.firstOrNull()) }
)

/**
 * [rememberAdaptiveFilePicker] for several files at once. [onResult] is called exactly once per
 * launch, with an empty list when nothing was picked.
 */
@Composable
fun rememberAdaptiveMultiFilePicker(
    mimeTypes: Array<String>,
    customPickerMimeTypes: Array<String> = mimeTypes,
    onResult: (List<Uri>) -> Unit
): () -> Unit = rememberAdaptivePicker(
    mimeTypes = mimeTypes,
    customPickerMimeTypes = customPickerMimeTypes,
    multiple = true,
    allowFolderSelection = false,
    onResult = onResult
)

/**
 * [rememberAdaptiveFilePicker] for a single image, decoded off the main thread. [onLoaded] only
 * hears of images that decoded, anything else is reported with a message.
 */
@Composable
fun rememberImagePicker(onLoaded: (Bitmap) -> Unit): () -> Unit {
    val context = LocalContext.current
    val messages = koinInject<UserMessages>()
    val scope = rememberCoroutineScope()
    val currentOnLoaded by rememberUpdatedState(onLoaded)
    val loadFailedMessage = stringResource(R.string.image_load_failed)

    return rememberAdaptiveFilePicker(
        mimeTypes = arrayOf(IMAGE_MIMETYPE),
        onResult = { uri ->
            if (uri == null) return@rememberAdaptiveFilePicker
            scope.launch {
                val bitmap = withContext(Dispatchers.IO) {
                    try {
                        context.contentResolver.decodeSampledBitmap(uri)
                    } catch (e: Exception) {
                        Log.e(LOG_TAG, "Failed to decode image $uri", e)
                        null
                    } catch (e: OutOfMemoryError) {
                        Log.e(LOG_TAG, "Out of memory decoding image $uri", e)
                        null
                    }
                }
                if (bitmap != null) currentOnLoaded(bitmap)
                else messages.show(loadFailedMessage)
            }
        }
    )
}

@Composable
private fun rememberAdaptivePicker(
    mimeTypes: Array<String>,
    customPickerMimeTypes: Array<String>,
    multiple: Boolean,
    allowFolderSelection: Boolean,
    onResult: (List<Uri>) -> Unit
): () -> Unit {
    // Both are always registered so the composable graph stays stable
    val singleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri -> onResult(listOfNotNull(uri)) }
    val multipleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents()
    ) { uris -> onResult(uris) }

    return rememberPicker(
        systemLauncher = if (multiple) multipleLauncher else singleLauncher,
        systemInput = mimeTypes.singleOrNull() ?: WILDCARD_MIMETYPE,
        mimeTypes = customPickerMimeTypes,
        multiple = multiple,
        allowFolderSelection = allowFolderSelection,
        onResult = onResult
    )
}

/**
 * Opens Morphe's own [FilePicker] where it is chosen or on TV, else the system one behind
 * [systemLauncher], which reports to its own callback. Storage access is asked for ahead of the own
 * picker, and ahead of either when what is picked is used [byPath]. [onResult] is empty when
 * nothing was picked.
 */
@Composable
private fun <I> rememberPicker(
    systemLauncher: ActivityResultLauncher<I>,
    systemInput: I,
    mimeTypes: Array<String>,
    multiple: Boolean = false,
    allowFolderSelection: Boolean,
    suggestedFolderName: String? = null,
    byPath: Boolean = false,
    onResult: (List<Uri>) -> Unit
): () -> Unit {
    val context = LocalContext.current
    val fs: Filesystem = koinInject()
    val prefs: PreferencesManager = koinInject()
    val messages: UserMessages = koinInject()
    val isTV = rememberIsAndroidTv()
    val useCustomPicker by prefs.useCustomFilePicker.getAsState()
    val useOwnPicker = useCustomPicker || isTV
    val currentOnResult by rememberUpdatedState(onResult)
    var showOwnPicker by remember { mutableStateOf(false) }

    DialogHost(visible = showOwnPicker) {
        FilePicker(
            mimeTypes = mimeTypes,
            multiple = multiple,
            allowFolderSelection = allowFolderSelection,
            suggestedFolderName = suggestedFolderName,
            onDismiss = {
                showOwnPicker = false
                onResult(emptyList())
            },
            onPicked = { files ->
                showOwnPicker = false
                onResult(files.map(Uri::fromFile))
            }
        )
    }

    val openPicker = {
        if (useOwnPicker) showOwnPicker = true else systemLauncher.launch(systemInput)
    }

    // Every path reports back, including the ones that pick nothing. Callers track which
    // request is pending, and a silent exit would leave that state stuck on the last one
    val (permissionContract, permissionName) = remember { fs.permissionContract() }
    val permissionLauncher = rememberLauncherForActivityResult(permissionContract) { granted ->
        if (granted) openPicker() else onResult(emptyList())
    }

    return remember(systemLauncher, systemInput, useOwnPicker, byPath) {
        {
            when {
                !byPath && !useOwnPicker -> openPicker()
                fs.hasStoragePermission() -> openPicker()
                permissionLauncher.tryLaunch(permissionName) -> Unit
                // Without a screen to allow all-files access on, a file manager can still hand the
                // pick over. One read by path has nothing to fall back on, as it needs the access
                !byPath && systemLauncher.tryLaunch(systemInput) -> Unit
                else -> {
                    messages.showStorageAccessUnavailable(context)
                    currentOnResult(emptyList())
                }
            }
        }
    }
}

/** Launches with [input], false when no activity on the device handles the request. */
internal fun <I> ActivityResultLauncher<I>.tryLaunch(input: I): Boolean = try {
    launch(input)
    true
} catch (_: ActivityNotFoundException) {
    false
}

/** Tells the user how to allow all-files access where the system has no screen for it, as on some TV builds. */
private fun UserMessages.showStorageAccessUnavailable(context: Context) =
    show(R.string.file_picker_storage_access_unavailable, context.packageName, long = true)
