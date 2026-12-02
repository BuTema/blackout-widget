package com.artem.blackoutwidget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class WindowTest {
    private val date = LocalDate.of(2026, 12, 2)

    // Power off 22:00-23:00 (hour 23 = "no"), on otherwise.
    private fun day(off: Int) = (1..24).associateWith { if (it == off) "no" else "yes" }

    @Test
    fun windowStartsAtTheCurrentHalfHourAndCrossesMidnight() {
        val days = mapOf(date to day(23), date.plusDays(1) to day(2)) // tomorrow off 01:00-02:00
        val w = ScheduleLogic.window(days, LocalDateTime.of(2026, 12, 2, 21, 40), 12) // 21:30 .. 03:30
        assertEquals(43, w.startSlot)
        assertTrue(w.present.all { it })
        assertTrue(w.on[0]) // 21:30
        assertFalse(w.on[1]) // 22:00
        assertFalse(w.on[2])
        assertTrue(w.on[3]) // 23:00
        assertTrue(w.on[5]) // 00:00 tomorrow
        assertFalse(w.on[7]) // 01:00
        assertTrue(w.on[9]) // 02:00
    }

    @Test
    fun slotsOfAnUnpublishedDayAreAbsent() {
        val w = ScheduleLogic.window(mapOf(date to day(23)), LocalDateTime.of(2026, 12, 2, 22, 0), 12) // 22:00 .. 04:00
        assertEquals(List(4) { true } + List(8) { false }, w.present.toList())
        assertFalse(w.on[8])
    }
}
