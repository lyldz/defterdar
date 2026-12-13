package com.example.defterdar.ui

import com.example.defterdar.data.ExpenseItem

data class ExpenseFilterSummary(
    val label: String,
    val total: Double,
    val count: Int
)

/**
 * Seçili filtreye göre filtrelenmiş harcamaların toplamını ve adetini hesaplar.
 * Mevcut Double toplama mantığını kullanır.
 */
fun computeExpenseFilterSummary(
    items: List<ExpenseItem>,
    scopeFilter: String,
    selectedGroupName: String? = null,
    onlyWithPhoto: Boolean = false
): ExpenseFilterSummary {
    val label = when {
        !selectedGroupName.isNullOrBlank() -> selectedGroupName
        scopeFilter == "ortak" -> "Ortak Ev"
        scopeFilter == "sahsi" -> "Şahsi"
        onlyWithPhoto -> "Fotoğraflı"
        else -> "Tümü"
    }
    return ExpenseFilterSummary(
        label = label,
        total = items.sumOf { it.totalPrice },
        count = items.size
    )
}

fun formatExpenseFilterSummary(
    summary: ExpenseFilterSummary,
    privacyMode: Boolean,
    currency: String
): String = "${summary.label}: ${formatMoney(summary.total, privacyMode, currency)} · ${summary.count} işlem"
