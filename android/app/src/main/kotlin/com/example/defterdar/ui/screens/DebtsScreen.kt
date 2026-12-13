package com.example.defterdar.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.defterdar.R
import com.example.defterdar.data.*
import com.example.defterdar.ui.assetDisplayName
import com.example.defterdar.ui.components.DefterdarCard
import com.example.defterdar.ui.components.EditField
import com.example.defterdar.ui.components.EditKind
import com.example.defterdar.ui.components.EditRecordSheet
import com.example.defterdar.ui.components.SectionHeader
import com.example.defterdar.ui.components.StatusPill
import com.example.defterdar.ui.formatMoney
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.moneyStyle
import com.example.defterdar.ui.todayIso
import kotlinx.coroutines.launch

private data class PayTarget(
    val id: String,
    val title: String,
    val unitLabel: String,
    val isCreditCard: Boolean
)

private data class EditTarget(val title: String, val path: String, val fields: List<EditField>)

private fun plainNum(x: Double): String = java.math.BigDecimal.valueOf(x).stripTrailingZeros().toPlainString()

private data class DeleteTarget(
    val title: String,
    val message: String,
    val onConfirm: () -> Unit
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DebtsScreen(
    snapshot: LedgerSnapshot,
    privacyMode: Boolean,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onPayHandDebt: suspend (String, Double, String) -> Boolean,
    onDeleteHandDebt: (String) -> Unit,
    onPayCreditCard: suspend (String, Double, String) -> Boolean,
    onDeleteCreditCard: (String) -> Unit,
    onDeleteIncome: (String) -> Unit,
    onDeleteDeduction: (String) -> Unit,
    onUpdateGoldPrices: suspend (Double, Double, Double, Double, Double, Double, Double, Double) -> Boolean,
    onAddDebtClick: () -> Unit,
    onEditRecord: suspend (String, Map<String, Any>) -> Boolean,
    onAddSettlement: suspend (String, Double, String) -> Boolean = { _, _, _ -> false }
) {
    var editTarget by remember { mutableStateOf<EditTarget?>(null) }
    val cur = snapshot.settings.currency
    val scope = rememberCoroutineScope()

    var subTab by remember { mutableIntStateOf(0) } // 0=Elden/Altın, 1=Kartlar, 2=Taş Ocağı & Maaş
    var showRatesSheet by remember { mutableStateOf(false) }
    var showSettlementSheet by remember { mutableStateOf(false) }
    var payTarget by remember { mutableStateOf<PayTarget?>(null) }
    var deleteTarget by remember { mutableStateOf<DeleteTarget?>(null) }

    fun confirmOrDelete(title: String, msg: String, action: () -> Unit) {
        if (snapshot.settings.confirmBeforeDelete) {
            deleteTarget = DeleteTarget(title, msg, action)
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
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            // 1. CANLI ALTIN & DÖVİZ KUR ŞERİDİ (Dokununca 8 kur güncellenir)
            item {
                DefterdarCard(
                    containerColor = DefterdarColors.GoldSoft,
                    borderColor = DefterdarColors.GoldBorder,
                    onClick = { showRatesSheet = true }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "Altın & Döviz Kurları",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = DefterdarColors.GoldDark
                            )
                            if (snapshot.goldUpdatedAt.isNotBlank()) {
                                Text(
                                    text = "Güncelleme: ${snapshot.goldUpdatedAt.take(10)}",
                                    fontSize = 11.sp,
                                    color = DefterdarColors.GoldDark.copy(alpha = 0.75f)
                                )
                            }
                        }
                        StatusPill(
                            text = "Güncelle",
                            bgColor = DefterdarColors.SurfaceCard,
                            textColor = DefterdarColors.GoldDark
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        RateCol("24A Gram", formatMoney(snapshot.gram24, privacyMode, cur))
                        RateCol("Çeyrek", formatMoney(snapshot.ceyrek, privacyMode, cur))
                        RateCol("USD", formatMoney(snapshot.usd, privacyMode, cur))
                        RateCol("EUR", formatMoney(snapshot.eur, privacyMode, cur))
                    }
                }
            }

            // 2. SADE ALT SEKME SEÇİCİ
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = DefterdarColors.SurfaceSubtle,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val tabs = listOf(
                            "Elden (${snapshot.handDebts.size})",
                            "Kartlar (${snapshot.creditCards.size})",
                            "Sicil & Maaş"
                        )
                        tabs.forEachIndexed { idx, label ->
                            val sel = subTab == idx
                            Surface(
                                onClick = { subTab = idx },
                                shape = RoundedCornerShape(10.dp),
                                color = if (sel) DefterdarColors.SurfaceCard else Color.Transparent,
                                shadowElevation = if (sel) 1.dp else 0.dp,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(vertical = 9.dp, horizontal = 6.dp)
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 12.sp,
                                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                        color = if (sel) DefterdarColors.InkPrimary else DefterdarColors.InkSecondary,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }

            when (subTab) {
                0 -> {
                    item {
                        SectionHeader(
                            title = "Elden & Altın Borçları",
                            actionText = "+ Borç Ekle",
                            onActionClick = onAddDebtClick
                        )
                    }
                    if (snapshot.handDebts.isEmpty()) {
                        item {
                            DefterdarCard {
                                Text("Kayıtlı elden veya altın borcu bulunmuyor.", fontSize = 13.sp, color = DefterdarColors.InkMuted)
                            }
                        }
                    } else {
                        items(snapshot.handDebts, key = { it.id }) { h ->
                            val orig = h.originalAmount.coerceAtLeast(h.remainingAmount).coerceAtLeast(0.0001)
                            val paidRatio = (h.paidAmount / orig).toFloat().coerceIn(0f, 1f)
                            val paidPct = (paidRatio * 100).toInt()
                            DefterdarCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(h.creditor, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = DefterdarColors.InkPrimary)
                                        Text(
                                            text = "${h.subtab} • Kalan: ${if (privacyMode) "***" else h.remainingAmount} ${assetDisplayName(h.assetType)}",
                                            fontSize = 12.sp,
                                            color = DefterdarColors.InkSecondary
                                        )
                                        if (h.notes.isNotBlank()) {
                                            Text(h.notes, fontSize = 11.sp, color = DefterdarColors.InkMuted)
                                        }
                                    }
                                    Text(
                                        text = formatMoney(h.remainingTlValue, privacyMode, cur),
                                        style = moneyStyle(15, FontWeight.ExtraBold),
                                        color = DefterdarColors.GoldDark
                                    )
                                }

                                Spacer(Modifier.height(10.dp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(DefterdarColors.SurfaceSubtle)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(paidRatio)
                                            .fillMaxHeight()
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(DefterdarColors.Gold)
                                    )
                                }

                                Spacer(Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "%$paidPct ödendi • ${h.borrowDate}",
                                        fontSize = 11.sp,
                                        color = DefterdarColors.InkMuted
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        if (h.remainingAmount > 0.0) {
                                            Button(
                                                onClick = {
                                                    payTarget = PayTarget(
                                                        id = h.id,
                                                        title = "${h.creditor} — Borç Ödemesi",
                                                        unitLabel = "Ödenen Miktar (${assetDisplayName(h.assetType)})",
                                                        isCreditCard = false
                                                    )
                                                },
                                                colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.BrandNavyDark),
                                                shape = RoundedCornerShape(10.dp),
                                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                                modifier = Modifier.height(36.dp)
                                            ) {
                                                Text("Öde", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                        IconButton(onClick = { editTarget = EditTarget("Borcu Düzenle", "/api/hand-debts/${h.id}", listOf(
                                                EditField("creditor", "Alacaklı", h.creditor),
                                                EditField("borrowed_amount", "Borç Miktarı", plainNum(h.originalAmount), EditKind.MONEY),
                                                EditField("borrow_date", "Alış Tarihi", h.borrowDate, EditKind.DATE),
                                                EditField("notes", "Not", h.notes))) }, modifier = Modifier.size(36.dp)) {
                                            Icon(painter = painterResource(id = R.drawable.ic_edit), contentDescription = "Düzenle", tint = DefterdarColors.InkSecondary, modifier = Modifier.size(17.dp))
                                        }
                                        IconButton(
                                            onClick = {
                                                confirmOrDelete(
                                                    "Borcu Sil",
                                                    "\"${h.creditor}\" borç kaydını silmek istediğinize emin misiniz?"
                                                ) { onDeleteHandDebt(h.id) }
                                            },
                                            modifier = Modifier.size(36.dp)
                                        ) {
                                            Icon(
                                                painter = painterResource(id = R.drawable.ic_trash),
                                                contentDescription = "Sil",
                                                tint = DefterdarColors.Coral,
                                                modifier = Modifier.size(17.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                1 -> {
                    item {
                        SectionHeader(
                            title = "Kredi Kartı Ekstre Borçları",
                            actionText = "+ Kart Ekle",
                            onActionClick = onAddDebtClick
                        )
                    }
                    if (snapshot.creditCards.isEmpty()) {
                        item {
                            DefterdarCard {
                                Text("Kayıtlı kredi kartı ekstre borcu bulunmuyor.", fontSize = 13.sp, color = DefterdarColors.InkMuted)
                            }
                        }
                    } else {
                        items(snapshot.creditCards, key = { it.id }) { c ->
                            val stmt = c.statementDebt.coerceAtLeast(c.remainingDebt).coerceAtLeast(0.01)
                            val paidRatio = (c.paidAmount / stmt).toFloat().coerceIn(0f, 1f)
                            val paidPct = (paidRatio * 100).toInt()
                            DefterdarCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${c.bankName} • ${c.cardName}", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = DefterdarColors.InkPrimary)
                                        Text(
                                            text = "Son Ödeme: ${c.dueDate.ifBlank { "Belirtilmedi" }} • Asgari: ${formatMoney(c.minPayment, privacyMode, cur)}",
                                            fontSize = 12.sp,
                                            color = DefterdarColors.InkSecondary
                                        )
                                        if (c.cycleSpend > 0.0) {
                                            Text(
                                                text = "Bu dönem bu karttan harcama: ${formatMoney(c.cycleSpend, privacyMode, cur)}",
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = DefterdarColors.BrandNavy
                                            )
                                        }
                                    }
                                    Text(
                                        text = formatMoney(c.remainingDebt, privacyMode, cur),
                                        style = moneyStyle(15, FontWeight.ExtraBold),
                                        color = DefterdarColors.Coral
                                    )
                                }

                                Spacer(Modifier.height(10.dp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(DefterdarColors.SurfaceSubtle)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(paidRatio)
                                            .fillMaxHeight()
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(DefterdarColors.Emerald)
                                    )
                                }

                                Spacer(Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("%$paidPct ödendi", fontSize = 11.sp, color = DefterdarColors.InkMuted)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        if (c.remainingDebt > 0.0) {
                                            Button(
                                                onClick = {
                                                    payTarget = PayTarget(
                                                        id = c.id,
                                                        title = "${c.bankName} — Kart Ödemesi",
                                                        unitLabel = "Ödenen Tutar ($cur)",
                                                        isCreditCard = true
                                                    )
                                                },
                                                colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Emerald),
                                                shape = RoundedCornerShape(10.dp),
                                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                                modifier = Modifier.height(36.dp)
                                            ) {
                                                Text("Öde", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                        IconButton(onClick = { editTarget = EditTarget("Kart Borcunu Düzenle", "/api/credit-cards/${c.id}", listOf(
                                                EditField("bank_name", "Banka", c.bankName),
                                                EditField("card_name", "Kart Adı / Dönem", c.cardName),
                                                EditField("statement_debt", "Dönem Borcu", plainNum(c.statementDebt), EditKind.MONEY),
                                                EditField("min_payment", "Asgari", plainNum(c.minPayment), EditKind.MONEY),
                                                EditField("due_date", "Son Ödeme", c.dueDate, EditKind.DATE))) }, modifier = Modifier.size(36.dp)) {
                                            Icon(painter = painterResource(id = R.drawable.ic_edit), contentDescription = "Düzenle", tint = DefterdarColors.InkSecondary, modifier = Modifier.size(17.dp))
                                        }
                                        IconButton(
                                            onClick = {
                                                confirmOrDelete(
                                                    "Kart Borcunu Sil",
                                                    "\"${c.bankName} ${c.cardName}\" kaydını silmek istediğinize emin misiniz?"
                                                ) { onDeleteCreditCard(c.id) }
                                            },
                                            modifier = Modifier.size(36.dp)
                                        ) {
                                            Icon(
                                                painter = painterResource(id = R.drawable.ic_trash),
                                                contentDescription = "Sil",
                                                tint = DefterdarColors.Coral,
                                                modifier = Modifier.size(17.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                else -> {
                    // Ortak Ev Mahsuplaşma (2. Kullanıcı)
                    item {
                        val halfShare = snapshot.cycleOrtak / 2.0
                        SectionHeader(
                            title = "Ortak Ev Mahsuplaşma",
                            actionText = "+ Mahsuplaşma Ekle",
                            onActionClick = { showSettlementSheet = true }
                        )
                        Spacer(Modifier.height(6.dp))
                        DefterdarCard(
                            containerColor = DefterdarColors.EmeraldSoft,
                            borderColor = DefterdarColors.EmeraldBorder
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text("Bu Dönem Ortak Pay (1/2)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = DefterdarColors.EmeraldDark)
                                    Text(
                                        text = "${snapshot.user2Name} → ${snapshot.user1Name}",
                                        fontSize = 11.sp,
                                        color = DefterdarColors.InkSecondary
                                    )
                                }
                                Text(
                                    text = formatMoney(halfShare, privacyMode, cur),
                                    style = moneyStyle(16, FontWeight.ExtraBold),
                                    color = DefterdarColors.EmeraldDark
                                )
                            }
                            if (snapshot.settlements.isNotEmpty()) {
                                Spacer(Modifier.height(10.dp))
                                HorizontalDivider(color = DefterdarColors.EmeraldBorder)
                                Spacer(Modifier.height(8.dp))
                                snapshot.settlements.take(5).forEach { st ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "${st.date.ifBlank { st.cycleStart }}${if (st.notes.isNotBlank()) " • ${st.notes}" else ""}",
                                            fontSize = 12.sp,
                                            color = DefterdarColors.InkPrimary,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = formatMoney(st.amount, privacyMode, cur),
                                            style = moneyStyle(12, FontWeight.Bold),
                                            color = DefterdarColors.EmeraldDark
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Taş Ocağı Sicili
                    item {
                        SectionHeader(title = "Taş Ocağı Yemek Sicili (Toplam: ${formatMoney(snapshot.tasOcagiAllTotal, privacyMode, cur)})")
                    }
                    if (snapshot.tasOcagiRecords.isEmpty()) {
                        item {
                            DefterdarCard {
                                Text("Henüz Taş Ocağı yemek kaydı yok.", fontSize = 13.sp, color = DefterdarColors.InkMuted)
                            }
                        }
                    } else {
                        items(snapshot.tasOcagiRecords, key = { it.id.ifBlank { "${it.date}_${it.totalPrice}" } }) { t ->
                            DefterdarCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text(t.merchant, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                        Text("${t.date} • ${t.cycleLabel} • ${t.paymentMethod}", fontSize = 11.sp, color = DefterdarColors.InkSecondary)
                                    }
                                    Text(
                                        text = formatMoney(t.totalPrice, privacyMode, cur),
                                        style = moneyStyle(14, FontWeight.ExtraBold),
                                        color = DefterdarColors.InkPrimary
                                    )
                                }
                            }
                        }
                    }

                    // Maaş & Gelirler
                    item {
                        Spacer(Modifier.height(4.dp))
                        SectionHeader(title = "Maaş & Ek Gelirler (${snapshot.incomes.size})")
                    }
                    if (snapshot.incomes.isEmpty()) {
                        item {
                            DefterdarCard { Text("Kayıtlı gelir bulunmuyor.", fontSize = 13.sp, color = DefterdarColors.InkMuted) }
                        }
                    } else {
                        items(snapshot.incomes, key = { it.id }) { inc ->
                            DefterdarCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(inc.title, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                        Text("${inc.date} • ${inc.category}", fontSize = 11.sp, color = DefterdarColors.InkSecondary)
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = formatMoney(inc.amount, privacyMode, cur),
                                            style = moneyStyle(14, FontWeight.ExtraBold),
                                            color = DefterdarColors.EmeraldDark
                                        )
                                        IconButton(onClick = { editTarget = EditTarget("Geliri Düzenle", "/api/incomes/${inc.id}", listOf(
                                                EditField("title", "Açıklama", inc.title),
                                                EditField("category", "Kategori", inc.category),
                                                EditField("amount", "Tutar", plainNum(inc.amount), EditKind.MONEY),
                                                EditField("date", "Tarih", inc.date, EditKind.DATE))) }, modifier = Modifier.size(36.dp)) {
                                            Icon(painter = painterResource(id = R.drawable.ic_edit), contentDescription = "Düzenle", tint = DefterdarColors.InkSecondary, modifier = Modifier.size(17.dp))
                                        }
                                        IconButton(
                                            onClick = {
                                                confirmOrDelete("Geliri Sil", "\"${inc.title}\" gelir kaydını silmek istiyor musunuz?") {
                                                    onDeleteIncome(inc.id)
                                                }
                                            },
                                            modifier = Modifier.size(34.dp)
                                        ) {
                                            Icon(painter = painterResource(id = R.drawable.ic_trash), contentDescription = "Sil", tint = DefterdarColors.Coral, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Banka Kesintileri
                    item {
                        Spacer(Modifier.height(4.dp))
                        SectionHeader(title = "Banka & KMH Kesintileri (${snapshot.bankDeductions.size})")
                    }
                    if (snapshot.bankDeductions.isEmpty()) {
                        item {
                            DefterdarCard { Text("Kayıtlı banka kesintisi bulunmuyor.", fontSize = 13.sp, color = DefterdarColors.InkMuted) }
                        }
                    } else {
                        items(snapshot.bankDeductions, key = { it.id }) { d ->
                            DefterdarCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(d.title, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                        Text("${d.date} • ${d.bankName} • ${d.category}", fontSize = 11.sp, color = DefterdarColors.InkSecondary)
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = formatMoney(d.amount, privacyMode, cur),
                                            style = moneyStyle(14, FontWeight.ExtraBold),
                                            color = DefterdarColors.Coral
                                        )
                                        IconButton(onClick = { editTarget = EditTarget("Kesintiyi Düzenle", "/api/bank-deductions/${d.id}", listOf(
                                                EditField("title", "Açıklama", d.title),
                                                EditField("category", "Kategori", d.category),
                                                EditField("bank_name", "Banka", d.bankName),
                                                EditField("amount", "Tutar", plainNum(d.amount), EditKind.MONEY),
                                                EditField("date", "Tarih", d.date, EditKind.DATE))) }, modifier = Modifier.size(36.dp)) {
                                            Icon(painter = painterResource(id = R.drawable.ic_edit), contentDescription = "Düzenle", tint = DefterdarColors.InkSecondary, modifier = Modifier.size(17.dp))
                                        }
                                        IconButton(
                                            onClick = {
                                                confirmOrDelete("Kesintiyi Sil", "\"${d.title}\" banka kesintisini silmek istiyor musunuz?") {
                                                    onDeleteDeduction(d.id)
                                                }
                                            },
                                            modifier = Modifier.size(34.dp)
                                        ) {
                                            Icon(painter = painterResource(id = R.drawable.ic_trash), contentDescription = "Sil", tint = DefterdarColors.Coral, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Borç / Kart Ödeme BottomSheet
    payTarget?.let { target ->
        var amountStr by remember { mutableStateOf("") }
        var dateStr by remember { mutableStateOf(todayIso()) }
        var err by remember { mutableStateOf("") }
        var saving by remember { mutableStateOf(false) }

        ModalBottomSheet(
            onDismissRequest = { if (!saving) payTarget = null },
            containerColor = DefterdarColors.SurfaceCard,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .imePadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(target.title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = DefterdarColors.InkPrimary)
                OutlinedTextField(
                    value = amountStr,
                    onValueChange = { amountStr = it; err = "" },
                    label = { Text(target.unitLabel) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = dateStr,
                    onValueChange = { dateStr = it; err = "" },
                    label = { Text("Ödeme Tarihi (YYYY-AA-GG)") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                if (err.isNotEmpty()) {
                    Text(err, color = DefterdarColors.Coral, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Button(
                    onClick = {
                        val amt = amountStr.replace(",", ".").toDoubleOrNull() ?: 0.0
                        val cleanDate = dateStr.ifBlank { todayIso() }.trim()
                        if (amt <= 0.0) {
                            err = "Lütfen sıfırdan büyük bir tutar girin."
                            return@Button
                        }
                        if (!com.example.defterdar.ui.isValidIsoDate(cleanDate)) {
                            err = "Tarih YYYY-AA-GG formatında olmalı."
                            return@Button
                        }
                        scope.launch {
                            saving = true
                            val ok = if (target.isCreditCard) {
                                onPayCreditCard(target.id, amt, cleanDate)
                            } else {
                                onPayHandDebt(target.id, amt, cleanDate)
                            }
                            saving = false
                            if (ok) payTarget = null else err = "Ödeme kaydedilemedi."
                        }
                    },
                    enabled = !saving,
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Emerald),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text(if (saving) "Kaydediliyor..." else "Ödemeyi İşle", fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    // Altın & Döviz Kurları Güncelleme Sheet (8 Kur)
    if (showRatesSheet) {
        var g24 by remember { mutableStateOf(snapshot.gram24.toString()) }
        var g22 by remember { mutableStateOf(snapshot.gram22.toString()) }
        var cey by remember { mutableStateOf(snapshot.ceyrek.toString()) }
        var yar by remember { mutableStateOf(snapshot.yarim.toString()) }
        var tam by remember { mutableStateOf(snapshot.tam.toString()) }
        var cum by remember { mutableStateOf(snapshot.cumhuriyet.toString()) }
        var usd by remember { mutableStateOf(snapshot.usd.toString()) }
        var eur by remember { mutableStateOf(snapshot.eur.toString()) }
        var saving by remember { mutableStateOf(false) }
        var fetchingLive by remember { mutableStateOf(false) }
        var liveMsg by remember { mutableStateOf("") }

        ModalBottomSheet(
            onDismissRequest = { if (!saving) showRatesSheet = false },
            containerColor = DefterdarColors.SurfaceCard,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Altın & Döviz Kurlarını Güncelle", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            fetchingLive = true
                            liveMsg = ""
                            val res = DefterdarApi.fetchLiveGoldPrices()
                            fetchingLive = false
                            res.onSuccess { m ->
                                m["gram_24"]?.takeIf { it > 0 }?.let { g24 = it.toString() }
                                m["gram_22"]?.takeIf { it > 0 }?.let { g22 = it.toString() }
                                m["ceyrek"]?.takeIf { it > 0 }?.let { cey = it.toString() }
                                m["yarim"]?.takeIf { it > 0 }?.let { yar = it.toString() }
                                m["tam"]?.takeIf { it > 0 }?.let { tam = it.toString() }
                                m["cumhuriyet"]?.takeIf { it > 0 }?.let { cum = it.toString() }
                                m["usd"]?.takeIf { it > 0 }?.let { usd = it.toString() }
                                m["eur"]?.takeIf { it > 0 }?.let { eur = it.toString() }
                                liveMsg = "Canlı piyasa kurları dolduruldu. İsterseniz elle düzenleyip kaydedin."
                            }.onFailure { err ->
                                liveMsg = err.message ?: "Canlı kurlar alınamadı."
                            }
                        }
                    },
                    enabled = !fetchingLive && !saving,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        if (fetchingLive) "Piyasa kurları çekiliyor..." else "Canlı Piyasa Kurlarını Çek",
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (liveMsg.isNotEmpty()) {
                    Text(liveMsg, fontSize = 12.sp, color = DefterdarColors.InkSecondary)
                }
                RateInputRow("24A Gram", g24, { g24 = it }, "22A Bilezik", g22, { g22 = it })
                RateInputRow("Çeyrek", cey, { cey = it }, "Yarım", yar, { yar = it })
                RateInputRow("Tam", tam, { tam = it }, "Cumhuriyet", cum, { cum = it })
                RateInputRow("USD ($)", usd, { usd = it }, "EUR (€)", eur, { eur = it })

                Button(
                    onClick = {
                        scope.launch {
                            saving = true
                            val ok = onUpdateGoldPrices(
                                g24.replace(",", ".").toDoubleOrNull() ?: snapshot.gram24,
                                g22.replace(",", ".").toDoubleOrNull() ?: snapshot.gram22,
                                cey.replace(",", ".").toDoubleOrNull() ?: snapshot.ceyrek,
                                yar.replace(",", ".").toDoubleOrNull() ?: snapshot.yarim,
                                tam.replace(",", ".").toDoubleOrNull() ?: snapshot.tam,
                                cum.replace(",", ".").toDoubleOrNull() ?: snapshot.cumhuriyet,
                                usd.replace(",", ".").toDoubleOrNull() ?: snapshot.usd,
                                eur.replace(",", ".").toDoubleOrNull() ?: snapshot.eur
                            )
                            saving = false
                            if (ok) showRatesSheet = false
                        }
                    },
                    enabled = !saving,
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.GoldDark),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text(if (saving) "Güncelleniyor..." else "Kurları Kaydet", fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    // Silme Onay Diyaloğu
    editTarget?.let { t ->
        EditRecordSheet(t.title, t.fields, onDismiss = { editTarget = null }) { body -> onEditRecord(t.path, body) }
    }

    deleteTarget?.let { dt ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = DefterdarColors.SurfaceCard,
            title = { Text(dt.title, fontWeight = FontWeight.Bold) },
            text = { Text(dt.message, fontSize = 14.sp, color = DefterdarColors.InkSecondary) },
            confirmButton = {
                Button(
                    onClick = {
                        val fn = dt.onConfirm
                        deleteTarget = null
                        fn()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Coral),
                    shape = RoundedCornerShape(10.dp)
                ) { Text("Sil", fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Vazgeç") } }
        )
    }

    if (showSettlementSheet) {
        val suggested = (snapshot.cycleOrtak / 2.0).let { if (it > 0) String.format(java.util.Locale.US, "%.2f", it) else "" }
        var amtStr by remember(showSettlementSheet) { mutableStateOf(suggested) }
        var notesStr by remember { mutableStateOf("") }
        var err by remember { mutableStateOf("") }
        var saving by remember { mutableStateOf(false) }

        ModalBottomSheet(
            onDismissRequest = { if (!saving) showSettlementSheet = false },
            containerColor = DefterdarColors.SurfaceCard,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .imePadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Ortak Ev Mahsuplaşma Kaydı", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = DefterdarColors.InkPrimary)
                Text("${snapshot.user2Name} → ${snapshot.user1Name} • Dönem: ${snapshot.cycleLabel.ifBlank { snapshot.cycleStart }}", fontSize = 12.sp, color = DefterdarColors.InkSecondary)
                OutlinedTextField(
                    value = amtStr,
                    onValueChange = { amtStr = it; err = "" },
                    label = { Text("Tutar ($cur)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = notesStr,
                    onValueChange = { notesStr = it },
                    label = { Text("Not (isteğe bağlı)") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                if (err.isNotEmpty()) {
                    Text(err, color = DefterdarColors.Coral, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Button(
                    onClick = {
                        val amt = amtStr.trim().replace(",", ".").toDoubleOrNull()
                        if (amt == null || amt <= 0.0) {
                            err = "Geçerli bir tutar girin."
                            return@Button
                        }
                        scope.launch {
                            saving = true
                            val ok = onAddSettlement(snapshot.cycleStart, amt, notesStr.trim())
                            saving = false
                            if (ok) showSettlementSheet = false else err = "Mahsuplaşma kaydedilemedi."
                        }
                    },
                    enabled = !saving,
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Emerald),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text(if (saving) "Kaydediliyor..." else "Mahsuplaşmayı Kaydet", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun RateCol(label: String, value: String) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(label, fontSize = 11.sp, color = DefterdarColors.GoldDark.copy(alpha = 0.8f))
        Text(value, style = moneyStyle(12, FontWeight.Bold), color = DefterdarColors.InkPrimary)
    }
}

@Composable
private fun RateInputRow(
    l1: String, v1: String, c1: (String) -> Unit,
    l2: String, v2: String, c2: (String) -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = v1,
            onValueChange = c1,
            label = { Text(l1, fontSize = 12.sp) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.weight(1f)
        )
        OutlinedTextField(
            value = v2,
            onValueChange = c2,
            label = { Text(l2, fontSize = 12.sp) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.weight(1f)
        )
    }
}
