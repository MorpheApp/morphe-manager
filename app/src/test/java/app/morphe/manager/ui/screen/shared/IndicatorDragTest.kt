/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IndicatorDragTest {
    private val slots = mapOf(0 to (0 until 100), 1 to (100 until 300), 2 to (300 until 400))

    @Test
    fun `the indicator goes to the tab with the closest middle`() {
        assertEquals(0, nearestSlot(slots, center = 120f))
        assertEquals(1, nearestSlot(slots, center = 130f))
        assertEquals(2, nearestSlot(slots, center = 900f))
        assertNull(nearestSlot(emptyMap(), center = 0f))
    }

    @Test
    fun `over a tab the indicator takes its span`() {
        slots.values.forEach { assertEquals(it, indicatorSpan(slots.values, center = (it.first + it.last + 1) / 2f)) }
    }

    @Test
    fun `between two tabs the indicator is as wide as the way between them`() {
        assertEquals(50 until 200, indicatorSpan(slots.values, center = 125f))
    }

    @Test
    fun `the indicator stays within the bar`() {
        assertEquals(slots[0], indicatorSpan(slots.values, center = -500f))
        assertEquals(slots[2], indicatorSpan(slots.values, center = 5000f))
        assertNull(indicatorSpan(emptyList(), center = 0f))
    }

    @Test
    fun `tabs laid out from the right are found where they are`() {
        val mirrored = mapOf(0 to (200 until 300), 1 to (100 until 200), 2 to (0 until 100))

        assertEquals(2, nearestSlot(mirrored, center = 10f))
        assertEquals(50 until 150, indicatorSpan(mirrored.values, center = 100f))
    }
}
