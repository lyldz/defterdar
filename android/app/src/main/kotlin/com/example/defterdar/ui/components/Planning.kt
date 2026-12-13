package com.example.defterdar.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.defterdar.R
import com.example.defterdar.data.CategoryGroup
import com.example.defterdar.data.RecurringItem
import com.example.defterdar.ui.formatMoney
import com.example.defterdar.ui.parseHexColor
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.DefterdarCorners
import com.example.defterdar.ui.theme.DefterdarSpacing
import com.example.defterdar.ui.theme.DefterdarSurface
import com.example.defterdar.ui.theme.DefterdarType
import com.example.defterdar.ui.todayIso
import kotlinx.coroutines.launch

private fun plain(x: Double): String = java.math.BigDecimal.valueOf(x).stripTrailingZeros().toPlainString()

/** Grup bütçeleri: harcanan / limit çubuğu; %80 ve üzeri kırmızı uyarı. */
@Composable
fun BudgetCard(
    groups: List<CategoryGroup>,
    privacyMode: Boolean,
    currency: String,
    onSaveBudgets: suspend (Map<String, Double>) -> Boolean
) {
    var editing by remember { mutableStateOf(false) }
    val withBudget = groups.filter { it.budget > 0.0 }
    DefterdarCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Bütçe Limitleri", style = DefterdarType.Title, color = DefterdarColors.InkPrimary, modifier = Modifier.weight(1f))
            TextButton(onClick = { editing = true }) { Text(if (withBudget.isEmpty()) "Bütçe Belirle" else "Düzenle", fontWeight = FontWeight.SemiBold, color = DefterdarColors.Accent) }
        }
        if (withBudget.isEmpty()) {
            Text("Gruplara dönemlik limit koy; %80'e gelince uyarı görürsün.", style = DefterdarType.Body, color = DefterdarColors.InkMuted)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Md)) {
                withBudget.sortedByDescending { it.cycleTotal / it.budget }.forEach { g ->
                    val ratio = (g.cycleTotal / g.budget).toFloat()
                    val barColor = if (ratio >= 0.8f) DefterdarColors.Danger else DefterdarColors.Accent
                    Column(verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Xs)) {
                        Row(Modifier.fillMaxWidth()) {
                            Text(g.name, style = DefterdarType.BodyStrong, color = DefterdarColors.InkPrimary,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text(
                                "${formatMoney(g.cycleTotal, privacyMode, currency)} / ${formatMoney(g.budget, privacyMode, currency)}",
                                style = DefterdarType.AmountCaption,
                                color = if (ratio >= 0.8f) DefterdarColors.Danger else DefterdarColors.InkSecondary
                            )
                        }
                        Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(999.dp)).background(DefterdarColors.SurfaceSubtle)) {
                            Box(Modifier.fillMaxWidth(ratio.coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(999.dp)).background(barColor))
                        }
                        if (ratio >= 1f) Text("Limit %${((ratio - 1f) * 100).toInt()} aşıldı", style = DefterdarType.Caption, color = DefterdarColors.Danger, fontWeight = FontWeight.SemiBold)
                        else if (ratio >= 0.8f) Text("Limitin %${(ratio * 100).toInt()}'i kullanıldı", style = DefterdarType.Caption, color = DefterdarColors.Danger, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
    if (editing) {
        EditRecordSheet(
            title = "Dönemlik Bütçe Limitleri (0 = limit yok)",
            fields = groups.map { EditField(it.id, it.name, plain(it.budget), EditKind.MONEY) },
            onDismiss = { editing = false }
        ) { values -> onSaveBudgets(values.mapValues { (it.value as? Double) ?: 0.0 }) }
    }
}

/** Tekrarlayan işlemler: bu dönem eklenmemiş olanlar tek dokunuşla eklenir. */
@Composable
fun RecurringCard(
    items: List<RecurringItem>,
    privacyMode: Boolean,
    currency: String,
    onApply: suspend (String, Double, String) -> Boolean,
    onDelete: suspend (String) -> Boolean
) {
    var applying by remember { mutableStateOf<RecurringItem?>(null) }
    var deleting by remember { mutableStateOf<RecurringItem?>(null) }
    val scope = rememberCoroutineScope()
    val pending = items.count { !it.doneThisCycle }
    DefterdarCard {
        Text("Tekrarlayan İşlemler", style = DefterdarType.Title, color = DefterdarColors.InkPrimary)
        Spacer(Modifier.height(DefterdarSpacing.Xs))
        Text(
            if (items.isEmpty()) "Formlarda \"Her dönem tekrarla\" kutusunu işaretlediğin kayıtlar burada çıkar."
            else if (pending == 0) "Bu dönemin tüm tekrarlayan işlemleri eklendi."
            else "Bu dönem eklenmeyi bekleyen: $pending",
            style = DefterdarType.Caption,
            color = if (pending > 0) DefterdarColors.Danger else DefterdarColors.InkMuted
        )
        if (items.isNotEmpty()) Spacer(Modifier.height(DefterdarSpacing.Sm))
        val sorted = items.sortedBy { it.doneThisCycle }
        sorted.forEachIndexed { idx, r ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
                    .padding(vertical = DefterdarSpacing.Xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(r.title, style = DefterdarType.BodyStrong, color = DefterdarColors.InkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${when (r.kind) { "income" -> "Gelir"; "deduction" -> "Kesinti"; else -> "Gider" }} • ${formatMoney(r.amount, privacyMode, currency)}",
                        style = DefterdarType.AmountCaption,
                        color = if (r.kind == "income") DefterdarColors.Income else DefterdarColors.InkSecondary
                    )
                }
                if (r.doneThisCycle) {
                    StatusPill(text = "Eklendi", bgColor = DefterdarColors.IncomeSoft, textColor = DefterdarColors.IncomeDark)
                } else {
                    Button(
                        onClick = { applying = r },
                        colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Accent),
                        shape = DefterdarCorners.CardShape,
                        contentPadding = PaddingValues(horizontal = DefterdarSpacing.Md, vertical = DefterdarSpacing.Sm),
                        modifier = Modifier.defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
                    ) { Text("Ekle", style = DefterdarType.Caption, fontWeight = FontWeight.Bold) }
                }
                IconButton(onClick = { deleting = r }, modifier = Modifier.size(DefterdarSurface.MinTouchTarget)) {
                    Icon(painter = painterResource(id = R.drawable.ic_trash), contentDescription = "Tekrarlayanı Sil", tint = DefterdarColors.Danger, modifier = Modifier.size(18.dp))
                }
            }
            if (idx < sorted.lastIndex) {
                HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
            }
        }
    }
    applying?.let { r ->
        EditRecordSheet(
            title = "${r.title} — bu dönem ekle",
            fields = listOf(EditField("amount", "Tutar (bu seferlik)", plain(r.amount), EditKind.MONEY), EditField("date", "Tarih", todayIso(), EditKind.DATE)),
            onDismiss = { applying = null }
        ) { v -> onApply(r.id, (v["amount"] as? Double) ?: r.amount, (v["date"] as? String) ?: todayIso()) }
    }
    deleting?.let { r ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            containerColor = DefterdarColors.SurfaceCard,
            title = { Text("Tekrarlayanı Sil", fontWeight = FontWeight.Bold) },
            text = { Text("\"${r.title}\" artık her dönem önerilmesin mi? Daha önce eklenen kayıtlar silinmez.") },
            confirmButton = {
                Button(
                    onClick = { deleting = null; scope.launch { onDelete(r.id) } },
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Coral)
                ) { Text("Sil", fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Vazgeç") } }
        )
    }
}
