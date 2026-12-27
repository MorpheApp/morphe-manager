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
    NoUpdates,      // Already up to date
    NoInternet,     // No internet connection
    Error,          // Error occurred
    UpdatesAvailable, // Checked only, the updates found wait in pendingUpdates
}
