package com.example.defterdar.ui.viewmodel

import org.junit.Assert.assertFalse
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
}
