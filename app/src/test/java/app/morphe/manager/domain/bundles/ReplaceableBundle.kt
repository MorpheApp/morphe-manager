/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.bundles

import java.io.File

/**
 * Lets the next bundle take the place of the installed one on any host. It is kept read-only,
 * and Windows does not move a file over a read-only one the way Android does.
 */
internal fun PatchBundleSource.makeReplaceable() {
    patchesJarFile.setWritable(true)
}

/** Lets the bundles installed in this folder be deleted on any host, as Windows keeps read-only files. */
internal fun File.makeBundlesDeletable() {
    walk().filter { it.isFile }.forEach { it.setWritable(true) }
}
