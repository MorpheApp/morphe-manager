/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.util

import app.morphe.manager.patcher.patch.PatchBundleInfo
import app.morphe.manager.patcher.patch.PatchInfo
import java.io.File

/**
 * A path-valued patch option that cannot be used for the run.
 */
data class PathValidationResult(
    val patchName: String,
    val optionKey: String,
    val path: String,
    val reason: Reason
) {
    enum class Reason {
        /** Nothing is at the path anymore, such as a folder the user has deleted. */
        Missing,

        /** The app cannot read the path, either because of its own access or the storage it is on. */
        NotReadable,

        /** The patch does not take what is there, such as a folder without the files it asks for. */
        Rejected
    }
}

/**
 * Every option value that is an absolute path the app cannot use, empty when all of them can be.
 * A path the app can read is still put to the check its option declares in [bundles], as only
 * the patch knows what the path has to hold.
 */
fun validateOptionPaths(
    options: Map<Int, Map<String, Map<String, Any?>>>,
    bundles: Collection<PatchBundleInfo>,
    packageName: String
): List<PathValidationResult> {
    // Patches for different apps can share a name, such as Change header for YouTube and Music,
    // and each declares its own check
    val patchesByBundle = bundles.associate { bundle ->
        bundle.uid to bundle.patches.filter { it.compatibleWith(packageName) }.associateBy(PatchInfo::name)
    }
    val failures = mutableListOf<PathValidationResult>()
    for ((bundleUid, patchOptions) in options) {
        for ((patchName, keyValues) in patchOptions) {
            val declared = patchesByBundle[bundleUid]?.get(patchName)?.options.orEmpty()
            for ((optionKey, value) in keyValues) {
                // Only validate String values that look like absolute paths.
                val raw = value as? String ?: continue
                if (!raw.startsWith("/")) continue

                val file = File(raw)
                val reason = when {
                    file.canRead() -> PathValidationResult.Reason.Rejected.takeIf {
                        declared.firstOrNull { it.key == optionKey }?.accepts(raw) == false
                    }
                    file.exists() -> PathValidationResult.Reason.NotReadable
                    // A deleted folder and one hidden by missing storage access both read as
                    // absent, so the folder it sits in is what tells the two apart
                    isClosedToApp(file.parentFile) -> PathValidationResult.Reason.NotReadable
                    else -> PathValidationResult.Reason.Missing
                } ?: continue

                failures += PathValidationResult(patchName, optionKey, raw, reason)
            }
        }
    }
    return failures
}

/**
 * [this] without the options [failures] names, from every bundle, so the patch falls back to its own
 * default. Emptied bundles stay, as a saved configuration is replaced per bundle.
 */
fun Options.withoutFailingPaths(failures: List<PathValidationResult>): Options {
    if (failures.isEmpty()) return this

    val dropped = failures.mapTo(mutableSetOf()) { it.patchName to it.optionKey }

    return mapValues { (_, patches) ->
        patches.mapValues { (patchName, optionValues) ->
            optionValues.filterKeys { optionKey -> (patchName to optionKey) !in dropped }
        }
    }
}

/** Whether [folder] is there but closed to the app, which is storage it is not allowed into. */
private fun isClosedToApp(folder: File?): Boolean =
    folder != null && folder.exists() && !folder.canRead()
