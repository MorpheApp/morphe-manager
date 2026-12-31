/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.serialization.NavBackStackSerializer
import androidx.savedstate.SavedState
import androidx.savedstate.serialization.decodeFromSavedState
import androidx.savedstate.serialization.encodeToSavedState
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.util.LOG_TAG

/**
 * The screens open. A view model of the activity keeps them, so a notification, a link or a patch
 * flow opens one the way a tap does. They are saved to [savedState], which brings them back once the
 * system has ended the app in the background.
 */
class Navigator(savedState: SavedStateHandle) {
    /** The screens open, the one shown last. The first is always [Screen.Home]. */
    val screens: NavBackStack<Screen> = savedState.restoreScreens() ?: NavBackStack(Screen.Home)

    init {
        savedState.setSavedStateProvider(KEY_SCREENS) { encodeToSavedState(ScreensSerializer, screens) }
    }

    /**
     * Opens [screen] over the others. One already open comes to the front as it is, so a double tap
     * opens it once and a notification stacks no second one over it.
     */
    fun open(screen: Screen) {
        if (screens.last() == screen) return
        screens -= screen
        screens += screen
    }

    /**
     * Opens [screen] right over the main one, under any other open. It comes up once the user is back
     * there, as what loads in the background is not to break into what they are doing.
     */
    fun openOverHome(screen: Screen) {
        if (screen !in screens) screens.add(1, screen)
    }

    /** Closes [screen] while it is the one shown, so a second tap on it as it leaves closes no other. */
    fun close(screen: Screen) {
        if (screens.last() == screen) back()
    }

    /** Closes every screen [predicate] picks, wherever it stands over the main one. */
    fun closeAll(predicate: (Screen) -> Boolean) {
        screens.removeAll { it != Screen.Home && predicate(it) }
    }

    /** Closes the screen shown, down to the main one. */
    fun back() {
        if (screens.size > 1) screens.removeAt(screens.lastIndex)
    }

    /** Closes every screen over the main one. */
    fun backHome() = screens.subList(1, screens.size).clear()

    private companion object {
        const val KEY_SCREENS = "screens"
        val ScreensSerializer = NavBackStackSerializer(Screen.serializer())

        /** The screens left open, or null where none were saved or the app was updated past them since. */
        fun SavedStateHandle.restoreScreens(): NavBackStack<Screen>? {
            val saved = get<SavedState>(KEY_SCREENS) ?: return null
            return runCatching { decodeFromSavedState(ScreensSerializer, saved) }
                .onFailure { Log.w(LOG_TAG, "Failed to restore the open screens", it) }
                .getOrNull()
        }
    }
}
