package com.example.defterdar.ui.screens.add

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.defterdar.R
import com.example.defterdar.data.DefterdarApi
import com.example.defterdar.data.ExpenseAddResult
import com.example.defterdar.data.LedgerSnapshot
import com.example.defterdar.data.OfflineOutbox
import com.example.defterdar.ui.components.CategoryPickerDialog
import com.example.defterdar.ui.components.DateField
import com.example.defterdar.ui.formatMoney
import com.example.defterdar.ui.isValidIsoDate
import com.example.defterdar.ui.motion.pressScale
import com.example.defterdar.ui.parseMoney
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.DefterdarCorners
import com.example.defterdar.ui.theme.DefterdarSpacing
import com.example.defterdar.ui.theme.DefterdarSurface
import com.example.defterdar.ui.theme.DefterdarType
import com.example.defterdar.ui.todayIso
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.abs

@Composable
fun ExpenseAddForm(
    snapshot: LedgerSnapshot,
    draft: AddSheetDraft,
    saveScope: CoroutineScope,
    onOpenScanner: () -> Unit,
    onSaved: (String) -> Unit
) {
    val context = LocalContext.current.applicationContext
    val cur = snapshot.settings.currency
    val isSaving = draft.isSaving

    var errorMsg by remember { mutableStateOf("") }
    var showCategoryDialog by remember { mutableStateOf(false) }
    var showExtraOptions by remember { mutableStateOf(false) }
    var pendingDuplicateConfirm by remember { mutableStateOf(false) }

    val quickCategories = remember(snapshot.expenseCategories, snapshot.hiddenCategories, snapshot.categoryUsage) {
        val base = snapshot.pickableExpenseCategories.ifEmpty {
            listOf("Market", "Fırın & Unlu Mamul", "Yeme & İçme", "Ulaşım", "Diğer")
        }
        base.sortedByDescending { snapshot.categoryUsage[it] ?: 0 }.take(6)
    }

    LaunchedEffect(snapshot.hiddenCategories, draft.expenseCategory) {
        if (draft.expenseCategory in snapshot.hiddenCategories) {
            draft.expenseCategory = quickCategories.firstOrNull { it !in snapshot.hiddenCategories } ?: "Diğer"
        }
    }

    val recentMerchants = remember(snapshot.expenses) {
        snapshot.expenses
            .map { it.merchant }
            .filter { it.isNotBlank() && it != "Genel" }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(5)
            .map { it.key }
    }

    fun resolvedCategory(): String =
        if (draft.expenseIsTasOcagi) "Taş Ocağı Yemek Parası" else draft.expenseCategory

    // Açıklama boş bırakılırsa kategori adı yazılır (+ -> tutar -> Kaydet)
    fun resolvedItemName(): String =
        draft.expenseNote.trim().ifBlank { resolvedCategory() }

    fun performSaveExpense(cleanDate: String, amt: Double) {
        if (draft.isSaving) return
        val effectiveCategory = resolvedCategory()
        val effectiveItemName = resolvedItemName()
        val effectiveMerchant = draft.expenseMerchant.trim().ifBlank { "Genel" }
        val effectiveScope = if (draft.expenseIsSahsi) "sahsi" else "ortak"
        val effectivePayment = if (draft.expenseIsNakit) "Nakit / Banka Hesabı" else "Kredi Kartı"
        val effectiveCardId = if (draft.expenseIsNakit) "" else draft.expenseCardId
        val effectivePaidBy = snapshot.viewerUserId.ifBlank { DefterdarApi.currentUserId }.ifBlank { "user_1" }

        draft.isSaving = true
        saveScope.launch {
            errorMsg = ""
            val requestId = UUID.randomUUID().toString()
            val result = DefterdarApi.addExpenseWithResult(
                date = cleanDate,
                merchant = effectiveMerchant,
                itemName = effectiveItemName,
                category = effectiveCategory,
                amount = amt,
                scope = effectiveScope,
                paymentMethod = effectivePayment,
                isTasOcagi = draft.expenseIsTasOcagi,
                cardId = effectiveCardId,
                clientRequestId = requestId,
                paidBy = effectivePaidBy
            )
            when (result) {
                ExpenseAddResult.Saved -> {
                    var message = "Harcama kaydedildi."
                    if (draft.expenseRepeat) {
                        val recurringSaved = DefterdarApi.createRecurring(
                            "expense",
                            effectiveItemName,
                            amt,
                            effectiveCategory,
                            effectiveMerchant,
                            effectivePayment,
                            effectiveScope,
                            effectiveCardId,
                            markAppliedDate = cleanDate
                        )
                        if (!recurringSaved) {
                            message = "Harcama kaydedildi; ancak tekrar kuralı kaydedilemedi."
                        }
                    }
                    draft.isSaving = false
                    draft.clearExpenseAfterSave()
                    onSaved(message)
                }

                is ExpenseAddResult.Retryable -> {
                    try {
                    OfflineOutbox.enqueue(
                        context = context,
                        requestId = requestId,
                        date = cleanDate,
                        merchant = effectiveMerchant,
                        itemName = effectiveItemName,
                        category = effectiveCategory,
                        amount = amt,
                        scope = effectiveScope,
                        paymentMethod = effectivePayment,
                        isTasOcagi = draft.expenseIsTasOcagi,
                        cardId = effectiveCardId,
                        paidBy = effectivePaidBy
                    )
                    } catch (e: java.io.IOException) {
                        draft.isSaving = false
                        errorMsg = "Harcama kaydedilemedi: cihaza yazılamadı. Boş alanı kontrol edin."
                        return@launch
                    }
                    val corruptNotice = OfflineOutbox.consumeCorruptWarning(context)
                    draft.isSaving = false
                    val repeatNote = if (draft.expenseRepeat) " Tekrar kuralı çevrimdışı kaydedilemez." else ""
                    draft.clearExpenseAfterSave()
                    val queuedMsg = if (corruptNotice != null) {
                        "$corruptNotice Yeni harcama kuyruğa alındı."
                    } else {
                        "Sunucuya ulaşılamadı; harcama çevrimdışı kuyruğa alındı."
                    }
                    onSaved(queuedMsg + repeatNote)
                }

                is ExpenseAddResult.Rejected -> {
                    draft.isSaving = false
                    errorMsg = result.message
                }
            }
        }
    }

    if (pendingDuplicateConfirm) {
        val amt = parseMoney(draft.expenseAmount) ?: 0.0
        val cleanDate = draft.expenseDate.ifBlank { todayIso() }.trim()
        AlertDialog(
            onDismissRequest = { pendingDuplicateConfirm = false },
            containerColor = DefterdarColors.SurfaceCard,
            title = { Text("Benzer Harcama Zaten Var", style = DefterdarType.Title) },
            text = {
                Text(
                    "$cleanDate tarihinde aynı tutarda (${formatMoney(amt, false, cur)}) benzer bir kayıt bulunuyor. Yine de kaydetmek ister misiniz?",
                    style = DefterdarType.Body
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingDuplicateConfirm = false
                        performSaveExpense(cleanDate, amt)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Accent),
                    shape = DefterdarCorners.CardShape
                ) { Text("Yine de Kaydet", fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { pendingDuplicateConfirm = false }) { Text("İptal") } }
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Md)
    ) {
        // 1. Büyük tutar girişi
        OutlinedTextField(
            value = draft.expenseAmount,
            onValueChange = { draft.expenseAmount = it; errorMsg = "" },
            placeholder = {
                Text(
                    text = "$cur 0,00",
                    style = DefterdarType.Amount,
                    color = DefterdarColors.InkMuted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            prefix = {
                Text(cur, style = DefterdarType.Title, color = DefterdarColors.InkSecondary)
            },
            textStyle = DefterdarType.Amount.copy(
                color = DefterdarColors.InkPrimary,
                textAlign = TextAlign.Center
            ),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            singleLine = true,
            shape = DefterdarCorners.CardShape,
            modifier = Modifier.fillMaxWidth()
        )

        // 2. Kategori düğmeleri + Tümü
        val displayCategories = remember(quickCategories, draft.expenseCategory) {
            if (draft.expenseCategory.isNotBlank() && draft.expenseCategory !in quickCategories &&
                draft.expenseCategory !in snapshot.hiddenCategories
            ) {
                listOf(draft.expenseCategory) + quickCategories
            } else {
                quickCategories
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)) {
            items(displayCategories) { cat ->
                FilterChip(
                    selected = !draft.expenseIsTasOcagi && draft.expenseCategory == cat,
                    onClick = {
                        draft.expenseIsTasOcagi = false
                        draft.expenseCategory = cat
                        errorMsg = ""
                    },
                    label = { Text(cat, style = DefterdarType.Caption, fontWeight = FontWeight.SemiBold) }
                )
            }
            item {
                FilterChip(
                    selected = false,
                    onClick = { showCategoryDialog = true },
                    label = { Text("Tümü…", style = DefterdarType.Caption, fontWeight = FontWeight.SemiBold) }
                )
            }
        }

        // 3. Ortak | Şahsi ve Kart | Nakit
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)
        ) {
            SegmentedPair(
                leftLabel = "Ortak",
                rightLabel = "Şahsi",
                isRightSelected = draft.expenseIsSahsi,
                onSelectRight = { draft.expenseIsSahsi = it },
                modifier = Modifier.weight(1f)
            )
            SegmentedPair(
                leftLabel = "Kart",
                rightLabel = "Nakit",
                isRightSelected = draft.expenseIsNakit,
                onSelectRight = { draft.expenseIsNakit = it },
                modifier = Modifier.weight(1f)
            )
        }

        if (!draft.expenseIsNakit && snapshot.creditCards.isNotEmpty()) {
            val cardLabels = snapshot.creditCards.associate { "${it.bankName} • ${it.cardName}" to it.id }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)) {
                items(cardLabels.keys.toList()) { lbl ->
                    val cid = cardLabels[lbl].orEmpty()
                    FilterChip(
                        selected = draft.expenseCardId == cid,
                        onClick = { draft.expenseCardId = if (draft.expenseCardId == cid) "" else cid },
                        label = { Text(lbl, style = DefterdarType.Caption) }
                    )
                }
            }
        }

        // 4. Mağaza / açıklama (açıklama boşsa kategori adı yazılır)
        OutlinedTextField(
            value = draft.expenseMerchant,
            onValueChange = { draft.expenseMerchant = it },
            label = { Text("Mağaza (opsiyonel)") },
            singleLine = true,
            shape = DefterdarCorners.CardShape,
            modifier = Modifier.fillMaxWidth()
        )
        if (recentMerchants.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)) {
                items(recentMerchants) { m ->
                    FilterChip(
                        selected = draft.expenseMerchant == m,
                        onClick = { draft.expenseMerchant = m },
                        label = { Text(m, style = DefterdarType.Caption) }
                    )
                }
            }
        }
        OutlinedTextField(
            value = draft.expenseNote,
            onValueChange = { draft.expenseNote = it; errorMsg = "" },
            label = { Text("Açıklama (boşsa: ${resolvedCategory()})") },
            singleLine = true,
            shape = DefterdarCorners.CardShape,
            modifier = Modifier.fillMaxWidth()
        )

        // 5. İsteğe bağlı detaylar (Tarih, +1 Poşet, Taş Ocağı, Tekrarla)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = { showExtraOptions = !showExtraOptions }) {
                Text(
                    text = if (showExtraOptions) "Detayları gizle ▴" else "Tarih, poşet ve tekrar ▾",
                    style = DefterdarType.Caption,
                    fontWeight = FontWeight.SemiBold,
                    color = DefterdarColors.InkSecondary
                )
            }
            TextButton(
                enabled = !isSaving,
                onClick = {
                    if (draft.isSaving) return@TextButton
                    draft.isSaving = true
                    saveScope.launch {
                        val ok = DefterdarApi.addExpense(
                            date = draft.expenseDate.ifBlank { todayIso() },
                            merchant = draft.expenseMerchant.ifBlank { "Market" },
                            itemName = "Plastik Market Poşeti",
                            category = "Poşet & Ambalaj",
                            amount = 1.0,
                            scope = "ortak",
                            paymentMethod = if (draft.expenseIsNakit) "Nakit / Banka Hesabı" else "Kredi Kartı",
                            isTasOcagi = false
                        )
                        draft.isSaving = false
                        if (ok) onSaved("1 Poşet eklendi.") else errorMsg = DefterdarApi.errorOr("Poşet eklenemedi.")
                    }
                }
            ) {
                Text("+1 Poşet", style = DefterdarType.Caption, fontWeight = FontWeight.Bold, color = DefterdarColors.Accent)
            }
        }

        if (showExtraOptions) {
            DateField(
                value = draft.expenseDate,
                onValueChange = { draft.expenseDate = it; errorMsg = "" },
                label = "Tarih (YYYY-AA-GG)"
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = draft.expenseIsTasOcagi,
                    onCheckedChange = {
                        draft.expenseIsTasOcagi = it
                        if (it) draft.expenseIsSahsi = true
                    }
                )
                Text("Taş Ocağı Yemek Parası (Şahsi)", style = DefterdarType.Caption, color = DefterdarColors.InkSecondary)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = draft.expenseRepeat, onCheckedChange = { draft.expenseRepeat = it })
                Text("Her dönem tekrarla", style = DefterdarType.Caption, color = DefterdarColors.InkSecondary)
            }
        }

        if (errorMsg.isNotBlank()) {
            Text(errorMsg, style = DefterdarType.Caption, color = DefterdarColors.Danger, fontWeight = FontWeight.SemiBold)
        }

        // 6. Alt aksiyon satırı: Fiş tara | KAYDET
        val scanInteraction = remember { MutableInteractionSource() }
        val saveInteraction = remember { MutableInteractionSource() }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)
        ) {
            OutlinedButton(
                onClick = onOpenScanner,
                enabled = !isSaving,
                interactionSource = scanInteraction,
                shape = DefterdarCorners.CardShape,
                modifier = Modifier
                    .weight(0.45f)
                    .height(DefterdarSurface.MinTouchTarget)
                    .pressScale(scanInteraction, enabled = !isSaving)
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_camera),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.size(DefterdarSpacing.Xs))
                Text("Fiş tara", style = DefterdarType.Body, fontWeight = FontWeight.SemiBold)
            }
            Button(
                onClick = {
                    val amt = parseMoney(draft.expenseAmount) ?: 0.0
                    val cleanDate = draft.expenseDate.ifBlank { todayIso() }.trim()
                    if (!isValidIsoDate(cleanDate)) {
                        errorMsg = "Tarih YYYY-AA-GG formatında olmalı."
                        return@Button
                    }
                    if (amt <= 0.0) {
                        errorMsg = "Geçerli bir tutar girin."
                        return@Button
                    }
                    if (draft.isSaving) return@Button
                    val effectiveName = resolvedItemName()
                    fun matches(date: String, total: Double, item: String, merchant: String) =
                        date == cleanDate && abs(total - amt) < 0.01 &&
                            (item.equals(effectiveName, ignoreCase = true) ||
                                (draft.expenseMerchant.isNotBlank() && merchant.equals(draft.expenseMerchant.trim(), ignoreCase = true)))
                    draft.isSaving = true // kontrol sürerken ikinci dokunuş yeni kayıt açmasın
                    saveScope.launch {
                        val pending = try {
                            OfflineOutbox.pending(context)
                        } catch (e: java.io.IOException) {
                            emptyList() // kuyruk okunamazsa kayıt yine denenir
                        }
                        val hasDuplicate = snapshot.expenses.any { matches(it.date, it.totalPrice, it.itemName, it.merchant) } ||
                            pending.any { matches(it.date, it.amount, it.itemName, it.merchant) }
                        draft.isSaving = false
                        if (hasDuplicate) {
                            pendingDuplicateConfirm = true
                        } else {
                            performSaveExpense(cleanDate, amt)
                        }
                    }
                },
                enabled = !isSaving,
                interactionSource = saveInteraction,
                colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Accent),
                shape = DefterdarCorners.CardShape,
                modifier = Modifier
                    .weight(0.55f)
                    .height(DefterdarSurface.MinTouchTarget)
                    .pressScale(saveInteraction, enabled = !isSaving)
            ) {
                Text(
                    text = if (isSaving) "Kaydediliyor..." else "KAYDET",
                    style = DefterdarType.Body,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }

    if (showCategoryDialog) {
        CategoryPickerDialog(
            categories = snapshot.pickableExpenseCategories.ifEmpty { listOf("Market", "Fırın & Unlu Mamul", "Yeme & İçme", "Diğer") },
            usage = snapshot.categoryUsage,
            selected = draft.expenseCategory,
            onPick = {
                draft.expenseIsTasOcagi = false
                draft.expenseCategory = it
                showCategoryDialog = false
            },
            onDismiss = { showCategoryDialog = false }
        )
    }
}

@Composable
private fun SegmentedPair(
    leftLabel: String,
    rightLabel: String,
    isRightSelected: Boolean,
    onSelectRight: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = DefterdarCorners.CardShape,
        color = DefterdarColors.SurfaceSubtle,
        border = BorderStroke(DefterdarSurface.DividerThickness, DefterdarColors.Divider),
        modifier = modifier.height(DefterdarSurface.MinTouchTarget)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            PairSegment(
                label = leftLabel,
                selected = !isRightSelected,
                onClick = { onSelectRight(false) },
                modifier = Modifier.weight(1f)
            )
            PairSegment(
                label = rightLabel,
                selected = isRightSelected,
                onClick = { onSelectRight(true) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun PairSegment(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = DefterdarCorners.CardShape,
        color = if (selected) DefterdarColors.Accent else Color.Transparent,
        modifier = modifier.height(42.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = DefterdarType.Caption,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) Color.White else DefterdarColors.InkSecondary
            )
        }
    }
}
