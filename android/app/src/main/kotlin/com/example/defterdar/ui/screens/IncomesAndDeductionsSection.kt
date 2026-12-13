package com.example.defterdar.ui.screens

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.defterdar.R
import com.example.defterdar.data.LedgerSnapshot
import com.example.defterdar.ui.components.EditField
import com.example.defterdar.ui.components.EditKind
import com.example.defterdar.ui.components.EditRecordSheet
import com.example.defterdar.ui.components.SectionHeader
import com.example.defterdar.ui.formatMoney
import com.example.defterdar.ui.motion.SwipeableTransactionRow
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.DefterdarCorners
import com.example.defterdar.ui.theme.DefterdarSpacing
import com.example.defterdar.ui.theme.DefterdarSurface
import com.example.defterdar.ui.theme.DefterdarType

private data class IncomeEditTarget(val title: String, val path: String, val fields: List<EditField>)
private data class IncomeDeleteTarget(val title: String, val message: String, val onConfirm: () -> Unit)

private fun plainNumber(x: Double): String =
    java.math.BigDecimal.valueOf(x).stripTrailingZeros().toPlainString()

/**
 * İşlemler → Gelirler:
 * Maaş & Ek Gelirler (yeşil) ve Banka & KMH Kesintileri (nötr/kırmızı),
 * ince çizgili düz liste, düzenleme ve onaylı silme.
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
    var editTarget by remember { mutableStateOf<IncomeEditTarget?>(null) }
    var deleteTarget by remember { mutableStateOf<IncomeDeleteTarget?>(null) }

    fun confirmOrDelete(title: String, msg: String, action: () -> Unit) {
        if (snapshot.settings.confirmBeforeDelete) {
            deleteTarget = IncomeDeleteTarget(title, msg, action)
        } else {
            action()
        }
    }

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize()
    ) {
        LazyColumn(
            contentPadding = PaddingValues(DefterdarSpacing.Lg),
            verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm),
            modifier = Modifier.fillMaxSize()
        ) {
            item {
                SectionHeader(
                    title = "Maaş & Ek Gelirler (${snapshot.incomes.size})",
                    actionText = "+ Ekle",
                    onActionClick = onAddIncomeClick
                )
            }

            if (snapshot.incomes.isEmpty()) {
                item {
                    Text(
                        text = "Kayıtlı gelir bulunmuyor.",
                        style = DefterdarType.Body,
                        color = DefterdarColors.InkMuted,
                        modifier = Modifier.padding(vertical = DefterdarSpacing.Sm)
                    )
                }
            } else {
                itemsIndexed(snapshot.incomes, key = { _, inc -> inc.id }) { idx, inc ->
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
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SwipeableTransactionRow(onEdit = openEdit, onDelete = openDelete) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
                                    .padding(vertical = DefterdarSpacing.Sm),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(inc.title, style = DefterdarType.BodyStrong, color = DefterdarColors.InkPrimary)
                                    Text("${inc.date} • ${inc.category}", style = DefterdarType.Caption, color = DefterdarColors.InkSecondary)
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "+${formatMoney(inc.amount, privacyMode, cur)}",
                                        style = DefterdarType.AmountBody,
                                        color = DefterdarColors.Income
                                    )
                                    IconButton(
                                        onClick = openEdit,
                                        modifier = Modifier.size(DefterdarSurface.MinTouchTarget)
                                    ) {
                                        Icon(
                                            painter = painterResource(id = R.drawable.ic_edit),
                                            contentDescription = "Düzenle",
                                            tint = DefterdarColors.InkSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = openDelete,
                                        modifier = Modifier.size(DefterdarSurface.MinTouchTarget)
                                    ) {
                                        Icon(
                                            painter = painterResource(id = R.drawable.ic_trash),
                                            contentDescription = "Sil",
                                            tint = DefterdarColors.Danger,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                        if (idx < snapshot.incomes.lastIndex) {
                            HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
                        }
                    }
                }
            }

            item {
                Spacer(Modifier.height(DefterdarSpacing.Md))
                SectionHeader(title = "Banka & KMH Kesintileri (${snapshot.bankDeductions.size})")
            }

            if (snapshot.bankDeductions.isEmpty()) {
                item {
                    Text(
                        text = "Kayıtlı banka kesintisi bulunmuyor.",
                        style = DefterdarType.Body,
                        color = DefterdarColors.InkMuted,
                        modifier = Modifier.padding(vertical = DefterdarSpacing.Sm)
                    )
                }
            } else {
                itemsIndexed(snapshot.bankDeductions, key = { _, d -> d.id }) { idx, d ->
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
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SwipeableTransactionRow(onEdit = openEdit, onDelete = openDelete) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
                                    .padding(vertical = DefterdarSpacing.Sm),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(d.title, style = DefterdarType.BodyStrong, color = DefterdarColors.InkPrimary)
                                    Text(
                                        "${d.date} • ${d.bankName} • ${d.category}",
                                        style = DefterdarType.Caption,
                                        color = DefterdarColors.InkSecondary
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "−${formatMoney(d.amount, privacyMode, cur)}",
                                        style = DefterdarType.AmountBody,
                                        color = DefterdarColors.Expense
                                    )
                                    IconButton(
                                        onClick = openEdit,
                                        modifier = Modifier.size(DefterdarSurface.MinTouchTarget)
                                    ) {
                                        Icon(
                                            painter = painterResource(id = R.drawable.ic_edit),
                                            contentDescription = "Düzenle",
                                            tint = DefterdarColors.InkSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = openDelete,
                                        modifier = Modifier.size(DefterdarSurface.MinTouchTarget)
                                    ) {
                                        Icon(
                                            painter = painterResource(id = R.drawable.ic_trash),
                                            contentDescription = "Sil",
                                            tint = DefterdarColors.Danger,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                        if (idx < snapshot.bankDeductions.lastIndex) {
                            HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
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
