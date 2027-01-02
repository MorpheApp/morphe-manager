/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.annotation.SuppressLint
import android.app.Application
import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.domain.repository.PatchBundleRepository.LocalFileCheck
import app.morphe.manager.util.MppManifest
import app.morphe.manager.util.displayName
import app.morphe.manager.util.isPatchBundle
import app.morphe.manager.util.readMppManifest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import java.io.FileNotFoundException
import java.io.InputStream

/** The file of patches at [uri], opened with Morphe from elsewhere. */
class SourceFileViewModel(
    uri: Uri,
    app: Application,
    patchBundleRepository: PatchBundleRepository
) : ViewModel() {
    /** Null until the file is read. */
    val file: StateFlow<PatchBundleFile?> =
        flow { emit(patchBundleRepository.readBundleFile(app.contentResolver, uri)) }
            .flowOn(Dispatchers.IO)
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)
}

/**
 * A file of patches on the device.
 *
 * @param manifest What the file says of itself, null when it says nothing.
 * @param check What importing it would do.
 */
data class PatchBundleFile(val name: String?, val manifest: MppManifest?, val check: LocalFileCheck)

/** What the file at [uri] holds and what importing it would do, one that cannot be read being no bundle. */
internal suspend fun PatchBundleRepository.readBundleFile(contentResolver: ContentResolver, uri: Uri): PatchBundleFile {
    val name = uri.displayName(contentResolver)
    val manifest = uri.readMppManifest(contentResolver)
    val check = if (!isPatchBundle(name, manifest)) null else runCatching {
        checkLocal(manifest?.name) { contentResolver.openBundleFile(uri) }
    }.getOrNull()
    return PatchBundleFile(name, manifest, check ?: LocalFileCheck.NotBundle)
}

/** Opens [uri] for reading, closed by whoever reads it. */
@SuppressLint("Recycle")
internal fun ContentResolver.openBundleFile(uri: Uri): InputStream =
    openInputStream(uri) ?: throw FileNotFoundException("Unable to open $uri")
