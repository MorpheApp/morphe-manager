/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UpdateDownloadTest {
    @Test
    fun `starts empty rather than unknown`() {
        assertEquals(0f, UpdateDownload().fraction)
    }

    @Test
    fun `is the share of the reported size`() {
        assertEquals(0.25f, UpdateDownload(bytesRead = 25, bytesTotal = 100).fraction)
    }

    @Test
    fun `never passes the whole`() {
        assertEquals(1f, UpdateDownload(bytesRead = 120, bytesTotal = 100).fraction)
    }

    @Test
    fun `is unknown while streaming without a size`() {
        assertNull(UpdateDownload(bytesRead = 25).fraction)
    }
}
