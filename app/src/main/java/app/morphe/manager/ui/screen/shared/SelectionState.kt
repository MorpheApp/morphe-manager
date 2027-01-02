/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

/**
 * The keys of what is picked in a list, and whether the list is being picked from at all, which it
 * can be with nothing picked. Kept while another screen covers the list.
 */
@Stable
class SelectionState<K : Any> internal constructor() {
    private val backing = mutableStateListOf<K>()

    /** Whether the list is being picked from, so that a tap picks a row rather than opens it. */
    var isActive by mutableStateOf(false)

    private var lastPicked by mutableStateOf<K?>(null)

    /** The key picked last, while it still is, whose row the list keeps in sight, see [risesOverPanel]. */
    val latest: K? get() = lastPicked?.takeIf { isActive && contains(it) }

    val keys: List<K> get() = backing
    val size: Int get() = backing.size
    val isEmpty: Boolean get() = backing.isEmpty()
    val isNotEmpty: Boolean get() = backing.isNotEmpty()

    fun contains(key: K): Boolean = key in backing

    fun toggle(key: K) {
        if (backing.remove(key)) return
        backing.add(key)
        lastPicked = key
    }

    /** Toggles [key], which starts a selection where there is none. */
    fun pick(key: K) {
        isActive = true
        toggle(key)
    }

    fun setAll(keys: Collection<K>) {
        backing.clear()
        backing.addAll(keys.distinct())
    }

    fun clear() {
        backing.clear()
    }

    /** Stops picking from the list, with nothing left picked. */
    fun end() {
        isActive = false
        backing.clear()
    }

    /** [action], once done giving the list back from the selection it was for. */
    fun ending(action: () -> Unit): () -> Unit = {
        action()
        end()
    }

    /** Drops the keys the list no longer holds, which ends a selection left with none. */
    fun retain(predicate: (K) -> Boolean) {
        backing.removeAll { !predicate(it) }
        if (backing.isEmpty()) isActive = false
    }
}

/** A [SelectionState] of keys that can be saved, such as names and ids. */
@Composable
fun <K : Any> rememberSelectionState(): SelectionState<K> =
    rememberSaveable(saver = selectionSaver()) { SelectionState() }

// Saved only while the list is picked from, as the keys held on to otherwise belong to a mode that is not saved
private fun <K : Any> selectionSaver() = listSaver<SelectionState<K>, K>(
    save = { if (it.isActive) it.keys.toList() else emptyList() },
    restore = { keys ->
        SelectionState<K>().apply {
            setAll(keys)
            isActive = true
        }
    }
)

/**
 * Scrolls the row out from under the bar its selection docks over the list once it is the one
 * [picked] last, see [SelectionState.latest], and again should the bar grow.
 */
@Composable
fun Modifier.risesOverPanel(picked: Boolean): Modifier {
    val requester = remember { BringIntoViewRequester() }
    val room = if (picked) LocalPageInsets.current.bottom else null
    // A row scrolled back into the list may come in as the one picked, and stays where it is then
    var clearedFor by remember { mutableStateOf(room) }
    LaunchedEffect(room) {
        if (room != null && room != clearedFor) requester.bringIntoView()
        clearedFor = room
    }
    return bringIntoViewRequester(requester)
}
