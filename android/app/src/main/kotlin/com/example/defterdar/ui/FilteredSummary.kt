package com.example.defterdar.ui

import com.example.defterdar.data.BankDeductionItem
import com.example.defterdar.data.CycleOption
import com.example.defterdar.data.ExpenseItem
import com.example.defterdar.data.IncomeItem

data class ExpenseFilterSummary(
    val label: String,
    val total: Double,
    val count: Int,
    val isCycleScoped: Boolean = false
)

data class IncomesCycleSummary(
    val incomeTotal: Double,
    val incomeCount: Int,
    val deductionTotal: Double,
    val deductionCount: Int,
    val isCycleScoped: Boolean = false
)

internal fun isDateInCycle(date: String, cycleStart: String, cycleEnd: String): Boolean {
    if (cycleStart.isBlank() || cycleEnd.isBlank()) return true
    val d = date.trim().take(10)
    val s = cycleStart.trim().take(10)
    val e = cycleEnd.trim().take(10)
    return d.length == 10 && d >= s && d <= e
}

internal fun selectedCycleOrAutomatic(start: String?, cycles: List<CycleOption>): String? =
    start?.takeUnless { selected -> cycles.any { it.start == selected && it.isCurrent } }

internal fun shouldRefreshCycle(today: String, selected: String?, cycleStart: String, cycleEnd: String): Boolean =
    selected == null && cycleStart.isNotBlank() && cycleEnd.isNotBlank() &&
        !isDateInCycle(today, cycleStart, cycleEnd)

internal fun recentCycleExpenses(items: List<ExpenseItem>, cycleStart: String, cycleEnd: String): List<ExpenseItem> =
    if (cycleStart.isBlank() || cycleEnd.isBlank()) emptyList()
    else items.filter { isDateInCycle(it.date, cycleStart, cycleEnd) }.take(5)

/**
 * Seçili filtreye göre filtrelenmiş harcamaların (dönem tarihleri verildiyse yalnız o dönemdeki)
 * toplamını ve adetini hesaplar. Mevcut Double toplama mantığını kullanır.
 */
fun computeExpenseFilterSummary(
    items: List<ExpenseItem>,
    scopeFilter: String,
    selectedGroupName: String? = null,
    onlyWithPhoto: Boolean = false,
    cycleStart: String = "",
    cycleEnd: String = ""
): ExpenseFilterSummary {
    val label = listOfNotNull(
        selectedGroupName?.takeIf { it.isNotBlank() },
        when (scopeFilter) { "ortak" -> "Ortak Ev"; "sahsi" -> "Şahsi"; else -> null },
        "Fotoğraflı".takeIf { onlyWithPhoto }
    ).joinToString(" · ").ifEmpty { "Tümü" }
    val scoped = cycleStart.isNotBlank() && cycleEnd.isNotBlank()
    val inRange = items.filter { item ->
        val matchScope = scopeFilter.isEmpty() || item.expenseScope == scopeFilter
        val matchPhoto = !onlyWithPhoto || item.receiptPhotoFilename.isNotBlank()
        val matchCycle = !scoped || isDateInCycle(item.date, cycleStart, cycleEnd)
        matchScope && matchPhoto && matchCycle
    }
    return ExpenseFilterSummary(
        label = label,
        total = inRange.sumOf { it.totalPrice },
        count = inRange.size,
        isCycleScoped = scoped
    )
}

fun formatExpenseFilterSummary(
    summary: ExpenseFilterSummary,
    privacyMode: Boolean,
    currency: String
): String {
    val prefix = if (summary.isCycleScoped) "Bu dönem - " else ""
    return "$prefix${summary.label}: ${formatMoney(summary.total, privacyMode, currency)} · ${summary.count} işlem"
}

/**
 * Gelir ve banka/KMH kesinti toplamlarını (dönem tarihleri verildiyse yalnız o dönem için) hesaplar.
 */
fun computeIncomesCycleSummary(
    incomes: List<IncomeItem>,
    deductions: List<BankDeductionItem>,
    cycleStart: String = "",
    cycleEnd: String = ""
): IncomesCycleSummary {
    val scoped = cycleStart.isNotBlank() && cycleEnd.isNotBlank()
    val inRangeIncomes = if (scoped) incomes.filter { isDateInCycle(it.date, cycleStart, cycleEnd) } else incomes
    val inRangeDeductions = if (scoped) deductions.filter { isDateInCycle(it.date, cycleStart, cycleEnd) } else deductions
    return IncomesCycleSummary(
        incomeTotal = inRangeIncomes.sumOf { it.amount },
        incomeCount = inRangeIncomes.size,
        deductionTotal = inRangeDeductions.sumOf { it.amount },
        deductionCount = inRangeDeductions.size,
        isCycleScoped = scoped
    )
}
