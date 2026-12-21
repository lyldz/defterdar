package com.example.defterdar.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CycleClockTest {
    @Test
    fun cycleBoundariesMatchServerRule() {
        val cases = listOf(
            Triple("2026-12-14", "2026-11-15", "2026-12-14"),
            Triple("2026-12-15", "2026-12-15", "2027-01-14"),
            Triple("2027-01-14", "2026-12-15", "2027-01-14"),
            Triple("2027-01-15", "2027-01-15", "2027-02-14"),
        )
        for ((today, start, end) in cases) {
            val w = currentCycleWindow(today)
            assertEquals(today, start, w?.start)
            assertEquals(today, end, w?.end)
        }
    }

    @Test
    fun shortMonthStartDayIsClamped() {
        val w = currentCycleWindow("2028-02-29", cycleStartDay = 31)
        assertEquals("2028-02-29", w?.start)
        assertEquals("2028-03-30", w?.end)
    }

    @Test
    fun labelUsesDottedDates() {
        assertEquals("15.12.2026 – 14.01.2027", currentCycleWindow("2026-12-20")?.label)
    }

    @Test
    fun invalidDateGivesNull() {
        assertNull(currentCycleWindow("bozuk"))
    }

    @Test
    fun staleSnapshotInNewCycleIsFlagged() {
        // Sunucuya ulaşılamıyor; ekranda 2026-11-15..2026-12-14 verisi, bugün 2026-12-16
        val warning = staleCycleWarning("2026-12-16", null, "2026-11-15", "2026-12-14", 15)
        assertNotNull(warning)
        assertEquals("2026-12-15", warning?.start)
    }

    @Test
    fun currentSnapshotOrManualSelectionIsNotFlagged() {
        assertNull(staleCycleWarning("2026-12-16", null, "2026-12-15", "2027-01-14", 15))
        assertNull(staleCycleWarning("2026-12-16", "2026-11-15", "2026-11-15", "2026-12-14", 15))
        assertNull(staleCycleWarning("2026-12-16", null, "", "", 15))
    }

    @Test
    fun manualSelectionResetsWhenNewCycleStarts() {
        assertTrue(shouldResetCycleSelection("2026-10-15", "2026-11-15", "2026-12-15"))
        assertFalse(shouldResetCycleSelection("2026-10-15", "2026-11-15", "2026-11-15"))
        assertFalse(shouldResetCycleSelection(null, "2026-11-15", "2026-12-15"))
        assertFalse(shouldResetCycleSelection("2026-10-15", null, "2026-12-15"))
    }
}
