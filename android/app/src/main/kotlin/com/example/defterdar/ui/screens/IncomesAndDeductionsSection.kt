package com.example.defterdar.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.defterdar.data.LedgerSnapshot
import com.example.defterdar.ui.components.CategoryBadge
import com.example.defterdar.ui.components.EditField
import com.example.defterdar.ui.components.EditKind
import com.example.defterdar.ui.components.EditRecordSheet
import com.example.defterdar.ui.components.SectionHeader
import com.example.defterdar.ui.computeIncomesCycleSummary
import com.example.defterdar.ui.formatMoney
import com.example.defterdar.ui.isDateInCycle
import com.example.defterdar.ui.motion.SheetSpringEnter
import com.example.defterdar.ui.motion.SwipeableTransactionRow
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.DefterdarCorners
import com.example.defterdar.ui.theme.DefterdarSpacing
import com.example.defterdar.ui.theme.DefterdarSurface
import com.example.defterdar.ui.theme.DefterdarType

private data class IncomeEditTarget(val title: String, val path: String, val fields: List<EditField>)
private data class IncomeDeleteTarget(val title: String, val message: String, val onConfirm: () -> Unit)
private data class IncomeDetailTarget(
    val badgeCategory: String,
    val badgeTitle: String,
    val badgeMerchant: String,
    val isIncome: Boolean,
    val title: String,
    val subtitle: String,
    val amountText: String,
    val amountColor: Color,
    val onEdit: () -> Unit,
    val onDelete: () -> Unit
)

private fun plainNumber(x: Double): String =
    java.math.BigDecimal.valueOf(x).stripTrailingZeros().toPlainString()

/**
 * İşlemler → Gelirler:
 * Giderler listesiyle aynı tek satırlı sık düzen (ikon, başlık, tarih · kategori, sağda tutar).
 * Satıra dokununca alttan detay paneli (Düzenle / onaylı Sil); kaydırma da çalışır.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IncomesAndDeductionsSection(
    snapshot: LedgerSnapshot,
    privacyMode: Boolean,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onAddIncomeClick: () -> Unit,
    onEditRecord: suspend (String, Map<String, Any>) -> Boolean,
    onDeleteIncome: (String) -> Unit,
    onDeleteDeduction: (String) -> Unit
) {
    val cur = snapshot.settings.currency
    var detailTarget by remember { mutableStateOf<IncomeDetailTarget?>(null) }
    var editTarget by remember { mutableStateOf<IncomeEditTarget?>(null) }
    var deleteTarget by remember { mutableStateOf<IncomeDeleteTarget?>(null) }

    val incomes = remember(snapshot.incomes, snapshot.cycleStart, snapshot.cycleEnd) {
        snapshot.incomes.filter { isDateInCycle(it.date, snapshot.cycleStart, snapshot.cycleEnd) }
    }
    val deductions = remember(snapshot.bankDeductions, snapshot.cycleStart, snapshot.cycleEnd) {
        snapshot.bankDeductions.filter { isDateInCycle(it.date, snapshot.cycleStart, snapshot.cycleEnd) }
    }

    val incomeSummary = remember(snapshot.incomes, snapshot.bankDeductions, snapshot.cycleStart, snapshot.cycleEnd) {
        computeIncomesCycleSummary(
            incomes = snapshot.incomes,
            deductions = snapshot.bankDeductions,
            cycleStart = snapshot.cycleStart,
            cycleEnd = snapshot.cycleEnd
        )
    }

    fun confirmOrDelete(title: String, msg: String, action: () -> Unit) {
        if (snapshot.settings.confirmBeforeDelete) {
            deleteTarget = IncomeDeleteTarget(title, msg, action)
        } else {
            action()
        }
    }

    val incomePrefix = if (incomeSummary.isCycleScoped) "Bu dönem - " else ""

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(DefterdarColors.SurfaceSubtle)
                .padding(horizontal = DefterdarSpacing.Lg, vertical = DefterdarSpacing.Sm),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${incomePrefix}Gelir: +${formatMoney(incomeSummary.incomeTotal, privacyMode, cur)} · ${incomeSummary.incomeCount} kayıt",
                style = DefterdarType.AmountCaption,
                color = DefterdarColors.IncomeDark,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (incomeSummary.deductionCount > 0) {
                Spacer(Modifier.width(DefterdarSpacing.Sm))
                Text(
                    text = "Kesinti: −${formatMoney(incomeSummary.deductionTotal, privacyMode, cur)}",
                    style = DefterdarType.AmountCaption,
                    color = DefterdarColors.InkSecondary,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
        HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)

        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize()
        ) {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = DefterdarSpacing.Lg, vertical = DefterdarSpacing.Sm),
                modifier = Modifier.fillMaxSize()
            ) {
                item {
                    SectionHeader(
                        title = "Maaş & Ek Gelirler (${incomes.size})",
                        actionText = "+ Ekle",
                        onActionClick = onAddIncomeClick
                    )
                }

                if (incomes.isEmpty()) {
                    item {
                        Text(
                            text = "Kayıtlı gelir bulunmuyor.",
                            style = DefterdarType.Body,
                            color = DefterdarColors.InkMuted,
                            modifier = Modifier.padding(vertical = DefterdarSpacing.Sm)
                        )
                    }
                } else {
                    itemsIndexed(incomes, key = { _, inc -> inc.id }) { idx, inc ->
                        val openEdit = {
                            editTarget = IncomeEditTarget(
                                "Geliri Düzenle",
                                "/api/incomes/${inc.id}",
                                listOf(
                                    EditField("title", "Açıklama", inc.title),
                                    EditField("category", "Kategori", inc.category),
                                    EditField("amount", "Tutar", plainNumber(inc.amount), EditKind.MONEY),
                                    EditField("date", "Tarih", inc.date, EditKind.DATE)
                                )
                            )
                        }
                        val openDelete = {
                            confirmOrDelete("Geliri Sil", "\"${inc.title}\" gelir kaydını silmek istiyor musunuz?") {
                                onDeleteIncome(inc.id)
                            }
                        }
                        val amountText = "+${formatMoney(inc.amount, privacyMode, cur)}"
                        val subtitle = "${inc.date} · ${inc.category}"
                        val incomeColor = DefterdarColors.Income
                        Column(modifier = Modifier.fillMaxWidth()) {
                            SwipeableTransactionRow(onEdit = openEdit, onDelete = openDelete) {
                                CompactIncomeRow(
                                    badgeCategory = inc.category,
                                    badgeTitle = inc.title,
                                    badgeMerchant = "",
                                    isIncome = true,
                                    title = inc.title,
                                    subtitle = subtitle,
                                    amountText = amountText,
                                    amountColor = incomeColor,
                                    onClick = {
                                        detailTarget = IncomeDetailTarget(
                                            badgeCategory = inc.category,
                                            badgeTitle = inc.title,
                                            badgeMerchant = "",
                                            isIncome = true,
                                            title = inc.title,
                                            subtitle = subtitle,
                                            amountText = amountText,
                                            amountColor = incomeColor,
                                            onEdit = openEdit,
                                            onDelete = openDelete
                                        )
                                    }
                                )
                            }
                            if (idx < incomes.lastIndex) {
                                HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
                            }
                        }
                    }
                }

                item {
                    Spacer(Modifier.height(DefterdarSpacing.Md))
                    SectionHeader(title = "Banka & KMH Kesintileri (${deductions.size})")
                }

                if (deductions.isEmpty()) {
                    item {
                        Text(
                            text = "Kayıtlı banka kesintisi bulunmuyor.",
                            style = DefterdarType.Body,
                            color = DefterdarColors.InkMuted,
                            modifier = Modifier.padding(vertical = DefterdarSpacing.Sm)
                        )
                    }
                } else {
                    itemsIndexed(deductions, key = { _, d -> d.id }) { idx, d ->
                        val openEdit = {
                            editTarget = IncomeEditTarget(
                                "Kesintiyi Düzenle",
                                "/api/bank-deductions/${d.id}",
                                listOf(
                                    EditField("title", "Açıklama", d.title),
                                    EditField("category", "Kategori", d.category),
                                    EditField("bank_name", "Banka", d.bankName),
                                    EditField("amount", "Tutar", plainNumber(d.amount), EditKind.MONEY),
                                    EditField("date", "Tarih", d.date, EditKind.DATE)
                                )
                            )
                        }
                        val openDelete = {
                            confirmOrDelete("Kesintiyi Sil", "\"${d.title}\" banka kesintisini silmek istiyor musunuz?") {
                                onDeleteDeduction(d.id)
                            }
                        }
                        val amountText = "−${formatMoney(d.amount, privacyMode, cur)}"
                        val subtitle = "${d.date} · ${d.bankName} · ${d.category}"
                        val expenseColor = DefterdarColors.Expense
                        Column(modifier = Modifier.fillMaxWidth()) {
                            SwipeableTransactionRow(onEdit = openEdit, onDelete = openDelete) {
                                CompactIncomeRow(
                                    badgeCategory = d.category,
                                    badgeTitle = d.title,
                                    badgeMerchant = d.bankName,
                                    isIncome = false,
                                    title = d.title,
                                    subtitle = subtitle,
                                    amountText = amountText,
                                    amountColor = expenseColor,
                                    onClick = {
                                        detailTarget = IncomeDetailTarget(
                                            badgeCategory = d.category,
                                            badgeTitle = d.title,
                                            badgeMerchant = d.bankName,
                                            isIncome = false,
                                            title = d.title,
                                            subtitle = subtitle,
                                            amountText = amountText,
                                            amountColor = expenseColor,
                                            onEdit = openEdit,
                                            onDelete = openDelete
                                        )
                                    }
                                )
                            }
                            if (idx < deductions.lastIndex) {
                                HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
                            }
                        }
                    }
                }
            }
        }
    }

    detailTarget?.let { dt ->
        ModalBottomSheet(
            onDismissRequest = { detailTarget = null },
            containerColor = DefterdarColors.SurfaceCard,
            shape = DefterdarCorners.TopSheetShape
        ) {
            SheetSpringEnter {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = DefterdarSpacing.Lg)
                        .padding(bottom = DefterdarSpacing.Xl),
                    verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Md)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Md)
                        ) {
                            CategoryBadge(
                                category = dt.badgeCategory,
                                title = dt.badgeTitle,
                                merchant = dt.badgeMerchant,
                                isIncome = dt.isIncome,
                                size = 40.dp
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = dt.title,
                                    style = DefterdarType.Title,
                                    color = DefterdarColors.InkPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(dt.subtitle, style = DefterdarType.Caption, color = DefterdarColors.InkSecondary)
                            }
                        }
                        Spacer(Modifier.width(DefterdarSpacing.Sm))
                        Text(dt.amountText, style = DefterdarType.AmountTitle, color = dt.amountColor, softWrap = false)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)
                    ) {
                        Button(
                            onClick = {
                                val fn = dt.onEdit
                                detailTarget = null
                                fn()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Accent),
                            shape = DefterdarCorners.CardShape,
                            modifier = Modifier.weight(1f).height(DefterdarSurface.MinTouchTarget)
                        ) {
                            Text("Düzenle", style = DefterdarType.Body, fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = {
                                val fn = dt.onDelete
                                detailTarget = null
                                fn()
                            },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = DefterdarColors.Danger),
                            shape = DefterdarCorners.CardShape,
                            modifier = Modifier.weight(1f).height(DefterdarSurface.MinTouchTarget)
                        ) {
                            Text("Sil", style = DefterdarType.Body, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }

    editTarget?.let { t ->
        EditRecordSheet(t.title, t.fields, onDismiss = { editTarget = null }) { body -> onEditRecord(t.path, body) }
    }

    deleteTarget?.let { dt ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = DefterdarColors.SurfaceCard,
            title = { Text(dt.title, style = DefterdarType.Title) },
            text = { Text(dt.message, style = DefterdarType.Body, color = DefterdarColors.InkSecondary) },
            confirmButton = {
                Button(
                    onClick = {
                        val fn = dt.onConfirm
                        deleteTarget = null
                        fn()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Danger),
                    shape = DefterdarCorners.CardShape
                ) { Text("Sil", fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Vazgeç") } }
        )
    }
}

@Composable
private fun CompactIncomeRow(
    badgeCategory: String,
    badgeTitle: String = "",
    badgeMerchant: String = "",
    isIncome: Boolean = false,
    title: String,
    subtitle: String,
    amountText: String,
    amountColor: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
            .clickable(onClick = onClick)
            .padding(vertical = DefterdarSpacing.Md),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Md),
            modifier = Modifier.weight(1f)
        ) {
            CategoryBadge(
                category = badgeCategory,
                title = badgeTitle.ifBlank { title },
                merchant = badgeMerchant,
                isIncome = isIncome,
                size = 36.dp
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = DefterdarType.Body,
                    fontWeight = FontWeight.Medium,
                    color = DefterdarColors.InkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = DefterdarType.Caption,
                    color = DefterdarColors.InkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.width(DefterdarSpacing.Sm))
        Text(
            text = amountText,
            style = DefterdarType.AmountBody,
            color = amountColor,
            maxLines = 1,
            softWrap = false
        )
    }
}
