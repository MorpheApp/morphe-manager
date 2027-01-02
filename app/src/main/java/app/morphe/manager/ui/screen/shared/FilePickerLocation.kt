/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

/**
 * The folder a [FilePickerScreen] shows, null for the list of storages. It starts in [saved], the folder
 * last opened, or in [fallback] while that one is out of reach.
 */
@Stable
internal class FilePickerLocation(private val saved: File?, fallback: File?) {
    var current by mutableStateOf(saved?.takeIf { it.isDirectory } ?: fallback)
        private set

    private var openedByUser = false

    /** Whether the user moved to [dir] and is still there, so it is worth saving. A fallback never is. */
    fun isChosen(dir: File) = openedByUser && dir == current

    fun open(dir: File?) {
        openedByUser = true
        current = dir
    }

    /**
     * Moves to the saved folder if it turns up shortly after opening, unless the user went elsewhere.
     * Storages drop out for a moment when the system restarts the process that serves them.
     *
     * @return Whether it moved.
     */
    suspend fun awaitSaved(): Boolean {
        if (saved == null || current == saved) return false
        repeat(SAVED_FOLDER_CHECKS) {
            delay(SAVED_FOLDER_CHECK_INTERVAL)
            if (openedByUser) return false
            if (saved.isDirectory) {
                current = saved
                return true
            }
        }
        return false
    }
}

private const val SAVED_FOLDER_CHECKS = 4
private val SAVED_FOLDER_CHECK_INTERVAL = 250.milliseconds
