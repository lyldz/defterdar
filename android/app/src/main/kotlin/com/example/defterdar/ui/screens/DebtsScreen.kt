package com.example.defterdar.ui.screens

import com.example.defterdar.data.DefterdarApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.defterdar.R
import com.example.defterdar.data.LedgerSnapshot
import com.example.defterdar.ui.assetDisplayName
import com.example.defterdar.ui.components.DateField
import com.example.defterdar.ui.components.EditField
import com.example.defterdar.ui.components.EditKind
import com.example.defterdar.ui.components.EditRecordSheet
import com.example.defterdar.ui.components.SectionHeader
import com.example.defterdar.ui.SettlementBalance
import com.example.defterdar.ui.formatMoney
import com.example.defterdar.ui.isValidIsoDate
import com.example.defterdar.ui.parseMoney
import com.example.defterdar.ui.isMoneyAsset
import com.example.defterdar.ui.parseQuantity
import com.example.defterdar.ui.plainNumber
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.DefterdarCorners
import com.example.defterdar.ui.theme.DefterdarSpacing
import com.example.defterdar.ui.theme.DefterdarSurface
import com.example.defterdar.ui.theme.DefterdarType
import com.example.defterdar.ui.todayIso
import kotlinx.coroutines.launch

private data class PayTarget(
    val id: String,
    val title: String,
    val unitLabel: String,
    val isCreditCard: Boolean,
    val isMoney: Boolean = true
)

private data class DebtDeleteTarget(
    val title: String,
    val message: String,
    val onConfirm: () -> Unit
)

private data class DebtEditTarget(
    val title: String,
    val path: String,
    val fields: List<EditField>
)

/**
 * Ödemeler → Borçlar:
 * Elden / Altın borçları, Kredi kartı ekstre borçları ve Ortak Ev Mahsuplaşma.
 * (Gelirler İşlemler → Gelirler'e, Kurlar ve Yemek Sicili Diğer'e taşındı.)
 */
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
    onAddDebtClick: () -> Unit,
    onAddCardClick: () -> Unit,
    onEditRecord: suspend (String, Map<String, Any>) -> Boolean,
    onAddSettlement: suspend (String, Double, String, String, String) -> Boolean = { _, _, _, _, _ -> false }
) {
    val cur = snapshot.settings.currency
    val scope = rememberCoroutineScope()
    var payTarget by remember { mutableStateOf<PayTarget?>(null) }
    var deleteTarget by remember { mutableStateOf<DebtDeleteTarget?>(null) }
    var editTarget by remember { mutableStateOf<DebtEditTarget?>(null) }
    var showSettlementSheet by remember { mutableStateOf(false) }

    fun confirmOrDelete(title: String, msg: String, action: () -> Unit) {
        if (snapshot.settings.confirmBeforeDelete) {
            deleteTarget = DebtDeleteTarget(title, msg, action)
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
            verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Md),
            modifier = Modifier.fillMaxSize()
        ) {
            // 1. ELDEN & ALTIN BORÇLARI
            item {
                SectionHeader(
                    title = "Elden & Altın Borçları (${snapshot.handDebts.size})",
                    actionText = "+ Ekle",
                    onActionClick = onAddDebtClick
                )
            }
            if (snapshot.handDebts.isEmpty()) {
                item {
                    Text(
                        text = "Kayıtlı elden veya altın borcu bulunmuyor.",
                        style = DefterdarType.Body,
                        color = DefterdarColors.InkMuted
                    )
                }
            } else {
                itemsIndexed(snapshot.handDebts, key = { _, h -> h.id }) { idx, h ->
                    val orig = h.originalAmount.coerceAtLeast(h.remainingAmount).coerceAtLeast(0.0001)
                    val paidRatio = (h.paidAmount / orig).toFloat().coerceIn(0f, 1f)
                    val paidPct = (paidRatio * 100).toInt()

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = DefterdarSpacing.Sm),
                        verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(h.creditor, style = DefterdarType.BodyStrong, color = DefterdarColors.InkPrimary)
                                Text(
                                    text = "${h.subtab} • Kalan: ${if (privacyMode) "***" else h.remainingAmount} ${assetDisplayName(h.assetType)}",
                                    style = DefterdarType.Caption,
                                    color = DefterdarColors.InkSecondary
                                )
                                if (h.notes.isNotBlank()) {
                                    Text(h.notes, style = DefterdarType.Caption, color = DefterdarColors.InkMuted)
                                }
                            }
                            if (h.rateMissing) {
                                Text(
                                    text = "Kur girilmedi",
                                    style = DefterdarType.AmountBody,
                                    color = DefterdarColors.Danger
                                )
                            } else {
                                Text(
                                    text = formatMoney(h.remainingTlValue, privacyMode, cur),
                                    style = DefterdarType.AmountBody,
                                    color = if (h.remainingTlValue > 0.0) DefterdarColors.Danger else DefterdarColors.Income
                                )
                            }
                        }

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
                                    .background(DefterdarColors.Accent)
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "%$paidPct ödendi • ${h.borrowDate}",
                                style = DefterdarType.Caption,
                                color = DefterdarColors.InkMuted
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (h.remainingAmount > 0.0) {
                                    Button(
                                        onClick = {
                                            payTarget = PayTarget(
                                                id = h.id,
                                                title = "${h.creditor} — Borç Ödemesi",
                                                unitLabel = "Ödenen Miktar (${assetDisplayName(h.assetType)})",
                                                isCreditCard = false,
                                                isMoney = isMoneyAsset(h.assetType)
                                            )
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Accent),
                                        shape = DefterdarCorners.CardShape,
                                        modifier = Modifier.defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
                                    ) {
                                        Text("Öde", style = DefterdarType.Caption, fontWeight = FontWeight.Bold)
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        editTarget = DebtEditTarget(
                                            "Borcu Düzenle",
                                            "/api/hand-debts/${h.id}",
                                            listOf(
                                                EditField("creditor", "Alacaklı", h.creditor),
                                                EditField("borrowed_amount", "Borç Miktarı", plainNumber(h.originalAmount), if (isMoneyAsset(h.assetType)) EditKind.MONEY else EditKind.QUANTITY),
                                                EditField("borrow_date", "Alış Tarihi", h.borrowDate, EditKind.DATE),
                                                EditField("notes", "Not", h.notes)
                                            )
                                        )
                                    },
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
                                        confirmOrDelete(
                                            "Borcu Sil",
                                            "\"${h.creditor}\" borç kaydını silmek istediğinize emin misiniz?"
                                        ) { onDeleteHandDebt(h.id) }
                                    },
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

                        if (idx < snapshot.handDebts.lastIndex) {
                            HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
                        }
                    }
                }
            }

            // 2. KREDİ KARTLARI
            item {
                Spacer(Modifier.height(DefterdarSpacing.Sm))
                HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
                Spacer(Modifier.height(DefterdarSpacing.Sm))
                SectionHeader(
                    title = "Kredi Kartları (${snapshot.creditCards.size})",
                    actionText = "+ Ekle",
                    onActionClick = onAddCardClick
                )
            }
            if (snapshot.creditCards.isEmpty()) {
                item {
                    Text(
                        text = "Kayıtlı kredi kartı ekstre borcu bulunmuyor.",
                        style = DefterdarType.Body,
                        color = DefterdarColors.InkMuted
                    )
                }
            } else {
                itemsIndexed(snapshot.creditCards, key = { _, c -> c.id }) { idx, c ->
                    val stmt = c.statementDebt.coerceAtLeast(c.remainingDebt).coerceAtLeast(0.01)
                    val paidRatio = (c.paidAmount / stmt).toFloat().coerceIn(0f, 1f)
                    val paidPct = (paidRatio * 100).toInt()

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = DefterdarSpacing.Sm),
                        verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${c.bankName} • ${c.cardName}", style = DefterdarType.BodyStrong, color = DefterdarColors.InkPrimary)
                                Text(
                                    text = "Son Ödeme: ${c.dueDate.ifBlank { "Belirtilmedi" }} • Asgari: ${formatMoney(c.minPayment, privacyMode, cur)}",
                                    style = DefterdarType.Caption,
                                    color = DefterdarColors.InkSecondary
                                )
                                if (c.cycleSpend > 0.0) {
                                    Text(
                                        text = "Dönem harcaması: ${formatMoney(c.cycleSpend, privacyMode, cur)}",
                                        style = DefterdarType.Caption,
                                        fontWeight = FontWeight.SemiBold,
                                        color = DefterdarColors.Accent
                                    )
                                }
                            }
                            Text(
                                text = formatMoney(c.remainingDebt, privacyMode, cur),
                                style = DefterdarType.AmountBody,
                                color = if (c.remainingDebt > 0.0) DefterdarColors.Danger else DefterdarColors.Income
                            )
                        }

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
                                    .background(DefterdarColors.Income)
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("%$paidPct ödendi", style = DefterdarType.Caption, color = DefterdarColors.InkMuted)
                            Row(verticalAlignment = Alignment.CenterVertically) {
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
                                        colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Accent),
                                        shape = DefterdarCorners.CardShape,
                                        modifier = Modifier.defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
                                    ) {
                                        Text("Öde", style = DefterdarType.Caption, fontWeight = FontWeight.Bold)
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        editTarget = DebtEditTarget(
                                            "Kart Borcunu Düzenle",
                                            "/api/credit-cards/${c.id}",
                                            listOf(
                                                EditField("bank_name", "Banka", c.bankName),
                                                EditField("card_name", "Kart Adı / Dönem", c.cardName),
                                                EditField("statement_debt", "Dönem Borcu", plainNumber(c.statementDebt), EditKind.MONEY),
                                                EditField("new_statement", "Yeni ekstre (önceki ödemeler kapansın)", "false", EditKind.CHECK),
                                                EditField("min_payment", "Asgari", plainNumber(c.minPayment), EditKind.MONEY),
                                                EditField("due_date", "Son Ödeme", c.dueDate, EditKind.DATE)
                                            )
                                        )
                                    },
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
                                        confirmOrDelete(
                                            "Kart Borcunu Sil",
                                            "\"${c.bankName} ${c.cardName}\" kaydını silmek istediğinize emin misiniz?"
                                        ) { onDeleteCreditCard(c.id) }
                                    },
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

                        if (idx < snapshot.creditCards.lastIndex) {
                            HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
                        }
                    }
                }
            }

            // 3. ORTAK EV MAHSUPLAŞMA (2. Kullanıcı)
            item {
                val settlementNet = snapshot.settlementNet
                Spacer(Modifier.height(DefterdarSpacing.Sm))
                HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
                Spacer(Modifier.height(DefterdarSpacing.Sm))
                SectionHeader(
                    title = "Ortak Ev Mahsuplaşma",
                    actionText = "+ Ekle",
                    onActionClick = { showSettlementSheet = true }
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = DefterdarSpacing.Sm),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Ortak hesap kalanı", style = DefterdarType.Body, color = DefterdarColors.InkSecondary)
                        Text(SettlementBalance.directionLabel(snapshot), style = DefterdarType.Caption, color = DefterdarColors.InkMuted)
                    }
                    Text(
                        text = formatMoney(SettlementBalance.amount(settlementNet), privacyMode, cur),
                        style = DefterdarType.AmountTitle,
                        color = when {
                            SettlementBalance.isSettled(settlementNet) -> DefterdarColors.InkSecondary
                            settlementNet > 0 -> DefterdarColors.Income
                            else -> DefterdarColors.Danger
                        }
                    )
                }
                if (snapshot.settlements.isNotEmpty()) {
                    HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
                    snapshot.settlements.take(5).forEachIndexed { idx, st ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = DefterdarSpacing.Sm),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${st.date.ifBlank { st.cycleStart }}${if (st.notes.isNotBlank()) " • ${st.notes}" else ""}",
                                style = DefterdarType.Caption,
                                color = DefterdarColors.InkPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = formatMoney(st.amount, privacyMode, cur),
                                style = DefterdarType.AmountCaption,
                                color = DefterdarColors.IncomeDark
                            )
                        }
                        if (idx < snapshot.settlements.take(5).lastIndex) {
                            HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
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
            shape = DefterdarCorners.TopSheetShape
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .imePadding()
                    .padding(horizontal = DefterdarSpacing.Lg)
                    .padding(bottom = DefterdarSpacing.Xl),
                verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Md)
            ) {
                Text(target.title, style = DefterdarType.Title, color = DefterdarColors.InkPrimary)
                OutlinedTextField(
                    value = amountStr,
                    onValueChange = { amountStr = it; err = "" },
                    label = { Text(target.unitLabel) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier.fillMaxWidth()
                )
                DateField(value = dateStr, onValueChange = { dateStr = it; err = "" }, label = "Ödeme Tarihi (YYYY-AA-GG)")
                if (err.isNotBlank()) Text(err, style = DefterdarType.Caption, color = DefterdarColors.Danger)
                Button(
                    onClick = {
                        val amt = (if (target.isMoney) parseMoney(amountStr) else parseQuantity(amountStr)) ?: 0.0
                        if (amt <= 0.0) { err = "Geçerli bir tutar girin."; return@Button }
                        if (!isValidIsoDate(dateStr)) { err = "Tarih YYYY-AA-GG formatında olmalı."; return@Button }
                        if (saving) return@Button
                        saving = true
                        scope.launch {
                            val ok = if (target.isCreditCard) {
                                onPayCreditCard(target.id, amt, dateStr.trim())
                            } else {
                                onPayHandDebt(target.id, amt, dateStr.trim())
                            }
                            saving = false
                            if (ok) payTarget = null else {
                                val rateMissing = !target.isCreditCard &&
                                    snapshot.handDebts.any { it.id == target.id && it.rateMissing }
                                err = if (rateMissing) "Bu varlık için kur girilmemiş. Önce Kurlar bölümünden kuru girin."
                                else DefterdarApi.errorOr("Ödeme kaydedilemedi.")
                            }
                        }
                    },
                    enabled = !saving,
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Accent),
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier.fillMaxWidth().height(DefterdarSurface.MinTouchTarget)
                ) {
                    Text(if (saving) "İşleniyor..." else "Ödemeyi Kaydet", style = DefterdarType.Body, fontWeight = FontWeight.Bold)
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

    if (showSettlementSheet) {
        val suggested = SettlementBalance.suggestedAmountText(snapshot.settlementNet)
        val settleDirection = SettlementBalance.direction(snapshot.settlementNet)
        var amtStr by remember(showSettlementSheet) { mutableStateOf(suggested) }
        var notesStr by remember { mutableStateOf("") }
        var err by remember { mutableStateOf("") }
        var saving by remember { mutableStateOf(false) }

        ModalBottomSheet(
            onDismissRequest = { if (!saving) showSettlementSheet = false },
            containerColor = DefterdarColors.SurfaceCard,
            shape = DefterdarCorners.TopSheetShape
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .imePadding()
                    .padding(horizontal = DefterdarSpacing.Lg)
                    .padding(bottom = DefterdarSpacing.Xl),
                verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Md)
            ) {
                Text("Ortak Ev Mahsuplaşma Kaydı", style = DefterdarType.Title, color = DefterdarColors.InkPrimary)
                Text(
                    "${SettlementBalance.directionLabel(snapshot)} • Dönem: ${snapshot.cycleLabel.ifBlank { snapshot.cycleStart }}",
                    style = DefterdarType.Caption,
                    color = DefterdarColors.InkSecondary
                )
                OutlinedTextField(
                    value = amtStr,
                    onValueChange = { amtStr = it; err = "" },
                    label = { Text("Tutar ($cur)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = notesStr,
                    onValueChange = { notesStr = it },
                    label = { Text("Not (isteğe bağlı)") },
                    singleLine = true,
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier.fillMaxWidth()
                )
                if (err.isNotBlank()) Text(err, style = DefterdarType.Caption, color = DefterdarColors.Danger)
                Button(
                    onClick = {
                        val amt = parseMoney(amtStr)
                        if (amt == null || amt <= 0.0) {
                            err = "Geçerli bir tutar girin."
                            return@Button
                        }
                        if (saving) return@Button
                        saving = true
                        scope.launch {
                            val ok = onAddSettlement(
                                snapshot.cycleStart, amt, notesStr.trim(),
                                (settleDirection ?: (SettlementBalance.FROM_USER_2 to SettlementBalance.FROM_USER_1)).first,
                                (settleDirection ?: (SettlementBalance.FROM_USER_2 to SettlementBalance.FROM_USER_1)).second
                            )
                            saving = false
                            if (ok) showSettlementSheet = false else err = DefterdarApi.errorOr("Mahsuplaşma kaydedilemedi.")
                        }
                    },
                    enabled = !saving,
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Accent),
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier.fillMaxWidth().height(DefterdarSurface.MinTouchTarget)
                ) {
                    Text(if (saving) "Kaydediliyor..." else "Mahsuplaşmayı Kaydet", style = DefterdarType.Body, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
