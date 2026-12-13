package com.example.defterdar.ui

import com.example.defterdar.data.ExpenseItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FilteredSummaryTest {

    private fun sampleExpense(
        id: String,
        price: Double,
        scope: String = "ortak"
    ) = ExpenseItem(
        id = id,
        receiptId = "",
        date = "2026-12-10",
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

    @Test
    fun computeExpenseFilterSummary_sumsOrtakItemsAndLabelsCorrectly() {
        val items = listOf(
            sampleExpense("1", 120.50, "ortak"),
            sampleExpense("2", 79.50, "ortak")
        )
        val summary = computeExpenseFilterSummary(items, scopeFilter = "ortak")
        assertEquals("Ortak Ev", summary.label)
        assertEquals(200.0, summary.total, 0.0001)
        assertEquals(2, summary.count)

        val text = formatExpenseFilterSummary(summary, privacyMode = false, currency = "TRY")
        assertTrue(text.startsWith("Ortak Ev: "))
        assertTrue(text.contains("200,00"))
        assertTrue(text.endsWith("· 2 işlem"))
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
}
