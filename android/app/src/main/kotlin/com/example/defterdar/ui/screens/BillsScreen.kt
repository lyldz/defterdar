package com.example.defterdar.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import com.example.defterdar.data.AidatItem
import com.example.defterdar.data.LedgerSnapshot
import com.example.defterdar.ui.components.EditField
import com.example.defterdar.ui.components.EditKind
import com.example.defterdar.ui.components.EditRecordSheet
import com.example.defterdar.ui.components.SectionHeader
import com.example.defterdar.ui.components.StatusPill
import com.example.defterdar.ui.formatMoney
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.DefterdarCorners
import com.example.defterdar.ui.theme.DefterdarSpacing
import com.example.defterdar.ui.theme.DefterdarSurface
import com.example.defterdar.ui.theme.DefterdarType

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BillsScreen(
    snapshot: LedgerSnapshot,
    privacyMode: Boolean,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onPayAidat: (String) -> Unit,
    onDeleteAidat: (String) -> Unit,
    onAddAidatClick: () -> Unit,
    onEditRecord: suspend (String, Map<String, Any>) -> Boolean
) {
    val cur = snapshot.settings.currency
    var editingAidat by remember { mutableStateOf<AidatItem?>(null) }
    var expandedMonths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pendingDeleteAidat by remember { mutableStateOf<AidatItem?>(null) }

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize()
    ) {
        LazyColumn(
            contentPadding = PaddingValues(DefterdarSpacing.Lg),
            verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Md),
            modifier = Modifier.fillMaxSize()
        ) {
            // Özet satırı (kutu içinde kutu yok, ince çizgiyle ayrılır)
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Lg)
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Xs)) {
                        Text(
                            text = "Ödenmemiş Aidat",
                            style = DefterdarType.Caption,
                            color = if (snapshot.aidatUnpaidCount > 0) DefterdarColors.Danger else DefterdarColors.InkSecondary
                        )
                        Text(
                            text = formatMoney(snapshot.aidatUnpaidTl, privacyMode, cur),
                            style = DefterdarType.AmountTitle,
                            color = if (snapshot.aidatUnpaidCount > 0) DefterdarColors.Danger else DefterdarColors.InkPrimary
                        )
                        Text("${snapshot.aidatUnpaidCount} dönem", style = DefterdarType.Caption, color = DefterdarColors.InkMuted)
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Xs)) {
                        Text("Ev Faturaları", style = DefterdarType.Caption, color = DefterdarColors.InkSecondary)
                        Text(
                            text = formatMoney(snapshot.evBillsAll, privacyMode, cur),
                            style = DefterdarType.AmountTitle,
                            color = DefterdarColors.Expense
                        )
                        Text(
                            text = "Vodafone: ${formatMoney(snapshot.vodafoneAll, privacyMode, cur)}",
                            style = DefterdarType.Caption,
                            color = DefterdarColors.InkMuted
                        )
                    }
                }
                Spacer(Modifier.height(DefterdarSpacing.Md))
                HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
            }

            // Aylık Bina Aidatı Sicili
            item {
                SectionHeader(
                    title = "Bina Aidatı (${formatMoney(snapshot.settings.monthlyAidatAmount, privacyMode, cur)}/Ay)",
                    actionText = "+ Ekle",
                    onActionClick = onAddAidatClick
                )
            }

            if (snapshot.aidatList.isEmpty()) {
                item {
                    Text("Kayıtlı aidat dönemi bulunmuyor.", style = DefterdarType.Body, color = DefterdarColors.InkMuted)
                }
            } else {
                itemsIndexed(snapshot.aidatList, key = { _, a -> a.id }) { idx, a ->
                    val isPaid = a.status == "paid"
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
                                .padding(vertical = DefterdarSpacing.Sm),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Xs)) {
                                Text(a.monthLabel, style = DefterdarType.BodyStrong, color = DefterdarColors.InkPrimary)
                                StatusPill(
                                    text = if (isPaid) "Ödendi • ${a.paidDate}" else "Ödenmedi",
                                    bgColor = if (isPaid) DefterdarColors.IncomeSoft else DefterdarColors.DangerSoft,
                                    textColor = if (isPaid) DefterdarColors.IncomeDark else DefterdarColors.DangerDark
                                )
                            }
                            Text(
                                text = formatMoney(a.amount, privacyMode, cur),
                                style = DefterdarType.AmountBody,
                                color = DefterdarColors.Expense
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Xs, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (!isPaid) {
                                Button(
                                    onClick = { onPayAidat(a.id) },
                                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Accent),
                                    shape = DefterdarCorners.CardShape,
                                    modifier = Modifier.defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
                                ) {
                                    Text("Öde", style = DefterdarType.Caption, fontWeight = FontWeight.Bold)
                                }
                            }
                            IconButton(
                                onClick = { editingAidat = a },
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
                                onClick = {
                                    if (snapshot.settings.confirmBeforeDelete) pendingDeleteAidat = a
                                    else onDeleteAidat(a.id)
                                },
                                modifier = Modifier.size(DefterdarSurface.MinTouchTarget)
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_trash),
                                    contentDescription = "Aidatı Sil",
                                    tint = DefterdarColors.Danger,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        if (idx < snapshot.aidatList.lastIndex) {
                            HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
                        }
                    }
                }
            }

            // Ay Ay Faturalar (Ev + Vodafone)
            item {
                Spacer(Modifier.height(DefterdarSpacing.Sm))
                SectionHeader(title = "Ay Ay Fatura Dökümü")
            }

            if (snapshot.billsByMonth.isEmpty()) {
                item {
                    Text(
                        "Henüz kayıtlı elektrik, doğalgaz, su, internet veya Vodafone faturası yok.",
                        style = DefterdarType.Body,
                        color = DefterdarColors.InkMuted
                    )
                }
            } else {
                itemsIndexed(snapshot.billsByMonth, key = { _, g -> g.monthKey }) { idx, grp ->
                    val isExp = expandedMonths.contains(grp.monthKey)
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
                                .clickable {
                                    expandedMonths = if (isExp) expandedMonths - grp.monthKey else expandedMonths + grp.monthKey
                                }
                                .padding(vertical = DefterdarSpacing.Sm),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(grp.monthLabel, style = DefterdarType.BodyStrong, color = DefterdarColors.InkPrimary)
                                Text("${grp.items.size} fatura kaydı", style = DefterdarType.Caption, color = DefterdarColors.InkSecondary)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = formatMoney(grp.evTotal + grp.vodafoneTotal, privacyMode, cur),
                                    style = DefterdarType.AmountBody,
                                    color = DefterdarColors.Expense
                                )
                                Text(
                                    text = if (isExp) "Gizle ▴" else "Detay ▾",
                                    style = DefterdarType.Caption,
                                    fontWeight = FontWeight.SemiBold,
                                    color = DefterdarColors.Accent
                                )
                            }
                        }

                        AnimatedVisibility(visible = isExp) {
                            Column(
                                modifier = Modifier.padding(start = DefterdarSpacing.Md, bottom = DefterdarSpacing.Sm),
                                verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)
                            ) {
                                grp.items.forEach { bill ->
                                    val isSahsi = bill.expenseScope == "sahsi"
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(bill.itemName, style = DefterdarType.Body, color = DefterdarColors.InkPrimary)
                                            Text(
                                                "${bill.date} • ${bill.merchant} • ${if (isSahsi) "Şahsi" else "Ortak Ev"}",
                                                style = DefterdarType.Caption,
                                                color = DefterdarColors.InkMuted
                                            )
                                        }
                                        Text(
                                            text = formatMoney(bill.totalPrice, privacyMode, cur),
                                            style = DefterdarType.AmountBody,
                                            color = DefterdarColors.Expense
                                        )
                                    }
                                }
                            }
                        }

                        if (idx < snapshot.billsByMonth.lastIndex) {
                            HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
                        }
                    }
                }
            }
        }
    }

    editingAidat?.let { a ->
        EditRecordSheet(
            title = "${a.monthLabel} Düzenle",
            fields = listOf(
                EditField("amount", "Tutar", java.math.BigDecimal.valueOf(a.amount).stripTrailingZeros().toPlainString(), EditKind.MONEY),
                EditField("notes", "Not", a.notes)
            ),
            onDismiss = { editingAidat = null }
        ) { body -> onEditRecord("/api/aidat/${a.id}", body) }
    }

    pendingDeleteAidat?.let { a ->
        AlertDialog(
            onDismissRequest = { pendingDeleteAidat = null },
            containerColor = DefterdarColors.SurfaceCard,
            title = { Text("Aidat Kaydını Sil", style = DefterdarType.Title) },
            text = { Text("${a.monthLabel} aidat kaydını silmek istediğinize emin misiniz?", style = DefterdarType.Body) },
            confirmButton = {
                Button(
                    onClick = {
                        val id = a.id
                        pendingDeleteAidat = null
                        onDeleteAidat(id)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Danger),
                    shape = DefterdarCorners.CardShape
                ) { Text("Sil", fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { pendingDeleteAidat = null }) { Text("Vazgeç") } }
        )
    }
}
