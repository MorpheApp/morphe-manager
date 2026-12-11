/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.bundles

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** An update turned down is held back for its own source only, and only at the release it was at. */
class SplitPatchUpdatesTest {
    private val first = AppPatchUpdate(bundleUid = 1, patchedWithVersion = "1.0.0", availableVersion = "1.1.0")
    private val second = AppPatchUpdate(bundleUid = 2, patchedWithVersion = "2.0.0", availableVersion = "2.5.0")
    private val updates = mapOf("app.example" to listOf(first, second))

    @Test
    fun `everything is offered while nothing was turned down`() {
        val split = splitPatchUpdates(updates, emptyMap())

        assertEquals(updates, split.offered)
        assertTrue(split.ignored.isEmpty())
    }

    @Test
    fun `turning one source down leaves the other on offer`() {
        val split = splitPatchUpdates(updates, mapOf("app.example" to setOf(first.release)))

        assertEquals(mapOf("app.example" to listOf(second)), split.offered)
        assertEquals(mapOf("app.example" to listOf(first)), split.ignored)
    }

    @Test
    fun `an app with every source turned down is offered nothing`() {
        val split = splitPatchUpdates(updates, mapOf("app.example" to setOf(first.release, second.release)))

        assertTrue(split.offered.isEmpty())
        assertEquals(updates, split.ignored)
    }

    @Test
    fun `a newer release of a source turned down is offered again`() {
        val split = splitPatchUpdates(updates, mapOf("app.example" to setOf("1:1.0.5")))

        assertEquals(updates, split.offered)
        assertTrue(split.ignored.isEmpty())
    }

    @Test
    fun `a release turned down for one app is still offered to another`() {
        val split = splitPatchUpdates(
            updates + ("app.other" to listOf(first)),
            mapOf("app.example" to setOf(first.release))
        )

        assertEquals(listOf(first), split.offered["app.other"])
    }
}
