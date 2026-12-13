package com.example.defterdar.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.defterdar.R
import com.example.defterdar.data.AidatItem
import com.example.defterdar.data.LedgerSnapshot
import com.example.defterdar.ui.components.DefterdarCard
import com.example.defterdar.ui.components.EditField
import com.example.defterdar.ui.components.EditKind
import com.example.defterdar.ui.components.EditRecordSheet
import com.example.defterdar.ui.components.SectionHeader
import com.example.defterdar.ui.components.StatusPill
import com.example.defterdar.ui.formatMoney
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.moneyStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BillsScreen(
    snapshot: LedgerSnapshot,
    privacyMode: Boolean,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onPayAidat: (String) -> Unit,
    onDeleteAidat: (String) -> Unit,
    onAddBillClick: () -> Unit,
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
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            // Özet Kartları
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    DefterdarCard(modifier = Modifier.weight(1f)) {
                        Text("Ödenmemiş Aidat", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = DefterdarColors.Coral)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = formatMoney(snapshot.aidatUnpaidTl, privacyMode, cur),
                            style = moneyStyle(18, FontWeight.ExtraBold),
                            color = DefterdarColors.InkPrimary
                        )
                        Text("${snapshot.aidatUnpaidCount} dönem", fontSize = 11.sp, color = DefterdarColors.InkMuted)
                    }
                    DefterdarCard(modifier = Modifier.weight(1f)) {
                        Text("Ev Faturaları", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = DefterdarColors.BrandNavy)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = formatMoney(snapshot.evBillsAll, privacyMode, cur),
                            style = moneyStyle(18, FontWeight.ExtraBold),
                            color = DefterdarColors.InkPrimary
                        )
                        Text(
                            text = "Vodafone: ${formatMoney(snapshot.vodafoneAll, privacyMode, cur)}",
                            fontSize = 11.sp,
                            color = DefterdarColors.InkMuted
                        )
                    }
                }
            }

            // Aylık Bina Aidatı Sicili
            item {
                SectionHeader(
                    title = "Aylık Bina Aidatı (${formatMoney(snapshot.settings.monthlyAidatAmount, privacyMode, cur)} / Ay)",
                    actionText = "+ Ekle",
                    onActionClick = onAddBillClick
                )
            }

            if (snapshot.aidatList.isEmpty()) {
                item {
                    DefterdarCard {
                        Text("Kayıtlı aidat dönemi bulunmuyor.", fontSize = 13.sp, color = DefterdarColors.InkMuted)
                    }
                }
            } else {
                items(snapshot.aidatList, key = { it.id }) { a ->
                    val isPaid = a.status == "paid"
                    DefterdarCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(a.monthLabel, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = DefterdarColors.InkPrimary)
                                Spacer(Modifier.height(4.dp))
                                StatusPill(
                                    text = if (isPaid) "Ödendi • ${a.paidDate}" else "Ödenmedi",
                                    bgColor = if (isPaid) DefterdarColors.EmeraldSoft else DefterdarColors.GoldSoft,
                                    textColor = if (isPaid) DefterdarColors.EmeraldDark else DefterdarColors.GoldDark
                                )
                            }
                            Text(
                                text = formatMoney(a.amount, privacyMode, cur),
                                style = moneyStyle(15, FontWeight.ExtraBold),
                                color = DefterdarColors.InkPrimary
                            )
                        }
                        // Düğmeler ayrı satırda: dar ekranda başlık ve "Ödenmedi" etiketi sıkışmasın
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            run {
                                if (!isPaid) {
                                    Button(
                                        onClick = { onPayAidat(a.id) },
                                        colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Emerald),
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        modifier = Modifier.height(36.dp)
                                    ) {
                                        Text("Öde", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                IconButton(onClick = { editingAidat = a }, modifier = Modifier.size(48.dp)) {
                                    Icon(painter = painterResource(id = R.drawable.ic_edit), contentDescription = "Düzenle", tint = DefterdarColors.InkSecondary, modifier = Modifier.size(17.dp))
                                }
                                IconButton(
                                    onClick = {
                                        if (snapshot.settings.confirmBeforeDelete) pendingDeleteAidat = a
                                        else onDeleteAidat(a.id)
                                    },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        painter = painterResource(id = R.drawable.ic_trash),
                                        contentDescription = "Aidatı Sil",
                                        tint = DefterdarColors.Coral,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Ay Ay Faturalar (Ev + Vodafone)
            item {
                Spacer(Modifier.height(4.dp))
                SectionHeader(title = "Ay Ay Fatura Dökümü")
            }

            if (snapshot.billsByMonth.isEmpty()) {
                item {
                    DefterdarCard {
                        Text("Henüz kayıtlı elektrik, doğalgaz, su, internet veya Vodafone faturası yok.", fontSize = 13.sp, color = DefterdarColors.InkMuted)
                    }
                }
            } else {
                items(snapshot.billsByMonth, key = { it.monthKey }) { grp ->
                    val isExp = expandedMonths.contains(grp.monthKey)
                    DefterdarCard(
                        onClick = {
                            expandedMonths = if (isExp) expandedMonths - grp.monthKey else expandedMonths + grp.monthKey
                        }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(grp.monthLabel, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = DefterdarColors.InkPrimary)
                                Text("${grp.items.size} fatura kaydı", fontSize = 12.sp, color = DefterdarColors.InkSecondary)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = formatMoney(grp.evTotal + grp.vodafoneTotal, privacyMode, cur),
                                    style = moneyStyle(15, FontWeight.ExtraBold),
                                    color = DefterdarColors.InkPrimary
                                )
                                Text(
                                    text = if (isExp) "Gizle" else "Detay",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = DefterdarColors.BrandNavy
                                )
                            }
                        }

                        AnimatedVisibility(visible = isExp) {
                            Column(
                                modifier = Modifier.padding(top = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                HorizontalDivider(color = DefterdarColors.SurfaceSubtle)
                                grp.items.forEach { bill ->
                                    val isSahsi = bill.expenseScope == "sahsi"
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(bill.itemName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = DefterdarColors.InkPrimary)
                                            Text("${bill.date} • ${bill.merchant} • ${if (isSahsi) "Şahsi" else "Ortak Ev"}", fontSize = 11.sp, color = DefterdarColors.InkMuted)
                                        }
                                        Text(
                                            text = formatMoney(bill.totalPrice, privacyMode, cur),
                                            style = moneyStyle(13, FontWeight.Bold),
                                            color = DefterdarColors.InkPrimary
                                        )
                                    }
                                }
                            }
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
            title = { Text("Aidat Kaydını Sil", fontWeight = FontWeight.Bold) },
            text = { Text("${a.monthLabel} aidat kaydını silmek istediğinize emin misiniz?") },
            confirmButton = {
                Button(
                    onClick = {
                        val id = a.id
                        pendingDeleteAidat = null
                        onDeleteAidat(id)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Coral),
                    shape = RoundedCornerShape(10.dp)
                ) { Text("Sil", fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { pendingDeleteAidat = null }) { Text("Vazgeç") } }
        )
    }
}
