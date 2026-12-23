package com.example.defterdar.ui.screens.add

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import com.example.defterdar.data.DefterdarApi
import com.example.defterdar.data.LedgerSnapshot
import com.example.defterdar.ui.components.DateField
import com.example.defterdar.ui.isValidIsoDate
import com.example.defterdar.ui.isValidYearMonth
import com.example.defterdar.ui.parseMoney
import com.example.defterdar.ui.parseOptionalMoney
import com.example.defterdar.ui.isMoneyAsset
import com.example.defterdar.ui.parseQuantity
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.DefterdarCorners
import com.example.defterdar.ui.theme.DefterdarSpacing
import com.example.defterdar.ui.theme.DefterdarSurface
import com.example.defterdar.ui.theme.DefterdarType
import com.example.defterdar.ui.todayIso
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
fun IncomeAddForm(
    snapshot: LedgerSnapshot,
    draft: AddSheetDraft,
    saveScope: CoroutineScope,
    onSaved: (String) -> Unit
) {
    val isSaving = draft.isSaving
    var err by remember { mutableStateOf("") }
    val incCats = snapshot.pickableIncomeCategories.filter { !it.startsWith("Maaş") }.ifEmpty { listOf("Diğer Gelir") }
    val dedCats = snapshot.pickableDeductionCategories.ifEmpty { listOf("Banka Kesintisi / Masraf") }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)) {
            FilterChip(
                selected = draft.incomeSub == 0,
                onClick = { draft.incomeSub = 0; if (draft.incomeTitle.isBlank()) draft.incomeTitle = "Aylık Maaş"; err = "" },
                label = { Text("Maaş & KMH") }
            )
            FilterChip(
                selected = draft.incomeSub == 1,
                onClick = { draft.incomeSub = 1; if (draft.incomeTitle == "Aylık Maaş") draft.incomeTitle = ""; err = "" },
                label = { Text("Ek Gelir") }
            )
            FilterChip(
                selected = draft.incomeSub == 2,
                onClick = { draft.incomeSub = 2; if (draft.incomeTitle == "Aylık Maaş") draft.incomeTitle = ""; err = "" },
                label = { Text("Kesinti") }
            )
        }

        when (draft.incomeSub) {
            0 -> {
                OutlinedTextField(
                    value = draft.incomeTitle,
                    onValueChange = { draft.incomeTitle = it },
                    label = { Text("Açıklama") },
                    singleLine = true,
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)) {
                    OutlinedTextField(
                        value = draft.incomeGross,
                        onValueChange = { draft.incomeGross = it },
                        label = { Text("Hak Edilen") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        shape = DefterdarCorners.CardShape,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = draft.incomeDeduction,
                        onValueChange = { draft.incomeDeduction = it },
                        label = { Text("Kesilen") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        shape = DefterdarCorners.CardShape,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = draft.incomeNet,
                    onValueChange = { draft.incomeNet = it; err = "" },
                    label = { Text("Hesaba Net Yatan *") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)) {
                    OutlinedTextField(
                        value = draft.incomeBank,
                        onValueChange = { draft.incomeBank = it },
                        label = { Text("Banka") },
                        singleLine = true,
                        shape = DefterdarCorners.CardShape,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = draft.incomeKmh,
                        onValueChange = { draft.incomeKmh = it },
                        label = { Text("KMH Kesintisi") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        shape = DefterdarCorners.CardShape,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (err.isNotBlank()) Text(err, style = DefterdarType.Caption, color = DefterdarColors.Danger)
                Button(
                    onClick = {
                        val net = parseMoney(draft.incomeNet) ?: 0.0
                        if (net <= 0.0) { err = "Net yatan tutarı girin."; return@Button }
                        val gross = parseOptionalMoney(draft.incomeGross)
                        val withheld = parseOptionalMoney(draft.incomeDeduction)
                        val kmh = parseOptionalMoney(draft.incomeKmh)
                        if (gross == null || withheld == null || kmh == null || gross < 0.0 || withheld < 0.0 || kmh < 0.0) {
                            err = "Brüt, kesilen veya KMH tutarı geçersiz."
                            return@Button
                        }
                        if (draft.isSaving) return@Button
                        draft.isSaving = true
                        saveScope.launch {
                            val ok = DefterdarApi.addPayroll(
                                todayIso(),
                                draft.incomeTitle.ifBlank { "Aylık Maaş" },
                                gross,
                                withheld,
                                net,
                                kmh,
                                draft.incomeBank
                            )
                            draft.isSaving = false
                            if (ok) {
                                draft.clearIncomeAfterSave()
                                onSaved("Maaş kaydedildi.")
                            } else err = DefterdarApi.errorOr("Kaydedilemedi.")
                        }
                    },
                    enabled = !isSaving,
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Income),
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier.fillMaxWidth().height(DefterdarSurface.MinTouchTarget)
                ) { Text("Maaş & KMH Kaydet", style = DefterdarType.Body, fontWeight = FontWeight.Bold) }
            }

            1 -> {
                OutlinedTextField(
                    value = draft.incomeAmount,
                    onValueChange = { draft.incomeAmount = it; err = "" },
                    label = { Text("Tutar *") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)) {
                    items(incCats) { c ->
                        FilterChip(selected = draft.incomeCategory == c, onClick = { draft.incomeCategory = c }, label = { Text(c, style = DefterdarType.Caption) })
                    }
                }
                OutlinedTextField(
                    value = draft.incomeTitle,
                    onValueChange = { draft.incomeTitle = it; err = "" },
                    label = { Text("Açıklama (boşsa: ${draft.incomeCategory})") },
                    singleLine = true,
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier.fillMaxWidth()
                )
                DateField(draft.incomeDate, { draft.incomeDate = it; err = "" })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = draft.incomeRepeat, onCheckedChange = { draft.incomeRepeat = it })
                    Text("Her dönem tekrarla", style = DefterdarType.Caption, color = DefterdarColors.InkSecondary)
                }
                if (err.isNotBlank()) Text(err, style = DefterdarType.Caption, color = DefterdarColors.Danger)
                Button(
                    onClick = {
                        val amt = parseMoney(draft.incomeAmount) ?: 0.0
                        val effectiveTitle = draft.incomeTitle.trim().ifBlank { draft.incomeCategory.ifBlank { "Ek Gelir" } }
                        if (amt <= 0.0) { err = "Geçerli bir tutar girin."; return@Button }
                        if (!isValidIsoDate(draft.incomeDate)) { err = "Tarih YYYY-AA-GG formatında olmalı."; return@Button }
                        if (draft.isSaving) return@Button
                        draft.isSaving = true
                        saveScope.launch {
                            val ok = DefterdarApi.addIncome(draft.incomeDate.trim(), draft.incomeCategory, effectiveTitle, amt)
                            var repeatFailed = false
                            if (ok && draft.incomeRepeat) {
                                repeatFailed = !DefterdarApi.createRecurring("income", effectiveTitle, amt, draft.incomeCategory, markAppliedDate = draft.incomeDate.trim())
                            }
                            draft.isSaving = false
                            if (ok) {
                                draft.clearIncomeAfterSave()
                                onSaved(if (repeatFailed) "Ek gelir kaydedildi. Tekrar kuralı kaydedilemedi." else "Ek gelir kaydedildi.")
                            } else err = DefterdarApi.errorOr("Kaydedilemedi.")
                        }
                    },
                    enabled = !isSaving,
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Income),
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier.fillMaxWidth().height(DefterdarSurface.MinTouchTarget)
                ) { Text("Ek Gelir Kaydet", style = DefterdarType.Body, fontWeight = FontWeight.Bold) }
            }

            else -> {
                OutlinedTextField(
                    value = draft.incomeAmount,
                    onValueChange = { draft.incomeAmount = it; err = "" },
                    label = { Text("Tutar *") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = draft.incomeBank,
                    onValueChange = { draft.incomeBank = it },
                    label = { Text("Banka / Kurum") },
                    singleLine = true,
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)) {
                    items(dedCats) { c ->
                        FilterChip(selected = draft.deductionCategory == c, onClick = { draft.deductionCategory = c }, label = { Text(c, style = DefterdarType.Caption) })
                    }
                }
                OutlinedTextField(
                    value = draft.incomeTitle,
                    onValueChange = { draft.incomeTitle = it; err = "" },
                    label = { Text("Açıklama (boşsa: ${draft.deductionCategory})") },
                    singleLine = true,
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier.fillMaxWidth()
                )
                DateField(draft.incomeDate, { draft.incomeDate = it; err = "" })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = draft.incomeRepeat, onCheckedChange = { draft.incomeRepeat = it })
                    Text("Her dönem tekrarla", style = DefterdarType.Caption, color = DefterdarColors.InkSecondary)
                }
                if (err.isNotBlank()) Text(err, style = DefterdarType.Caption, color = DefterdarColors.Danger)
                Button(
                    onClick = {
                        val amt = parseMoney(draft.incomeAmount) ?: 0.0
                        val effectiveTitle = draft.incomeTitle.trim().ifBlank { draft.deductionCategory.ifBlank { "Banka Kesintisi" } }
                        if (amt <= 0.0) { err = "Geçerli bir tutar girin."; return@Button }
                        if (!isValidIsoDate(draft.incomeDate)) { err = "Tarih YYYY-AA-GG formatında olmalı."; return@Button }
                        if (draft.isSaving) return@Button
                        draft.isSaving = true
                        saveScope.launch {
                            val ok = DefterdarApi.addBankDeduction(
                                draft.incomeDate.trim(),
                                draft.deductionCategory,
                                draft.incomeBank.ifBlank { "Banka" },
                                effectiveTitle,
                                amt
                            )
                            var repeatFailed = false
                            if (ok && draft.incomeRepeat) {
                                repeatFailed = !DefterdarApi.createRecurring(
                                    "deduction",
                                    effectiveTitle,
                                    amt,
                                    draft.deductionCategory,
                                    bankName = draft.incomeBank.ifBlank { "Banka" },
                                    markAppliedDate = draft.incomeDate.trim()
                                )
                            }
                            draft.isSaving = false
                            if (ok) {
                                draft.clearIncomeAfterSave()
                                onSaved(if (repeatFailed) "Kesinti kaydedildi. Tekrar kuralı kaydedilemedi." else "Kesinti kaydedildi.")
                            } else err = DefterdarApi.errorOr("Kaydedilemedi.")
                        }
                    },
                    enabled = !isSaving,
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Danger),
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier.fillMaxWidth().height(DefterdarSurface.MinTouchTarget)
                ) { Text("Kesintiyi Kaydet", style = DefterdarType.Body, fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
fun BillAddForm(
    draft: AddSheetDraft,
    saveScope: CoroutineScope,
    onSaved: (String) -> Unit
) {
    val isSaving = draft.isSaving
    var err by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)) {
            FilterChip(selected = draft.billSub == 0, onClick = { draft.billSub = 0; err = "" }, label = { Text("Ev Faturası") })
            FilterChip(selected = draft.billSub == 1, onClick = { draft.billSub = 1; err = "" }, label = { Text("Vodafone") })
            FilterChip(selected = draft.billSub == 2, onClick = { draft.billSub = 2; err = "" }, label = { Text("Aidat") })
        }

        when (draft.billSub) {
            0 -> {
                Text("Ev Faturası (Sabit Ortak Ev)", style = DefterdarType.Caption, color = DefterdarColors.InkSecondary)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)) {
                    val types = listOf("Elektrik Faturası", "Doğalgaz Faturası", "Su Faturası", "Ev İnterneti Faturası")
                    items(types) { t ->
                        FilterChip(
                            selected = draft.billType == t,
                            onClick = { draft.billType = t },
                            label = { Text(t.removeSuffix(" Faturası"), style = DefterdarType.Caption) }
                        )
                    }
                }
                OutlinedTextField(
                    value = draft.billAmount,
                    onValueChange = { draft.billAmount = it; err = "" },
                    label = { Text("Tutar *") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = draft.billInstitution,
                    onValueChange = { draft.billInstitution = it },
                    label = { Text("Kurum (Enerjisa, İGDAŞ…)") },
                    singleLine = true,
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier.fillMaxWidth()
                )
                DateField(value = draft.billDate, onValueChange = { draft.billDate = it }, label = "Tarih")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = draft.billRepeat, onCheckedChange = { draft.billRepeat = it })
                    Text("Her dönem tekrarla", style = DefterdarType.Caption, color = DefterdarColors.InkSecondary)
                }
                if (err.isNotBlank()) Text(err, style = DefterdarType.Caption, color = DefterdarColors.Danger)
                Button(
                    onClick = {
                        val amt = parseMoney(draft.billAmount) ?: 0.0
                        if (amt <= 0.0) { err = "Geçerli bir tutar girin."; return@Button }
                        if (draft.billDate.isNotBlank() && !isValidIsoDate(draft.billDate)) { err = "Tarih YYYY-AA-GG formatında olmalı."; return@Button }
                        if (draft.isSaving) return@Button
                        draft.isSaving = true
                        saveScope.launch {
                            val dt = draft.billDate.ifBlank { todayIso() }
                            val inst = draft.billInstitution.ifBlank { draft.billType }
                            val ok = DefterdarApi.addExpense(dt, inst, draft.billType, draft.billType, amt, "ortak", "Nakit / Banka Hesabı", false)
                            var repeatFailed = false
                            if (ok && draft.billRepeat) {
                                repeatFailed = !DefterdarApi.createRecurring("expense", draft.billType, amt, draft.billType, inst, "Nakit / Banka Hesabı", "ortak", markAppliedDate = dt)
                            }
                            draft.isSaving = false
                            if (ok) {
                                draft.clearBillAfterSave()
                                onSaved(if (repeatFailed) "Ev faturası kaydedildi. Tekrar kuralı kaydedilemedi." else "Ev faturası kaydedildi.")
                            } else err = DefterdarApi.errorOr("Kaydedilemedi.")
                        }
                    },
                    enabled = !isSaving,
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Accent),
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier.fillMaxWidth().height(DefterdarSurface.MinTouchTarget)
                ) { Text("Ev Faturasını Kaydet", style = DefterdarType.Body, fontWeight = FontWeight.Bold) }
            }

            1 -> {
                Text("Vodafone Cep Faturası (Sabit Şahsi)", style = DefterdarType.Caption, color = DefterdarColors.InkSecondary)
                OutlinedTextField(
                    value = draft.billAmount,
                    onValueChange = { draft.billAmount = it; err = "" },
                    label = { Text("Tutar *") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier.fillMaxWidth()
                )
                DateField(value = draft.billDate, onValueChange = { draft.billDate = it }, label = "Tarih")
                OutlinedTextField(
                    value = draft.billNotes,
                    onValueChange = { draft.billNotes = it },
                    label = { Text("Not") },
                    singleLine = true,
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = draft.billRepeat, onCheckedChange = { draft.billRepeat = it })
                    Text("Her dönem tekrarla", style = DefterdarType.Caption, color = DefterdarColors.InkSecondary)
                }
                if (err.isNotBlank()) Text(err, style = DefterdarType.Caption, color = DefterdarColors.Danger)
                Button(
                    onClick = {
                        val amt = parseMoney(draft.billAmount) ?: 0.0
                        if (amt <= 0.0) { err = "Geçerli bir tutar girin."; return@Button }
                        if (draft.billDate.isNotBlank() && !isValidIsoDate(draft.billDate)) { err = "Tarih YYYY-AA-GG formatında olmalı."; return@Button }
                        if (draft.isSaving) return@Button
                        draft.isSaving = true
                        saveScope.launch {
                            val dt = draft.billDate.ifBlank { todayIso() }
                            val ok = DefterdarApi.addExpense(dt, "Vodafone", "Vodafone Cep Faturası", "Vodafone Cep Faturası", amt, "sahsi", "Kredi Kartı", false, draft.billNotes)
                            var repeatFailed = false
                            if (ok && draft.billRepeat) {
                                repeatFailed = !DefterdarApi.createRecurring("expense", "Vodafone Cep Faturası", amt, "Vodafone Cep Faturası", "Vodafone", "Kredi Kartı", "sahsi", markAppliedDate = dt)
                            }
                            draft.isSaving = false
                            if (ok) {
                                draft.clearBillAfterSave()
                                onSaved(if (repeatFailed) "Vodafone faturası kaydedildi. Tekrar kuralı kaydedilemedi." else "Vodafone faturası kaydedildi.")
                            } else err = DefterdarApi.errorOr("Kaydedilemedi.")
                        }
                    },
                    enabled = !isSaving,
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Accent),
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier.fillMaxWidth().height(DefterdarSurface.MinTouchTarget)
                ) { Text("Vodafone Kaydet", style = DefterdarType.Body, fontWeight = FontWeight.Bold) }
            }

            else -> {
                Text("Bina Aidatı Dönemi (Sabit Ortak)", style = DefterdarType.Caption, color = DefterdarColors.InkSecondary)
                OutlinedTextField(
                    value = draft.aidatMonth,
                    onValueChange = { draft.aidatMonth = it },
                    label = { Text("Aidat Ayı (YYYY-AA)") },
                    singleLine = true,
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = draft.aidatAmount,
                    onValueChange = { draft.aidatAmount = it; err = "" },
                    label = { Text("Tutar *") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)) {
                    FilterChip(selected = !draft.aidatPaid, onClick = { draft.aidatPaid = false }, label = { Text("Ödenmedi") })
                    FilterChip(selected = draft.aidatPaid, onClick = { draft.aidatPaid = true }, label = { Text("Ödendi") })
                }
                if (err.isNotBlank()) Text(err, style = DefterdarType.Caption, color = DefterdarColors.Danger)
                Button(
                    onClick = {
                        val amt = parseMoney(draft.aidatAmount) ?: 0.0
                        if (!isValidYearMonth(draft.aidatMonth) || amt <= 0.0) { err = "Ay (YYYY-AA) ve tutar girin."; return@Button }
                        if (draft.isSaving) return@Button
                        draft.isSaving = true
                        saveScope.launch {
                            val ok = DefterdarApi.addAidatMonth(draft.aidatMonth.trim(), amt, if (draft.aidatPaid) "paid" else "unpaid", "")
                            draft.isSaving = false
                            if (ok) {
                                draft.clearBillAfterSave()
                                onSaved("Aidat dönemi eklendi.")
                            } else err = DefterdarApi.errorOr("Kaydedilemedi.")
                        }
                    },
                    enabled = !isSaving,
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Accent),
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier.fillMaxWidth().height(DefterdarSurface.MinTouchTarget)
                ) { Text("Aidat Dönemi Ekle", style = DefterdarType.Body, fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
fun DebtAddForm(
    draft: AddSheetDraft,
    saveScope: CoroutineScope,
    onSaved: (String) -> Unit
) {
    val isSaving = draft.isSaving
    var err by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)) {
            FilterChip(selected = draft.debtSub == 0, onClick = { draft.debtSub = 0; err = "" }, label = { Text("Elden / Altın") })
            FilterChip(selected = draft.debtSub == 1, onClick = { draft.debtSub = 1; err = "" }, label = { Text("Kredi Kartı") })
        }

        if (draft.debtSub == 0) {
            OutlinedTextField(
                value = draft.debtCreditor,
                onValueChange = { draft.debtCreditor = it; err = "" },
                label = { Text("Alacaklı Kişi *") },
                singleLine = true,
                shape = DefterdarCorners.CardShape,
                modifier = Modifier.fillMaxWidth()
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)) {
                val assets = listOf(
                    "gram_24" to "24A Gram",
                    "gram_22" to "22A Bilezik",
                    "ceyrek" to "Çeyrek",
                    "yarim" to "Yarım",
                    "tam" to "Tam",
                    "TRY" to "TL",
                    "usd" to "USD",
                    "eur" to "EUR"
                )
                items(assets) { (k, lbl) ->
                    FilterChip(
                        selected = draft.debtAssetType == k,
                        onClick = { draft.debtAssetType = k },
                        label = { Text(lbl, style = DefterdarType.Caption) }
                    )
                }
            }
            OutlinedTextField(
                value = draft.debtAmount,
                onValueChange = { draft.debtAmount = it; err = "" },
                label = { Text("Miktar (Gram / Adet / Tutar) *") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                shape = DefterdarCorners.CardShape,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = draft.debtNotes,
                onValueChange = { draft.debtNotes = it },
                label = { Text("Not") },
                singleLine = true,
                shape = DefterdarCorners.CardShape,
                modifier = Modifier.fillMaxWidth()
            )
            if (err.isNotBlank()) Text(err, style = DefterdarType.Caption, color = DefterdarColors.Danger)
            Button(
                onClick = {
                    val amt = (if (isMoneyAsset(draft.debtAssetType)) parseMoney(draft.debtAmount) else parseQuantity(draft.debtAmount)) ?: 0.0
                    if (draft.debtCreditor.isBlank() || amt <= 0.0) { err = "Alacaklı ve miktar girin."; return@Button }
                    if (draft.isSaving) return@Button
                    draft.isSaving = true
                    saveScope.launch {
                        val st = if (draft.debtAssetType in listOf("TRY", "usd", "eur")) "Elden Nakit / Döviz" else "Altın Borcu"
                        val ok = DefterdarApi.addHandDebt(st, draft.debtCreditor.trim(), draft.debtAssetType, amt, todayIso(), draft.debtNotes.trim())
                        draft.isSaving = false
                        if (ok) {
                            draft.clearDebtAfterSave()
                            onSaved("Borç kaydedildi.")
                        } else err = DefterdarApi.errorOr("Kaydedilemedi.")
                    }
                },
                enabled = !isSaving,
                colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Accent),
                shape = DefterdarCorners.CardShape,
                modifier = Modifier.fillMaxWidth().height(DefterdarSurface.MinTouchTarget)
            ) { Text("Borcu Kaydet", style = DefterdarType.Body, fontWeight = FontWeight.Bold) }
        } else {
            OutlinedTextField(
                value = draft.cardBankName,
                onValueChange = { draft.cardBankName = it; err = "" },
                label = { Text("Banka *") },
                singleLine = true,
                shape = DefterdarCorners.CardShape,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = draft.cardName,
                onValueChange = { draft.cardName = it; err = "" },
                label = { Text("Kart Adı / Dönem *") },
                singleLine = true,
                shape = DefterdarCorners.CardShape,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)) {
                OutlinedTextField(
                    value = draft.debtAmount,
                    onValueChange = { draft.debtAmount = it; err = "" },
                    label = { Text("Dönem Borcu *") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = draft.cardMinAmount,
                    onValueChange = { draft.cardMinAmount = it },
                    label = { Text("Asgari") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier.weight(1f)
                )
            }
            OutlinedTextField(
                value = draft.cardDueDate,
                onValueChange = { draft.cardDueDate = it },
                label = { Text("Son Ödeme (YYYY-AA-GG)") },
                singleLine = true,
                shape = DefterdarCorners.CardShape,
                modifier = Modifier.fillMaxWidth()
            )
            if (err.isNotBlank()) Text(err, style = DefterdarType.Caption, color = DefterdarColors.Danger)
            Button(
                onClick = {
                    val amt = parseMoney(draft.debtAmount) ?: 0.0
                    if (draft.cardBankName.isBlank() || draft.cardName.isBlank() || amt <= 0.0) {
                        err = "Banka, kart adı ve borç tutarı girin."
                        return@Button
                    }
                    val minAmount = parseOptionalMoney(draft.cardMinAmount)
                    if (minAmount == null || minAmount < 0.0) { err = "Asgari tutar geçersiz."; return@Button }
                    if (draft.cardDueDate.isNotBlank() && !isValidIsoDate(draft.cardDueDate)) {
                        err = "Son ödeme tarihi YYYY-AA-GG formatında olmalı."
                        return@Button
                    }
                    if (draft.isSaving) return@Button
                    draft.isSaving = true
                    saveScope.launch {
                        val ok = DefterdarApi.addCreditCard(
                            draft.cardBankName.trim(),
                            draft.cardName.trim(),
                            amt,
                            minAmount,
                            draft.cardDueDate.trim()
                        )
                        draft.isSaving = false
                        if (ok) {
                            draft.clearDebtAfterSave()
                            onSaved("Kredi kartı borcu kaydedildi.")
                        } else err = DefterdarApi.errorOr("Kaydedilemedi.")
                    }
                },
                enabled = !isSaving,
                colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Danger),
                shape = DefterdarCorners.CardShape,
                modifier = Modifier.fillMaxWidth().height(DefterdarSurface.MinTouchTarget)
            ) { Text("Kredi Kartı Borcunu Kaydet", style = DefterdarType.Body, fontWeight = FontWeight.Bold) }
        }
    }
}
