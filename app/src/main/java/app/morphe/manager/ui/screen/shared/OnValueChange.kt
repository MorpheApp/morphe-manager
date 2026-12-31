/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot

/**
 * Calls [onChange] with what [value] was before, in the pass that brings the new one. An effect
 * would run a frame later, where a scroll requested for the new value lands visibly late. What
 * [onChange] reads is left out of what the pass is run again for.
 */
@Composable
internal fun <T> OnValueChange(value: T, onChange: (previous: T) -> Unit) {
    val last = remember { mutableListOf(value) }
    val previous = last[0]
    if (previous == value) return
    last[0] = value
    Snapshot.withoutReadObservation { onChange(previous) }
}
