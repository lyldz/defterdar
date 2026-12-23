package com.example.defterdar.ui.screens

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.defterdar.data.DefterdarApi
import com.example.defterdar.data.GoalItem
import com.example.defterdar.data.LedgerSnapshot
import com.example.defterdar.report.ReportExporter
import com.example.defterdar.ui.components.BudgetCard
import com.example.defterdar.ui.components.CategoryDonutCard
import com.example.defterdar.ui.components.DailySpendCard
import com.example.defterdar.ui.components.DefterdarCard
import com.example.defterdar.ui.components.RecurringCard
import com.example.defterdar.ui.components.StatusPill
import com.example.defterdar.ui.formatMoney
import com.example.defterdar.ui.parseMoney
import com.example.defterdar.ui.parseOptionalMoney
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.DefterdarCorners
import com.example.defterdar.ui.theme.DefterdarSpacing
import com.example.defterdar.ui.theme.DefterdarSurface
import com.example.defterdar.ui.theme.DefterdarType
import kotlinx.coroutines.launch

/**
 * İşlemler → Analiz:
 * Özet ekranından taşınan grafikler, önceki dönem özeti, market etiketleri ve poşet özeti.
 */
@Composable
fun AnalysisSection(
    snapshot: LedgerSnapshot,
    privacyMode: Boolean
) {
    val cur = snapshot.settings.currency

    LazyColumn(
        contentPadding = PaddingValues(DefterdarSpacing.Lg),
        verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Lg),
        modifier = Modifier.fillMaxSize()
    ) {
        snapshot.previousClosing?.let { prev ->
            item {
                Surface(
                    shape = DefterdarCorners.CardShape,
                    color = DefterdarColors.AccentSoft,
                    border = BorderStroke(DefterdarSurface.DividerThickness, DefterdarColors.AccentBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(DefterdarSpacing.Lg),
                        verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)
                    ) {
                        Text(
                            text = "Önceki Dönem Özeti • ${prev.cycleLabel}",
                            style = DefterdarType.Caption,
                            fontWeight = FontWeight.Bold,
                            color = DefterdarColors.Accent
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Toplam: ${formatMoney(prev.cycleTotal, privacyMode, cur)}",
                                style = DefterdarType.AmountBody,
                                color = DefterdarColors.InkPrimary
                            )
                            Text(
                                text = "Ortak: ${formatMoney(prev.cycleOrtak, privacyMode, cur)}",
                                style = DefterdarType.AmountCaption,
                                color = DefterdarColors.IncomeDark
                            )
                        }
                        Text(
                            text = "Şahsi: ${formatMoney(prev.cycleSahsi, privacyMode, cur)}",
                            style = DefterdarType.AmountCaption,
                            color = DefterdarColors.InkSecondary
                        )
                    }
                }
            }
        }

        item { CategoryDonutCard(snapshot.groups, privacyMode, cur) }
        item { DailySpendCard(snapshot.dailyTotals, privacyMode, cur) }

        item {
            DefterdarCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Market Etiketleri",
                        style = DefterdarType.Title,
                        color = DefterdarColors.InkPrimary
                    )
                    if (snapshot.totalBagCount > 0) {
                        StatusPill(
                            text = "${snapshot.totalBagCount} poşet • ${formatMoney(snapshot.totalBagCost, privacyMode, cur)}",
                            bgColor = DefterdarColors.AccentSoft,
                            textColor = DefterdarColors.Accent
                        )
                    }
                }

                Spacer(Modifier.height(DefterdarSpacing.Md))

                val topTags = snapshot.merchantTags.filter { it.second > 0.0 }.take(6)
                if (topTags.isEmpty()) {
                    Text(
                        text = "Bu dönemde etiketli market harcaması yok.",
                        style = DefterdarType.Body,
                        color = DefterdarColors.InkMuted
                    )
                } else {
                    val maxTagVal = topTags.maxOf { it.second }.coerceAtLeast(1.0)
                    Column(verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Md)) {
                        topTags.forEach { (tag, total) ->
                            val ratio = (total / maxTagVal).toFloat().coerceIn(0.06f, 1f)
                            Column(verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Xs)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = tag,
                                        style = DefterdarType.Body,
                                        fontWeight = FontWeight.Medium,
                                        color = DefterdarColors.InkPrimary
                                    )
                                    Text(
                                        text = formatMoney(total, privacyMode, cur),
                                        style = DefterdarType.AmountBody,
                                        color = DefterdarColors.Expense
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(5.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(DefterdarColors.SurfaceSubtle)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(ratio)
                                            .fillMaxHeight()
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(DefterdarColors.Accent)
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

/**
 * Diğer → Planlama:
 * Özet ekranından taşınan Hedefler, Bütçe limitleri ve Tekrarlayan işlemler.
 */
@Composable
fun PlanningSection(
    snapshot: LedgerSnapshot,
    privacyMode: Boolean,
    onCreateGoal: suspend (String, Double, Double, String) -> Boolean,
    onAddGoalProgress: suspend (String, Double) -> Boolean,
    onDeleteGoal: suspend (String) -> Boolean,
    onSaveBudgets: suspend (Map<String, Double>) -> Boolean,
    onApplyRecurring: suspend (String, Double, String) -> Boolean,
    onDeleteRecurring: suspend (String) -> Boolean
) {
    val cur = snapshot.settings.currency

    LazyColumn(
        contentPadding = PaddingValues(DefterdarSpacing.Lg),
        verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Lg),
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            GoalsSectionCard(
                goals = snapshot.goals,
                privacyMode = privacyMode,
                currency = cur,
                onCreateGoal = onCreateGoal,
                onAddGoalProgress = onAddGoalProgress,
                onDeleteGoal = onDeleteGoal,
                confirmBeforeDelete = snapshot.settings.confirmBeforeDelete
            )
        }
        item { BudgetCard(snapshot.groups, privacyMode, cur, onSaveBudgets) }
        item { RecurringCard(snapshot.recurring, privacyMode, cur, onApplyRecurring, onDeleteRecurring, snapshot.settings.confirmBeforeDelete) }
    }
}

/**
 * Diğer → Raporlar:
 * Özet ekranından taşınan PDF dönem karnesi ve Excel (CSV) paylaşımı.
 */
@Composable
fun ReportsSection(
    snapshot: LedgerSnapshot
) {
    val ctx = LocalContext.current

    LazyColumn(
        contentPadding = PaddingValues(DefterdarSpacing.Lg),
        verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Lg),
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Md)) {
                Text(
                    text = "Dönem Raporları",
                    style = DefterdarType.Title,
                    color = DefterdarColors.InkPrimary
                )
                if (snapshot.cycleLabel.isNotBlank()) {
                    Text(
                        text = "Aktif dönem: ${snapshot.cycleLabel}",
                        style = DefterdarType.Caption,
                        color = DefterdarColors.InkSecondary
                    )
                }
                Button(
                    onClick = {
                        ReportExporter.exportPdfAndShare(ctx, snapshot).onFailure {
                            Toast.makeText(ctx, "PDF oluşturulamadı: ${it.message}", Toast.LENGTH_SHORT).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Accent),
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(DefterdarSurface.MinTouchTarget)
                ) {
                    Text("PDF Dönem Karnesi Paylaş", style = DefterdarType.Body, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = {
                        ReportExporter.exportCsvAndShare(ctx, snapshot).onFailure {
                            Toast.makeText(ctx, "CSV oluşturulamadı: ${it.message}", Toast.LENGTH_SHORT).show()
                        }
                    },
                    shape = DefterdarCorners.CardShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(DefterdarSurface.MinTouchTarget)
                ) {
                    Text("Excel (CSV) Paylaş", style = DefterdarType.Body, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun GoalsSectionCard(
    goals: List<GoalItem>,
    privacyMode: Boolean,
    currency: String,
    onCreateGoal: suspend (String, Double, Double, String) -> Boolean,
    onAddGoalProgress: suspend (String, Double) -> Boolean,
    onDeleteGoal: suspend (String) -> Boolean,
    confirmBeforeDelete: Boolean
) {
    val scope = rememberCoroutineScope()
    var deletingGoal by remember { mutableStateOf<GoalItem?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var progressTarget by remember { mutableStateOf<GoalItem?>(null) }

    DefterdarCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Hedeflerim & Tasarruf",
                style = DefterdarType.Title,
                color = DefterdarColors.InkPrimary
            )
            TextButton(onClick = { showCreateDialog = true }) {
                Text("+ Yeni Hedef", style = DefterdarType.Caption, fontWeight = FontWeight.Bold, color = DefterdarColors.Accent)
            }
        }

        if (goals.isEmpty()) {
            Text(
                text = "Henüz birikim hedefi eklenmedi.",
                style = DefterdarType.Body,
                color = DefterdarColors.InkMuted
            )
        } else {
            Spacer(Modifier.height(DefterdarSpacing.Sm))
            Column(verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Md)) {
                goals.forEachIndexed { idx, g ->
                    val pct = if (g.targetAmount > 0.0) (g.currentAmount / g.targetAmount).toFloat().coerceIn(0f, 1f) else 0f
                    val pctInt = (pct * 100).toInt()
                    Column(verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = g.title,
                                    style = DefterdarType.BodyStrong,
                                    color = DefterdarColors.InkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val sub = buildString {
                                    append("${formatMoney(g.currentAmount, privacyMode, currency)} / ${formatMoney(g.targetAmount, privacyMode, currency)}")
                                    if (g.targetDate.isNotBlank()) append(" • ${g.targetDate}")
                                }
                                Text(text = sub, style = DefterdarType.Caption, color = DefterdarColors.InkSecondary)
                            }
                            StatusPill(
                                text = "%$pctInt",
                                bgColor = if (pct >= 1f) DefterdarColors.IncomeSoft else DefterdarColors.AccentSoft,
                                textColor = if (pct >= 1f) DefterdarColors.IncomeDark else DefterdarColors.Accent
                            )
                        }
                        LinearProgressIndicator(
                            progress = { pct },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(999.dp)),
                            color = if (pct >= 1f) DefterdarColors.Income else DefterdarColors.Accent,
                            trackColor = DefterdarColors.SurfaceSubtle,
                            drawStopIndicator = {}
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = { progressTarget = g }) {
                                Text("+ Birikim Ekle", style = DefterdarType.Caption, fontWeight = FontWeight.SemiBold, color = DefterdarColors.IncomeDark)
                            }
                            TextButton(onClick = {
                                if (confirmBeforeDelete) deletingGoal = g else scope.launch { onDeleteGoal(g.id) }
                            }) {
                                Text("Sil", style = DefterdarType.Caption, color = DefterdarColors.DangerDark)
                            }
                        }
                    }
                    if (idx < goals.lastIndex) {
                        HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
                    }
                }
            }
        }
    }

    deletingGoal?.let { g ->
        AlertDialog(
            onDismissRequest = { deletingGoal = null },
            title = { Text("Hedefi Sil", style = DefterdarType.Title) },
            text = { Text("\"${g.title}\" hedefi ve biriken tutar bilgisi silinsin mi?") },
            confirmButton = {
                Button(onClick = { deletingGoal = null; scope.launch { onDeleteGoal(g.id) } }) { Text("Sil") }
            },
            dismissButton = { TextButton(onClick = { deletingGoal = null }) { Text("Vazgeç") } }
        )
    }

    if (showCreateDialog) {
        var title by remember { mutableStateOf("") }
        var targetStr by remember { mutableStateOf("") }
        var currentStr by remember { mutableStateOf("0") }
        var targetDate by remember { mutableStateOf("") }
        var saving by remember { mutableStateOf(false) }
        var err by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { if (!saving) showCreateDialog = false },
            title = { Text("Yeni Tasarruf Hedefi", style = DefterdarType.Title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Hedef Adı") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = targetStr,
                        onValueChange = { targetStr = it },
                        label = { Text("Hedef Tutar ($currency)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = currentStr,
                        onValueChange = { currentStr = it },
                        label = { Text("Başlangıç Birikimi (opsiyonel)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = targetDate,
                        onValueChange = { targetDate = it },
                        label = { Text("Hedef Tarih (YYYY-AA-GG, opsiyonel)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (err.isNotBlank()) Text(err, style = DefterdarType.Caption, color = DefterdarColors.Danger)
                }
            },
            confirmButton = {
                Button(
                    enabled = !saving && title.isNotBlank() && (parseMoney(targetStr) ?: 0.0) > 0.0 &&
                        (parseOptionalMoney(currentStr) ?: -1.0) >= 0.0,
                    onClick = {
                        val tAmt = parseMoney(targetStr) ?: return@Button
                        val cAmt = parseOptionalMoney(currentStr) ?: return@Button
                        if (saving) return@Button
                        saving = true
                        scope.launch {
                            val ok = onCreateGoal(title.trim(), tAmt, cAmt, targetDate.trim())
                            saving = false
                            if (ok) showCreateDialog = false else err = DefterdarApi.errorOr("Hedef oluşturulamadı.")
                        }
                    }
                ) { Text(if (saving) "Kaydediliyor..." else "Oluştur") }
            },
            dismissButton = {
                TextButton(enabled = !saving, onClick = { showCreateDialog = false }) { Text("İptal") }
            }
        )
    }

    val activeGoal = progressTarget
    if (activeGoal != null) {
        var addStr by remember { mutableStateOf("") }
        var saving by remember { mutableStateOf(false) }
        var err by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { if (!saving) progressTarget = null },
            title = { Text("${activeGoal.title} — Birikim Ekle", style = DefterdarType.Title) },
            text = {
                Column {
                    OutlinedTextField(
                        value = addStr,
                        onValueChange = { addStr = it },
                        label = { Text("Eklenecek Tutar ($currency)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (err.isNotBlank()) Text(err, style = DefterdarType.Caption, color = DefterdarColors.Danger)
                }
            },
            confirmButton = {
                Button(
                    enabled = !saving && (parseMoney(addStr) ?: 0.0) > 0.0,
                    onClick = {
                        val amt = parseMoney(addStr) ?: return@Button
                        if (saving) return@Button
                        saving = true
                        scope.launch {
                            val ok = onAddGoalProgress(activeGoal.id, amt)
                            saving = false
                            if (ok) progressTarget = null else err = DefterdarApi.errorOr("Birikim eklenemedi.")
                        }
                    }
                ) { Text(if (saving) "Ekleniyor..." else "Ekle") }
            },
            dismissButton = {
                TextButton(enabled = !saving, onClick = { progressTarget = null }) { Text("İptal") }
            }
        )
    }
}
