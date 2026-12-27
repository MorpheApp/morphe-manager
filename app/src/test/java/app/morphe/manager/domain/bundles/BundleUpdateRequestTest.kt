/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.bundles

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BundleUpdateRequestTest {
    private val all = BundleUpdateRequest(BundleUpdateTarget(allEnabled = true))
    private val one = BundleUpdateRequest(BundleUpdateTarget(uids = setOf(1)))

    @Test
    fun `a pass covers one that asks for no more`() {
        assertTrue(all.covers(all))
        assertFalse(one.covers(all))
        assertFalse(one.covers(BundleUpdateRequest(BundleUpdateTarget(uids = setOf(1, 2)))))
    }

    @Test
    fun `a pass held to less does not cover one that is not`() {
        assertFalse(all.copy(onLaunch = true).covers(all))
        assertFalse(all.covers(all.copy(allowUnsafeNetwork = true)))
        assertFalse(all.copy(reportUpToDate = false).covers(all))
        assertTrue(all.covers(all.copy(onLaunch = true, reportUpToDate = false)))
    }

    @Test
    fun `a pass with an effect of its own is never covered`() {
        assertFalse(all.covers(all.copy(force = true)))
        assertFalse(all.covers(all.copy(showMessage = true)))
        assertFalse(all.covers(BundleUpdateRequest(BundleUpdateTarget(custom = { true }))))
    }

    @Test
    fun `merged passes keep every source and stay on the safer network`() {
        val merged = BundleUpdateRequest.merged(
            listOf(one.copy(allowUnsafeNetwork = true, onLaunch = true), BundleUpdateRequest(BundleUpdateTarget(uids = setOf(2)), force = true))
        )
        assertEquals(setOf(1, 2), merged.target.uids)
        assertTrue(merged.force)
        assertFalse(merged.allowUnsafeNetwork)
        assertFalse(merged.onLaunch)
    }
}
