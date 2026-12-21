package com.example.defterdar.ui

import com.example.defterdar.data.BankDeductionItem
import com.example.defterdar.data.CycleOption
import com.example.defterdar.data.ExpenseItem
import com.example.defterdar.data.IncomeItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilteredSummaryTest {

    private fun sampleExpense(
        id: String,
        price: Double,
        scope: String = "ortak",
        date: String = "2026-12-10"
    ) = ExpenseItem(
        id = id,
        receiptId = "",
        date = date,
        merchant = "BİM",
        merchantTag = "#BİM",
        itemName = "Ürün $id",
        category = "Market",
        totalPrice = price,
        paymentMethod = "Kredi Kartı",
        expenseScope = scope,
        lockScope = false,
        isBag = false,
        isTasOcagi = false,
        groupId = "market",
        groupColor = "#059669",
        groupIcon = ""
    )

    private fun sampleIncome(id: String, amount: Double, date: String) = IncomeItem(
        id = id,
        date = date,
        category = "Maaş",
        title = "Gelir $id",
        amount = amount
    )

    private fun sampleDeduction(id: String, amount: Double, date: String) = BankDeductionItem(
        id = id,
        date = date,
        category = "Kesinti",
        bankName = "Banka",
        title = "Kesinti $id",
        amount = amount
    )

    @Test
    fun recentExpenses_followSelectedCycleAndIncludeBoundaries() {
        val items = listOf(
            sampleExpense("future", 1.0, date = "2036-01-01"),
            sampleExpense("after", 1.0, date = "2027-01-15"),
            sampleExpense("end", 1.0, date = "2027-01-14"),
            sampleExpense("start", 1.0, date = "2026-12-15"),
            sampleExpense("previous", 1.0, date = "2026-12-14"),
            sampleExpense("old", 1.0, date = "2008-01-01")
        )
        assertEquals(listOf("end", "start"), recentCycleExpenses(items, "2026-12-15", "2027-01-14").map { it.id })
        assertEquals(listOf("previous"), recentCycleExpenses(items, "2026-11-15", "2026-12-14").map { it.id })
        assertTrue(recentCycleExpenses(items, "", "").isEmpty())
    }

    @Test
    fun cycleRefresh_keepsManualSelectionAndReturnsToAutomatic() {
        val cycles = listOf(
            CycleOption("2026-11-15", "2026-12-14", "Önceki"),
            CycleOption("2026-12-15", "2027-01-14", "Güncel", isCurrent = true)
        )
        val manual = selectedCycleOrAutomatic("2026-11-15", cycles)
        assertFalse(shouldRefreshCycle("2026-12-15", manual, "2026-11-15", "2026-12-14"))
        val automatic = selectedCycleOrAutomatic("2026-12-15", cycles)
        assertEquals(null, automatic)
        assertFalse(shouldRefreshCycle("2027-01-14", automatic, "2026-12-15", "2027-01-14"))
        assertTrue(shouldRefreshCycle("2027-01-15", automatic, "2026-12-15", "2027-01-14"))
    }

    @Test
    fun computeExpenseFilterSummary_sumsOrtakItemsWithoutCycleDates() {
        val items = listOf(
            sampleExpense("1", 120.50, "ortak", "2026-10-01"),
            sampleExpense("2", 79.50, "ortak", "2026-12-10"),
            sampleExpense("3", 999.0, "sahsi", "2026-12-10")
        )
        val summary = computeExpenseFilterSummary(items, scopeFilter = "ortak")
        assertEquals("Ortak Ev", summary.label)
        assertEquals(200.0, summary.total, 0.0001)
        assertEquals(2, summary.count)
        assertFalse(summary.isCycleScoped)

        val text = formatExpenseFilterSummary(summary, privacyMode = false, currency = "TRY")
        assertTrue(text.startsWith("Ortak Ev: "))
        assertFalse(text.contains("Bu dönem"))
        assertTrue(text.contains("200,00"))
        assertTrue(text.endsWith("· 2 işlem"))
    }

    @Test
    fun computeExpenseFilterSummary_sumsOnlySahsiItems() {
        val items = listOf(
            sampleExpense("1", 75.25, "sahsi", "2026-12-10"),
            sampleExpense("2", 24.75, "sahsi", "2026-12-11"),
            sampleExpense("3", 500.0, "ortak", "2026-12-10")
        )
        val summary = computeExpenseFilterSummary(items, scopeFilter = "sahsi")
        assertEquals("Şahsi", summary.label)
        assertEquals(100.0, summary.total, 0.0001)
        assertEquals(2, summary.count)

        val text = formatExpenseFilterSummary(summary, privacyMode = false, currency = "TRY")
        assertTrue(text.startsWith("Şahsi: "))
        assertTrue(text.contains("100,00"))
        assertTrue(text.endsWith("· 2 işlem"))
    }

    @Test
    fun computeExpenseFilterSummary_excludesOutOfCycleRecordsAndFormatsCyclePrefix() {
        val items = listOf(
            sampleExpense("before", 500.0, "ortak", "2026-11-14"),
            sampleExpense("start", 100.25, "ortak", "2026-11-15"),
            sampleExpense("mid", 49.75, "ortak", "2026-12-01"),
            sampleExpense("end", 50.0, "ortak", "2026-12-14"),
            sampleExpense("after", 999.0, "ortak", "2026-12-15")
        )
        val summary = computeExpenseFilterSummary(
            items = items,
            scopeFilter = "ortak",
            cycleStart = "2026-11-15",
            cycleEnd = "2026-12-14"
        )
        assertEquals("Ortak Ev", summary.label)
        assertEquals(200.0, summary.total, 0.0001)
        assertEquals(3, summary.count)
        assertTrue(summary.isCycleScoped)

        val text = formatExpenseFilterSummary(summary, privacyMode = false, currency = "TRY")
        assertTrue(text.startsWith("Bu dönem - Ortak Ev: "))
        assertTrue(text.contains("200,00"))
        assertTrue(text.endsWith("· 3 işlem"))
    }

    @Test
    fun computeExpenseFilterSummary_handlesEmptyAndPrivacyMode() {
        val summary = computeExpenseFilterSummary(emptyList(), scopeFilter = "sahsi")
        assertEquals("Şahsi", summary.label)
        assertEquals(0.0, summary.total, 0.0001)
        assertEquals(0, summary.count)

        val masked = formatExpenseFilterSummary(summary, privacyMode = true, currency = "TRY")
        assertEquals("Şahsi: XXXXXX ₺ · 0 işlem", masked)
    }

    @Test
    fun computeExpenseFilterSummary_prefersSelectedGroupNameOverScope() {
        val items = listOf(sampleExpense("1", 45.25))
        val summary = computeExpenseFilterSummary(
            items = items,
            scopeFilter = "",
            selectedGroupName = "Market & Gıda",
            onlyWithPhoto = false
        )
        assertEquals("Market & Gıda", summary.label)
        assertEquals(45.25, summary.total, 0.0001)
        assertEquals(1, summary.count)
    }

    @Test
    fun computeIncomesCycleSummary_excludesOutOfCycleIncomesAndDeductions() {
        val incomes = listOf(
            sampleIncome("old", 10000.0, "2026-11-14"),
            sampleIncome("in1", 40000.0, "2026-11-15"),
            sampleIncome("in2", 2500.50, "2026-12-14"),
            sampleIncome("future", 5000.0, "2026-12-15")
        )
        val deductions = listOf(
            sampleDeduction("old", 300.0, "2026-11-10"),
            sampleDeduction("in1", 125.75, "2026-12-01")
        )
        val scoped = computeIncomesCycleSummary(
            incomes = incomes,
            deductions = deductions,
            cycleStart = "2026-11-15",
            cycleEnd = "2026-12-14"
        )
        assertTrue(scoped.isCycleScoped)
        assertEquals(42500.50, scoped.incomeTotal, 0.0001)
        assertEquals(2, scoped.incomeCount)
        assertEquals(125.75, scoped.deductionTotal, 0.0001)
        assertEquals(1, scoped.deductionCount)

        val unscoped = computeIncomesCycleSummary(incomes = incomes, deductions = deductions)
        assertFalse(unscoped.isCycleScoped)
        assertEquals(57500.50, unscoped.incomeTotal, 0.0001)
        assertEquals(4, unscoped.incomeCount)
        assertEquals(425.75, unscoped.deductionTotal, 0.0001)
        assertEquals(2, unscoped.deductionCount)
    }
}
