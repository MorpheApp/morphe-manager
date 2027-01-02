/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.morphe.manager.domain.bundles.RemoteUrlCheck
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.domain.repository.PatchBundleRepository.LocalFileCheck
import app.morphe.manager.util.displayName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** What sources are added from: the files picked, and the check a link goes through. */
class AddSourceViewModel(
    app: Application,
    private val patchBundleRepository: PatchBundleRepository
) : ViewModel() {
    private val contentResolver = app.contentResolver
    private var picked by mutableStateOf<List<PickedBundle>>(emptyList())

    /** The files picked so far, see [importedTogether]. */
    val files by derivedStateOf { picked.importedTogether() }

    /** Checks the link [url] the way adding it will, so a refusal shows before that. */
    fun checkLink(url: String): RemoteUrlCheck = patchBundleRepository.checkRemoteUrl(url)

    /** Adds the files at [uris] to the ones picked and reads what importing each would do. */
    fun pickFiles(uris: List<Uri>) {
        val fresh = (uris.toSet() - picked.mapTo(mutableSetOf()) { it.uri }).map { uri ->
            PickedBundle(uri, uri.displayName(contentResolver) ?: uri.toString())
        }
        picked += fresh
        fresh.forEach { file ->
            viewModelScope.launch {
                val read = withContext(Dispatchers.IO) { patchBundleRepository.readBundleFile(contentResolver, file.uri) }
                picked = picked.map {
                    if (it.uri == file.uri) it.copy(bundleName = read.manifest?.name, check = read.check) else it
                }
            }
        }
    }

    fun removeFile(uri: Uri) {
        picked = picked.filterNot { it.uri == uri }
    }
}

/**
 * A file picked to add a source from, with the bundle name its manifest declares and what importing
 * it would do, both null while they are read.
 */
data class PickedBundle(
    val uri: Uri,
    val name: String,
    val bundleName: String? = null,
    val check: LocalFileCheck? = null
) {
    /** Whether importing it adds a source or updates one. */
    val adds: Boolean get() = check is LocalFileCheck.New || check is LocalFileCheck.Update
}

/**
 * These files as they would import together: one landing on the same source as an earlier one adds
 * nothing of its own. Two versions of one new bundle would each add a source, so they go by the
 * bundle name, and the first picked is the one kept.
 */
internal fun List<PickedBundle>.importedTogether(): List<PickedBundle> {
    val targets = mutableSetOf<String>()
    return map { file ->
        val target = when (val check = file.check) {
            is LocalFileCheck.New -> file.bundleName?.lowercase(Locale.US) ?: "uid:${check.uid}"
            is LocalFileCheck.Update -> "uid:${check.uid}"
            else -> null
        }
        if (target == null || targets.add(target)) file else file.copy(check = LocalFileCheck.Duplicate)
    }
}
