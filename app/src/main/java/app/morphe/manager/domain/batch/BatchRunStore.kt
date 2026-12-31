/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.batch

import android.content.pm.PackageInfo
import android.util.Log
import app.morphe.manager.util.LOG_TAG
import app.morphe.manager.util.writeTextAtomically
import kotlinx.serialization.json.Json
import java.io.File

/** Keeps how a batch run stands in [file], so its summary outlives the process the run was in. */
internal class BatchRunStore(private val file: File, private val json: Json) {
    /**
     * The run an earlier process left, or null if there is none. Builds deleted since are dropped
     * from it, and the others read again with [readPackage].
     */
    fun read(readPackage: (File) -> PackageInfo?): BatchRunState? {
        if (!file.exists()) return null
        val run = runCatching { json.decodeFromString<BatchRunState>(file.readText()) }
            .onFailure { Log.w(LOG_TAG, "Discarding an unreadable batch run", it) }
            .getOrNull() ?: return null

        return run.copy(
            items = run.items.map { item ->
                val build = item.patchedBuild?.takeIf { it.file.exists() }
                item.copy(patchedBuild = build?.copy(packageInfo = readPackage(build.file)))
            }
        )
    }

    /** Keeps [run] for the next process, or nothing once it is null. */
    fun write(run: BatchRunState?) {
        runCatching {
            if (run == null) file.delete() else file.writeTextAtomically(json.encodeToString(run))
        }.onFailure { Log.w(LOG_TAG, "Could not keep the batch run", it) }
    }
}
