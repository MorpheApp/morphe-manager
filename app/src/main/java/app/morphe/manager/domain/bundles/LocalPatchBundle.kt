/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/domain/bundles/LocalPatchBundle.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.domain.bundles

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class LocalPatchBundle(
    name: String,
    uid: Int,
    displayName: String?,
    createdAt: Long?,
    updatedAt: Long?,
    error: Throwable?,
    directory: File,
    enabled: Boolean
) : PatchBundleSource(name, uid, displayName, createdAt, updatedAt, error, directory, enabled) {
    override val patchSourceEntry: String get() = localPatchSourceEntry(name)

    /** Installs the bundle in [file], which is moved away where it can be and copied where it cannot. */
    suspend fun replace(file: File) = withContext(Dispatchers.IO) {
        if (!moveIntoPlace(file, IMPORT_CONTEXT)) {
            installPatchBundle(IMPORT_CONTEXT) { staging -> file.copyTo(staging, overwrite = true) }
        }
    }

    override fun copy(
        error: Throwable?,
        name: String,
        displayName: String?,
        createdAt: Long?,
        updatedAt: Long?,
        enabled: Boolean
    ) = LocalPatchBundle(
        name,
        uid,
        displayName,
        createdAt,
        updatedAt,
        error,
        directory,
        enabled
    )

    private companion object {
        const val IMPORT_CONTEXT = "Importing patch bundle"
    }
}
