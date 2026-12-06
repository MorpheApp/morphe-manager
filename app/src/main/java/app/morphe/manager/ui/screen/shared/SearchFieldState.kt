/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/**
 * Toggle and query behind the search fields in dialog and sheet lists. Collapsing always
 * clears the query, so a field the user can no longer reach cannot leave a list filtered.
 */
@Stable
class SearchFieldState internal constructor(initialQuery: String = "") {
    var visible by mutableStateOf(initialQuery.isNotBlank())
        private set

    /** What the field edits, its cursor and selection included. */
    val textField = TextFieldState(initialQuery)

    /** What the field shows, exactly as typed. */
    val text: String get() = textField.text.toString()

    /**
     * The [text] lists are matched against, without the surrounding spaces that a keyboard leaves
     * after a picked suggestion.
     */
    val query: String get() = text.trim()

    /** Whether the query currently narrows the list. */
    val isFiltering: Boolean get() = query.isNotEmpty()

    fun toggle() {
        if (visible) collapse() else visible = true
    }

    fun collapse() {
        textField.clearText()
        visible = false
    }

    internal companion object {
        /** Keeps an open field and its query across a trip to another screen and back. */
        val Saver = listSaver<SearchFieldState, Any>(
            save = { listOf(it.visible, it.text) },
            restore = { (visible, text) ->
                SearchFieldState(text as String).apply { this.visible = visible as Boolean }
            }
        )
    }
}

/**
 * Remembers a [SearchFieldState]. Pair it with [SearchFieldBackHandler] inside the dialog
 * or sheet content to make the back gesture close the field.
 *
 * @param searchable Whether the caller still offers the toggle. Turning it off collapses the field.
 * @param initialQuery Query the field opens with, carried over from a search that led here. Read
 * only when the state is first created, so a restored field keeps what the user made of it.
 */
@Composable
fun rememberSearchFieldState(searchable: Boolean = true, initialQuery: String = ""): SearchFieldState {
    val state = rememberSaveable(saver = SearchFieldState.Saver) { SearchFieldState(initialQuery) }

    LaunchedEffect(searchable) {
        if (!searchable) state.collapse()
    }

    return state
}

/**
 * Routes the back gesture to close [state] before the surrounding dialog or sheet reacts to it.
 *
 * Compose it inside the dialog or sheet content, not next to [rememberSearchFieldState]: the
 * screen under a dialog takes no back while the dialog is open, see [ModalLayer].
 */
@Composable
fun SearchFieldBackHandler(state: SearchFieldState) {
    BackHandler(enabled = state.visible) { state.collapse() }
}

/** The [TitleAction] of a header that opens and closes [state]'s field, see [HeaderBar]. */
@Composable
fun SearchToggleAction(state: SearchFieldState, label: String, enabled: Boolean = true) {
    TitleAction(
        icon = if (state.visible) MaterialSymbols.Rounded.Search_off else MaterialSymbols.Rounded.Search,
        contentDescription = label,
        onClick = { state.toggle() },
        style = TitleActionStyle.Toggle,
        active = state.visible,
        enabled = enabled
    )
}
