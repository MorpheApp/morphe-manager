/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import kotlin.test.Test
import kotlin.test.assertEquals

class ListReorderTest {
    private val order = listOf(1, 2, 3, 4, 5)

    @Test
    fun `an item moves to its new place`() {
        assertEquals(listOf(2, 3, 1, 4, 5), order.moved(0, 2))
        assertEquals(order, order.moved(0, 5))
        assertEquals(order, order.moved(-1, 2))
    }

    @Test
    fun `items out of scope keep their places`() {
        assertEquals(listOf(5, 2, 1, 4, 3), order.movedWithin(setOf(1, 3, 5), 2, 0))
        assertEquals(listOf(5, 1, 2, 3, 4), order.movedWithin(null, 4, 0))
    }
}
