/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

/** How much of a manager update has arrived. [bytesTotal] is 0 until the server reports a size. */
data class UpdateDownload(val bytesRead: Long = 0L, val bytesTotal: Long = 0L) {
    /** Share that has arrived, or null for a release streamed without its size. */
    val fraction: Float?
        get() = when {
            bytesTotal > 0L -> (bytesRead.toFloat() / bytesTotal).coerceIn(0f, 1f)
            bytesRead > 0L -> null
            else -> 0f
        }
}
