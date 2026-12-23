package com.example.defterdar.ui

import com.example.defterdar.data.LedgerSnapshot
import com.example.defterdar.ui.screens.firstInvalidNumber
import com.example.defterdar.ui.viewmodel.DefterdarUiState
import com.example.defterdar.ui.viewmodel.isCacheUsable
import com.example.defterdar.ui.viewmodel.stateForUser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Uygulama denetiminde düzeltilen davranışların geri gelmemesi için. */
class AuditRegressionTest {
    @Test
    fun pinAutoSubmitsOnlyAtKnownLengthWithSingleUser() {
        assertTrue(shouldAutoSubmitPin(length = 6, savedLength = 6, user2Enabled = false))
        assertFalse(shouldAutoSubmitPin(length = 4, savedLength = 6, user2Enabled = false))
        assertFalse(shouldAutoSubmitPin(length = 4, savedLength = 0, user2Enabled = false))
        assertFalse(shouldAutoSubmitPin(length = 4, savedLength = 4, user2Enabled = true))
    }

    @Test
    fun hiddenCategoriesAreNotOffered() {
        val snapshot = LedgerSnapshot(
            expenseCategories = listOf("Market", "Ulaşım"),
            incomeCategories = listOf("Prim", "Diğer Gelir"),
            deductionCategories = listOf("Masraf", "Faiz"),
            hiddenCategories = listOf("Market", "Prim", "Faiz")
        )
        assertEquals(listOf("Ulaşım"), snapshot.pickableExpenseCategories)
        assertEquals(listOf("Diğer Gelir"), snapshot.pickableIncomeCategories)
        assertEquals(listOf("Masraf"), snapshot.pickableDeductionCategories)
    }

    @Test
    fun cacheIsNotShownForAnotherCycleOrUser() {
        val cached = LedgerSnapshot(viewerUserId = "user_1", cycleStart = "2026-12-15")
        assertTrue(isCacheUsable(cached, "user_1", null))
        assertTrue(isCacheUsable(cached, "user_1", "2026-12-15"))
        assertFalse(isCacheUsable(cached, "user_1", "2026-11-15"))
        assertFalse(isCacheUsable(cached, "user_2", null))
    }

    @Test
    fun newUserDoesNotInheritExpenseScopeFilter() {
        val state = DefterdarUiState(initialExpenseScopeFilter = "sahsi")
        assertEquals("", stateForUser(state, "user_2").initialExpenseScopeFilter)
    }

    @Test
    fun invalidNumericSettingsAreRejected() {
        assertNull(firstInvalidNumber(listOf(Triple("Gün", " 15 ", 1..31))))
        assertEquals("Gün", firstInvalidNumber(listOf(Triple("Gün", "99", 1..31))))
        assertEquals("Kilit", firstInvalidNumber(listOf(Triple("Kilit", "abc", 1..60))))
    }

    @Test
    fun filterSummaryNamesEveryActiveFilter() {
        val summary = computeExpenseFilterSummary(emptyList(), "ortak", "Market", onlyWithPhoto = true)
        assertEquals("Market · Ortak Ev · Fotoğraflı", summary.label)
    }
}
