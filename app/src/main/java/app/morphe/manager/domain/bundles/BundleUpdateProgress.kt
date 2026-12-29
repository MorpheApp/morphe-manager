/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.bundles

/** How far an update of the sources is, or how the last one ended. */
data class BundleUpdateProgress(
    val total: Int,
    val completed: Int,
    val activeNames: List<String> = emptyList(),
    /** Sources being downloaded right now, read in the same pass as [activeNames]. */
    val activeUids: List<Int> = emptyList(),
    val phase: BundleUpdatePhase = BundleUpdatePhase.Checking,
    val bytesRead: Long = 0L,
    val bytesTotal: Long? = null,
    val result: BundleUpdateResult = BundleUpdateResult.None,
    /** Sources of a finished update that could not be checked or downloaded. */
    val failed: Int = 0,
    /** Whether the update says nothing while it only checks, as nothing new may turn up. */
    val quiet: Boolean = false,
)

enum class BundleUpdatePhase {
    Checking,
    Downloading,
    Finalizing,
}

enum class BundleUpdateResult {
    None,           // Update in progress
    Success,        // Successfully updated
    NoUpdates,      // Nothing new in the sources that could be checked
    NoInternet,     // No internet connection
    Error,          // Error occurred
    UpdatesAvailable, // Checked only, the updates found wait in pendingUpdates
}
