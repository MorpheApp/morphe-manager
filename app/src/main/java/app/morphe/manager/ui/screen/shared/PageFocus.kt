/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusProperties
import androidx.compose.ui.focus.FocusPropertiesModifierNode
import androidx.compose.ui.focus.FocusTargetModifierNode
import androidx.compose.ui.focus.Focusability
import androidx.compose.ui.focus.getFocusedRect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalInputModeManager

/**
 * Has a remote find the page this is applied to as it left it: once the page is [shown] again, the
 * focus goes back to where it stood. A page opened anew has it at its top.
 *
 * It is the place that is kept and not the element in it, as by
 * [focusRestorer][androidx.compose.ui.focus.focusRestorer], since a page covered by another leaves
 * the composition with all its elements.
 *
 * @param beside The page opened from this one that it stays on screen with, if any. The remote is on
 *   that one for as long as it is there.
 */
@Composable
fun Modifier.keepsFocus(shown: Boolean, beside: Any? = null): Modifier {
    val focus = rememberSaveable(saver = PageFocus.Saver) { PageFocus() }
    val inputModeManager = LocalInputModeManager.current
    val inFront = shown && beside == null
    // Kept anew for each page opened beside, as the next one may be opened from another place
    LaunchedEffect(inFront, beside) {
        when {
            !inFront -> focus.keep()
            // A touch would only bring up the keyboard for the first field on the page
            inputModeManager.inputMode == InputMode.Keyboard -> focus.giveBack()
        }
    }
    return then(PageFocusElement(focus))
}

/** The [place] of the focus on a page, the middle of the upper edge of what has it. */
private class PageFocus(private var place: Offset? = null) {
    var node: PageFocusNode? = null

    fun keep() {
        place = node?.focused ?: return
    }

    fun giveBack() {
        val page = node ?: return
        // Anything focused by now is the first thing on the page, which the system puts the focus on
        // once what had it is gone. What stood in the place may be gone too, and all that was under it
        if (place?.let(page::enter) != true && page.focused == null) page.enter()
    }

    companion object {
        val Saver = Saver<PageFocus, Long>(save = { it.place?.packedValue }, restore = { PageFocus(Offset(it)) })
    }
}

private data class PageFocusElement(private val focus: PageFocus) : ModifierNodeElement<PageFocusNode>() {
    override fun create() = PageFocusNode(focus)

    override fun update(node: PageFocusNode) {
        node.focus = focus
        focus.node = node
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "keepsFocus"
    }
}

/** The page as a group of what on it takes focus, which [focus] asks for its place and enters at one. */
private class PageFocusNode(var focus: PageFocus) : DelegatingNode(), FocusPropertiesModifierNode {
    private val group = delegate(FocusTargetModifierNode(focusability = Focusability.Never))
    private var entrance: Offset? = null

    /** Where the focus stands, null while it is not on the page. */
    val focused: Offset? get() = group.getFocusedRect()?.topCenter

    /** Moves the focus to the first element down from [place], or from the top of the page. */
    fun enter(place: Offset? = null): Boolean {
        entrance = place
        return group.requestFocus(FocusDirection.Down).also { entrance = null }
    }

    override fun applyFocusProperties(focusProperties: FocusProperties) {
        entrance?.let { focusProperties.focusRect = Rect(it, Size.Zero) }
    }

    override fun onAttach() {
        focus.node = this
    }

    override fun onDetach() {
        focus.node = null
    }
}
