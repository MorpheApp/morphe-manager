/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.ui.viewmodel.Navigator
import java.util.UUID

/** The [Navigator] of the app, for what opens a screen from deep within another, such as a file picker. */
val LocalNavigator = staticCompositionLocalOf<Navigator> { error("Composed outside of the app's navigation") }

/**
 * Opens screens for what they are closed with, the way an activity is launched for a result.
 *
 * @param pending The request of the screen opened, until what it was closed with has been taken.
 */
@Stable
class ScreenForResult<T : Any> internal constructor(
    private val navigator: Navigator,
    pending: MutableState<String?>
) {
    internal var pending by pending

    /** Whether a screen has been opened that has not been answered yet. */
    val isPending: Boolean get() = pending != null

    /** Opens the [screen] made for the request it is given. */
    fun open(screen: (request: String) -> Screen.ForResult<T>) {
        val request = UUID.randomUUID().toString()
        pending = request
        navigator.open(screen(request))
    }
}

/**
 * Hands [onResult] what a screen opened through it closes with. Called exactly once per screen
 * opened, with null where it was left without a result, once the page that opened it is back.
 */
@Composable
fun <T : Any> rememberScreenForResult(onResult: (T?) -> Unit): ScreenForResult<T> {
    val navigator = LocalNavigator.current
    val currentOnResult by rememberUpdatedState(onResult)
    // Saved, as the page is not kept while the screen covers it
    val pending = rememberSaveable { mutableStateOf<String?>(null) }
    val screen = remember(navigator, pending) { ScreenForResult<T>(navigator, pending) }

    screen.pending?.let { request ->
        // The page is composed for a back gesture too, which may leave the screen open after all
        val isOpen = navigator.isOpen(request)
        LaunchedEffect(request, isOpen) {
            if (isOpen) return@LaunchedEffect
            screen.pending = null
            // A request is only ever answered by the screen made for it, whose result is a T
            @Suppress("UNCHECKED_CAST")
            currentOnResult(navigator.takeResult(request) as T?)
        }
    }

    return screen
}

/**
 * Asks about the [subject] on the screen made for it, as soon as there is one, and hands [onAnswer]
 * what that closes with. [onAnswer] settles the [subject], as one still there is asked about again.
 */
@Composable
fun <S : Any, T : Any> AskOnScreen(
    subject: S?,
    screen: (request: String, subject: S) -> Screen.ForResult<T>,
    onAnswer: (T?) -> Unit
) {
    val question = rememberScreenForResult(onAnswer)
    // Read together, as an effect that saw the question end but not its answer settle the subject
    // would ask all over again
    val unasked = subject.takeUnless { question.isPending }
    LaunchedEffect(unasked) {
        if (unasked != null) question.open { request -> screen(request, unasked) }
    }
}
