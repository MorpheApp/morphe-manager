/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.clearAndSetSemantics

/**
 * Shows [content] for what it looks like only, such as a preview of a setting: touch, the focus of
 * a remote and accessibility pass it by, while a drag that starts on it still scrolls the page
 * around it.
 *
 * A layer over the content takes the touch, as only the topmost of overlapping siblings is handed
 * it, and consumes nothing, so the content's clicks never fire and its ancestors see every event.
 */
@Composable
fun DisplayOnly(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(modifier = modifier.clearAndSetSemantics {}) {
        CompositionLocalProvider(LocalInputModeManager provides TouchMode, content = { content() })
        Box(
            modifier = Modifier
                .matchParentSize()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) awaitPointerEvent()
                    }
                }
        )
    }
}

/** Tells what stands under it that the screen is only touched, when nothing clickable takes the focus. */
private object TouchMode : InputModeManager {
    override val inputMode get() = InputMode.Touch

    override fun requestInputMode(inputMode: InputMode) = inputMode == InputMode.Touch
}
