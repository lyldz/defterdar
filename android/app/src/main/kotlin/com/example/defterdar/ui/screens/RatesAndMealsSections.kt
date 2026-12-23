package com.example.defterdar.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import com.example.defterdar.data.DefterdarApi
import com.example.defterdar.data.LedgerSnapshot
import com.example.defterdar.ui.formatMoney
import com.example.defterdar.ui.parseMoney
import com.example.defterdar.ui.parseQuantity
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.DefterdarCorners
import com.example.defterdar.ui.theme.DefterdarSpacing
import com.example.defterdar.ui.theme.DefterdarSurface
import com.example.defterdar.ui.theme.DefterdarType
import kotlinx.coroutines.launch

/**
 * Diğer → Altın & Döviz Kurları:
 * Canlı piyasa kurlarını çekme ve elle düzenleyip kaydetme.
 */
@Composable
fun RatesSection(
    snapshot: LedgerSnapshot,
    privacyMode: Boolean,
    onUpdateGoldPrices: suspend (Double, Double, Double, Double, Double, Double, Double, Double) -> Boolean
) {
    val scope = rememberCoroutineScope()
    val cur = snapshot.settings.currency

    var g24 by remember(snapshot.gram24) { mutableStateOf(snapshot.gram24.toString()) }
    var g22 by remember(snapshot.gram22) { mutableStateOf(snapshot.gram22.toString()) }
    var cey by remember(snapshot.ceyrek) { mutableStateOf(snapshot.ceyrek.toString()) }
    var yar by remember(snapshot.yarim) { mutableStateOf(snapshot.yarim.toString()) }
    var tam by remember(snapshot.tam) { mutableStateOf(snapshot.tam.toString()) }
    var cum by remember(snapshot.cumhuriyet) { mutableStateOf(snapshot.cumhuriyet.toString()) }
    var usd by remember(snapshot.usd) { mutableStateOf(snapshot.usd.toString()) }
    var eur by remember(snapshot.eur) { mutableStateOf(snapshot.eur.toString()) }
    var saving by remember { mutableStateOf(false) }
    var rateErr by remember { mutableStateOf("") }
    var fetchingLive by remember { mutableStateOf(false) }
    var liveMsg by remember { mutableStateOf("") }

    val summaryPairs = listOf(
        "24A Gram" to snapshot.gram24,
        "22A Bilezik" to snapshot.gram22,
        "Çeyrek" to snapshot.ceyrek,
        "Yarım" to snapshot.yarim,
        "Tam" to snapshot.tam,
        "Cumhuriyet" to snapshot.cumhuriyet,
        "USD ($)" to snapshot.usd,
        "EUR (€)" to snapshot.eur
    )

    LazyColumn(
        contentPadding = PaddingValues(DefterdarSpacing.Lg),
        verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Md),
        modifier = Modifier.fillMaxSize()
    ) {
        if (snapshot.goldUpdatedAt.isNotBlank()) {
            item {
                Text(
                    text = "Son güncelleme: ${snapshot.goldUpdatedAt}",
                    style = DefterdarType.Caption,
                    color = DefterdarColors.InkMuted
                )
            }
        }

        item {
            Column(modifier = Modifier.fillMaxWidth()) {
                summaryPairs.forEachIndexed { idx, (label, value) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
                            .padding(vertical = DefterdarSpacing.Xs),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(label, style = DefterdarType.Body, color = DefterdarColors.InkSecondary)
                        Text(
                            text = formatMoney(value, privacyMode, cur),
                            style = DefterdarType.AmountBody,
                            color = DefterdarColors.InkPrimary
                        )
                    }
                    if (idx < summaryPairs.lastIndex) {
                        HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
                    }
                }
            }
        }

        item {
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
                            liveMsg = "Canlı piyasa kurları dolduruldu. İsterseniz düzenleyip kaydedin."
                        }.onFailure { err ->
                            liveMsg = err.message ?: "Canlı kurlar alınamadı."
                        }
                    }
                },
                enabled = !fetchingLive && !saving,
                shape = DefterdarCorners.CardShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(DefterdarSurface.MinTouchTarget)
            ) {
                Text(
                    text = if (fetchingLive) "Piyasa kurları çekiliyor..." else "Canlı Piyasa Kurlarını Çek",
                    style = DefterdarType.Body,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        if (liveMsg.isNotBlank()) {
            item {
                Text(liveMsg, style = DefterdarType.Caption, color = DefterdarColors.InkSecondary)
            }
        }

        item { RateEditPair("24A Gram", g24, { g24 = it }, "22A Bilezik", g22, { g22 = it }) }
        item { RateEditPair("Çeyrek", cey, { cey = it }, "Yarım", yar, { yar = it }) }
        item { RateEditPair("Tam", tam, { tam = it }, "Cumhuriyet", cum, { cum = it }) }
        item { RateEditPair("USD ($)", usd, { usd = it }, "EUR (€)", eur, { eur = it }) }

        item {
            if (rateErr.isNotBlank()) Text(rateErr, style = DefterdarType.Caption, color = DefterdarColors.Danger)
            Button(
                onClick = {
                    val rates = (listOf(g24, g22, cey, yar, tam, cum).map(::parseMoney) + listOf(usd, eur).map(::parseQuantity))
                        .map { it?.takeIf { v -> v >= 0.0 } }
                    if (rates.any { it == null }) { rateErr = "Kurlardan biri geçerli bir sayı değil."; return@Button }
                    rateErr = ""
                    val r = rates.filterNotNull()
                    if (saving) return@Button
                    saving = true
                    scope.launch {
                        val ok = onUpdateGoldPrices(
                            r[0], r[1], r[2], r[3], r[4], r[5], r[6], r[7]
                        )
                        if (!ok) rateErr = DefterdarApi.errorOr("Kurlar kaydedilemedi. Bağlantıyı kontrol edin.")
                        saving = false
                    }
                },
                enabled = !saving,
                colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Accent),
                shape = DefterdarCorners.CardShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(DefterdarSurface.MinTouchTarget)
            ) {
                Text(
                    text = if (saving) "Güncelleniyor..." else "Kurları Kaydet",
                    style = DefterdarType.Body,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun RateEditPair(
    l1: String, v1: String, c1: (String) -> Unit,
    l2: String, v2: String, c2: (String) -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm), modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = v1,
            onValueChange = c1,
            label = { Text(l1, style = DefterdarType.Caption) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            singleLine = true,
            shape = DefterdarCorners.CardShape,
            modifier = Modifier.weight(1f)
        )
        OutlinedTextField(
            value = v2,
            onValueChange = c2,
            label = { Text(l2, style = DefterdarType.Caption) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            singleLine = true,
            shape = DefterdarCorners.CardShape,
            modifier = Modifier.weight(1f)
        )
    }
}

/**
 * Diğer → Taş Ocağı Yemek Sicili.
 */
@Composable
fun MealsSection(
    snapshot: LedgerSnapshot,
    privacyMode: Boolean
) {
    val cur = snapshot.settings.currency

    LazyColumn(
        contentPadding = PaddingValues(DefterdarSpacing.Lg),
        verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm),
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Toplam", style = DefterdarType.Body, color = DefterdarColors.InkSecondary)
                Text(
                    text = formatMoney(snapshot.tasOcagiAllTotal, privacyMode, cur),
                    style = DefterdarType.AmountTitle,
                    color = DefterdarColors.Expense
                )
            }
            HorizontalDivider(
                modifier = Modifier.padding(top = DefterdarSpacing.Md),
                thickness = DefterdarSurface.DividerThickness,
                color = DefterdarColors.Divider
            )
        }

        if (snapshot.tasOcagiRecords.isEmpty()) {
            item {
                Text(
                    text = "Henüz Taş Ocağı yemek kaydı yok.",
                    style = DefterdarType.Body,
                    color = DefterdarColors.InkMuted,
                    modifier = Modifier.padding(vertical = DefterdarSpacing.Md)
                )
            }
        } else {
            itemsIndexed(
                snapshot.tasOcagiRecords,
                key = { _, t -> t.id.ifBlank { "${t.date}_${t.totalPrice}" } }
            ) { idx, t ->
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
                            .padding(vertical = DefterdarSpacing.Sm),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(t.merchant, style = DefterdarType.BodyStrong, color = DefterdarColors.InkPrimary)
                            Text(
                                text = "${t.date} • ${t.cycleLabel} • ${t.paymentMethod}",
                                style = DefterdarType.Caption,
                                color = DefterdarColors.InkSecondary
                            )
                        }
                        Text(
                            text = formatMoney(t.totalPrice, privacyMode, cur),
                            style = DefterdarType.AmountBody,
                            color = DefterdarColors.Expense
                        )
                    }
                    if (idx < snapshot.tasOcagiRecords.lastIndex) {
                        HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
                    }
                }
            }
        }
    }
}
