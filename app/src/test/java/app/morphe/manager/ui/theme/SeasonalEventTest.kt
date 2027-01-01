/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.theme

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SeasonalEventTest {
    @Test
    fun `an event can run over New Year`() {
        assertNull(SeasonalEvent.on(LocalDate.of(2026, 12, 19)))
        assertEquals(SeasonalEvent.WINTER_HOLIDAYS, SeasonalEvent.on(LocalDate.of(2026, 12, 20)))
        assertEquals(SeasonalEvent.WINTER_HOLIDAYS, SeasonalEvent.on(LocalDate.of(2027, 1, 7)))
        assertNull(SeasonalEvent.on(LocalDate.of(2027, 1, 8)))
    }

    @Test
    fun `a shorter event comes before the one it falls in`() {
        assertEquals(SeasonalEvent.NEW_YEAR, SeasonalEvent.on(LocalDate.of(2026, 12, 31)))
        assertEquals(SeasonalEvent.NEW_YEAR, SeasonalEvent.on(LocalDate.of(2027, 1, 1)))
    }

    @Test
    fun `the last day is the one still ahead`() {
        val lastDay = LocalDate.of(2027, 1, 7)

        assertEquals(lastDay, SeasonalEvent.WINTER_HOLIDAYS.endDate(LocalDate.of(2026, 12, 25)))
        assertEquals(lastDay, SeasonalEvent.WINTER_HOLIDAYS.endDate(lastDay))
        assertEquals(LocalDate.of(2028, 1, 7), SeasonalEvent.WINTER_HOLIDAYS.endDate(LocalDate.of(2027, 1, 8)))
    }
}
