/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import kotlinx.serialization.Serializable

/**
 * What a changelog page shows of the source [uid].
 *
 * @param sinceVersion The version what is new is counted from, or null for the one the source is at.
 */
@Serializable
data class SourceNotes(val uid: Int, val sinceVersion: String? = null)

/**
 * What a changelog page opens on: the notes of each of the [sources], in the order of their tabs.
 *
 * @param packageName Package the app the notes are narrowed to is installed as, or null for
 *   everything that is new in a source.
 */
@Serializable
data class ChangelogRequest(
    val sources: List<SourceNotes>,
    val packageName: String? = null
) {
    /** Everything that is new in the source [uid]. */
    constructor(uid: Int) : this(listOf(SourceNotes(uid)))
}
