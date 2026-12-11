/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.bundles

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * A source that moved on carries an update for an app unless its changelog says the releases
 * since changed nothing for it, and the changelog is read only when the answer depends on it.
 */
class PatchUpdateOrNullTest {
    private val update = AppPatchUpdate(bundleUid = 7, patchedWithVersion = "1.0.0", availableVersion = "1.1.0")

    private fun updateFor(
        storedVersion: String? = "1.0.0",
        currentVersion: String = "1.1.0",
        solelyForApp: Boolean = false,
        hasChangesForApp: () -> Boolean? = { true }
    ) = patchUpdateOrNull(7, storedVersion, currentVersion, solelyForApp, hasChangesForApp)

    @Test
    fun `a newer source with changes for the app carries an update`() {
        assertEquals(update, updateFor())
    }

    @Test
    fun `a source at the version the app was patched with carries none`() {
        var asked = false
        val result = updateFor(currentVersion = "1.0.0") { asked = true; true }

        assertNull(result)
        // Nothing to refine, so the changelog is left unread
        assertFalse(asked)
    }

    @Test
    fun `a source behind the version the app was patched with carries none`() {
        assertNull(updateFor(storedVersion = "1.2.0"))
    }

    @Test
    fun `releases that changed nothing for the app are not an update`() {
        assertNull(updateFor { false })
    }

    @Test
    fun `an update stands where the changelog cannot tell`() {
        assertEquals(update, updateFor { null })
    }

    @Test
    fun `a source made for the app alone carries every release without asking its changelog`() {
        var asked = false
        val result = updateFor(solelyForApp = true) { asked = true; false }

        assertEquals(update, result)
        assertFalse(asked)
    }
}
