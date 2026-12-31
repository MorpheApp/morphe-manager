/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import androidx.compose.runtime.Immutable

/**
 * A patch of a list with its options. [dimmed] marks one not in effect: no longer
 * described by its source, or with only its options kept.
 */
@Immutable
data class PatchEntry(
    val name: String,
    val options: Map<String, Any?> = emptyMap(),
    val dimmed: Boolean = false
)

/**
 * The patches of one source in a list, with their options.
 *
 * @param version The version of the source they come from, where the list tells it.
 * @param patchCount How many of them are in effect, which the [entries] can outnumber.
 */
@Immutable
data class SourcePatchEntries(
    val uid: Int,
    val name: String,
    val entries: List<PatchEntry>,
    val version: String? = null,
    val patchCount: Int = entries.size
)

/**
 * Entries for stored [keys] with their [options]. Keys are suffixed on duplicate patch names, so each
 * is shown under [displayName] where the source still knows it.
 */
fun patchEntries(
    keys: List<String>,
    options: Map<String, Map<String, Any?>>,
    displayName: (String) -> String? = { null },
    dimmed: (String) -> Boolean = { false }
): List<PatchEntry> = keys.map { key ->
    PatchEntry(
        name = displayName(key) ?: key,
        options = options[key].orEmpty(),
        dimmed = dimmed(key)
    )
}
