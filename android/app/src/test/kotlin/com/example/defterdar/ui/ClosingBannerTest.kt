package com.example.defterdar.ui

import com.example.defterdar.data.PreviousClosing
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClosingBannerTest {
    private val prev = PreviousClosing(
        cycleLabel = "15.11.2026 – 14.12.2026",
        cycleEnd = "2026-12-14",
        cycleTotal = 1200.0
    )

    @Test
    fun shownWhenNotDismissedRegardlessOfDay() {
        // Dönem değişiminden 10 gün sonra açan kullanıcı da görür: tarih koşulu yok.
        assertTrue(shouldShowClosingBanner(true, prev, null))
        assertTrue(shouldShowClosingBanner(true, prev, "2026-11-14"))
    }

    @Test
    fun notShownAgainForTheSameCycleAfterDismiss() {
        assertFalse(shouldShowClosingBanner(true, prev, "2026-12-14"))
    }

    @Test
    fun shownAgainForTheNextCycle() {
        val next = prev.copy(cycleEnd = "2027-01-14", cycleLabel = "15.12.2026 – 14.01.2027")
        assertTrue(shouldShowClosingBanner(true, next, "2026-12-14"))
    }

    @Test
    fun hiddenWhenSettingOffOrNothingToShow() {
        assertFalse(shouldShowClosingBanner(false, prev, null))
        assertFalse(shouldShowClosingBanner(true, null, null))
        assertFalse(shouldShowClosingBanner(true, prev.copy(cycleTotal = 0.0, cycleIncome = 0.0), null))
        assertFalse(shouldShowClosingBanner(true, prev.copy(cycleEnd = ""), null))
    }
}
