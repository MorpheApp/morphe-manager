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
 * system has ended the app in the background, all but the [Screen.Unsaved] ones.
 */
class Navigator(savedState: SavedStateHandle) {
    /** The screens open, the one shown last. The first is always [Screen.Home]. */
    val screens: NavBackStack<Screen> = savedState.restoreScreens() ?: NavBackStack(Screen.Home)

    // What follows an unsaved screen being closed, gone with the app just as that screen is
    private val whenClosed = mutableMapOf<Screen.Unsaved, () -> Unit>()

    // What back from a screen does besides closing it, for as long as that screen is open
    private val backActions = mutableMapOf<Screen, () -> Unit>()

    // What screens were closed with, by request, until it is taken
    private val results = mutableMapOf<String, Any>()

    init {
        savedState.setSavedStateProvider(KEY_SCREENS) {
            val saved = screens.filter { it !is Screen.Unsaved }
            encodeToSavedState(ScreensSerializer, NavBackStack(*saved.toTypedArray()))
        }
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

    /** Opens [screen] as [open] does and calls [onClosed] once it is closed, whatever closes it. */
    fun open(screen: Screen.Unsaved, onClosed: () -> Unit) {
        whenClosed[screen] = onClosed
        open(screen)
    }

    /**
     * Opens [screen] from the main one, in place of what that has open already. A window with the room
     * keeps the main screen beside a page opened from it, where the next one can be picked.
     */
    fun openFromHome(screen: Screen) {
        closeAll { it != screen }
        open(screen)
    }

    /**
     * Opens [screen] right over [under], below any opened over that since, or over the main one where
     * [under] is gone. It comes up once the user is back there, as what loads in the background is not
     * to break into what they are doing.
     */
    fun openOver(under: Screen, screen: Screen) {
        if (screen !in screens) screens.add(screens.indexOf(under).coerceAtLeast(0) + 1, screen)
    }

    /**
     * Opens [screen] in place of the screens [replaced] picks, which are not gone back to. It stands
     * where the first of them stood, or right over [over] where none is open, see [openOver]. What was
     * to follow their closing does not, as they are moved on from rather than closed.
     */
    fun replace(
        screen: Screen,
        over: Screen = screens.last(),
        onClosed: (() -> Unit)? = null,
        replaced: (Screen) -> Boolean
    ) {
        val left = screens.drop(1).filter { it != screen && replaced(it) }
        val under = left.firstOrNull()?.let { screens[screens.indexOf(it) - 1] } ?: over
        left.forEach(whenClosed::remove)
        backActions -= left
        if (onClosed != null && screen is Screen.Unsaved) whenClosed[screen] = onClosed

        // Added before the others leave, as the display is never to find the stack without either
        openOver(under, screen)
        screens.removeAll(left)
    }

    /**
     * Has [action] follow the user going back from [screen], be it by a gesture or a button. Closed for
     * another reason, as when a notification leads elsewhere, the screen goes without it.
     */
    fun onBackFrom(screen: Screen, action: () -> Unit) {
        backActions[screen] = action
    }

    /** Closes [screen] while it is the one shown, so a second tap on it as it leaves closes no other. */
    fun close(screen: Screen) {
        if (screens.last() == screen) back()
    }

    /** Closes [screen] wherever it stands and leaves [result] for whoever opened it. */
    fun <T : Any> closeWith(screen: Screen.ForResult<T>, result: T) {
        if (screen !in screens) return
        results[screen.request] = result
        leave(listOf(screen))
    }

    /** Whether the screen opened for the result of [request] is still open. */
    fun isOpen(request: String): Boolean = screens.any { it is Screen.ForResult<*> && it.request == request }

    /** What the screen of [request] was closed with, handed out once, or null where it was left without. */
    fun takeResult(request: String): Any? = results.remove(request)

    /** Closes every screen [predicate] picks, wherever it stands over the main one. */
    fun closeAll(predicate: (Screen) -> Boolean) = leave(screens.drop(1).filter(predicate))

    /** Goes back from the screen shown, down to the main one. */
    fun back() {
        val shown = screens.drop(1).lastOrNull() ?: return
        val action = backActions[shown]
        leave(listOf(shown))
        action?.invoke()
    }

    /** Closes every screen over the main one. */
    fun backHome() = leave(screens.drop(1))

    /**
     * Closes the screens over the main one to make way for what is asked for from outside the app. A run
     * of the patcher stays under that, as it ends along with its screen.
     */
    fun makeWay() = closeAll { it !is Screen.Patcher }

    private fun leave(left: List<Screen>) {
        screens.removeAll(left)
        backActions -= left
        // The topmost first, as the user would have closed them
        left.asReversed().forEach { whenClosed.remove(it)?.invoke() }
    }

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
