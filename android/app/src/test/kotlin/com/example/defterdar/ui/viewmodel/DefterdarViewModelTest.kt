package com.example.defterdar.ui.viewmodel

import com.example.defterdar.data.LedgerSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DefterdarViewModelTest {

    @Test
    fun cycleRequestFailure_isDetectedWhenManualSelectionDiffersFromDisplayedSnapshot() {
        assertTrue(
            isCycleRequestForDifferentSnapshot(
                requestedCycleStart = "2026-12-15",
                displayedCycleStart = "2026-11-15",
                automaticCycleStart = "2026-12-15"
            )
        )
    }

    @Test
    fun cycleRequestFailure_isDetectedWhenAutomaticCycleAdvanced() {
        assertTrue(
            isCycleRequestForDifferentSnapshot(
                requestedCycleStart = null,
                displayedCycleStart = "2026-11-15",
                automaticCycleStart = "2026-12-15"
            )
        )
    }

    @Test
    fun cycleRequestFailure_isNotDetectedWhenDisplayedSnapshotMatchesTarget() {
        assertFalse(
            isCycleRequestForDifferentSnapshot(
                requestedCycleStart = "2026-12-15",
                displayedCycleStart = "2026-12-15",
                automaticCycleStart = "2026-12-15"
            )
        )
        assertFalse(
            isCycleRequestForDifferentSnapshot(
                requestedCycleStart = null,
                displayedCycleStart = "2026-12-15",
                automaticCycleStart = "2026-12-15"
            )
        )
    }

    @Test
    fun cycleRequestFailure_isNotDetectedWithoutCycleInformation() {
        assertFalse(
            isCycleRequestForDifferentSnapshot(
                requestedCycleStart = null,
                displayedCycleStart = "",
                automaticCycleStart = null
            )
        )
    }

    @Test
    fun userSwitch_dropsPreviousUsersLedger() {
        val owner = DefterdarUiState(
            snapshot = LedgerSnapshot(viewerUserId = "user_1", walletBalance = 5000.0),
            selectedCycleStart = "2026-11-15",
            privacyInitialized = true
        )
        val partner = stateForUser(owner, "user_2")
        assertEquals("user_2", partner.snapshot.viewerUserId)
        assertEquals(0.0, partner.snapshot.walletBalance, 0.0)
        assertNull(partner.selectedCycleStart)
        assertFalse(partner.privacyInitialized)
        assertSame(owner, stateForUser(owner, "user_1"))
    }
}
