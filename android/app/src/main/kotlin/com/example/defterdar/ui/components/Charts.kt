package com.example.defterdar.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.defterdar.data.CategoryGroup
import com.example.defterdar.ui.formatMoney
import com.example.defterdar.ui.motion.rememberChartRevealProgress
import com.example.defterdar.ui.parseHexColor
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.DefterdarSpacing
import com.example.defterdar.ui.theme.DefterdarType

/** Dönem harcamasının ana gruplara dağılımı: halka grafik + ilk 5 grup lejantı. */
@Composable
fun CategoryDonutCard(groups: List<CategoryGroup>, privacyMode: Boolean, currency: String) {
    val parts = groups.filter { it.cycleTotal > 0.0 }.sortedByDescending { it.cycleTotal }
    val total = parts.sumOf { it.cycleTotal }
    val reveal = rememberChartRevealProgress()
    DefterdarCard {
        Text("Kategori Dağılımı", style = DefterdarType.Title, color = DefterdarColors.InkPrimary)
        Spacer(Modifier.height(DefterdarSpacing.Md))
        if (total <= 0.0) {
            Text("Bu dönemde henüz harcama yok.", fontSize = 13.sp, color = DefterdarColors.InkMuted)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.size(116.dp)) {
                    Canvas(
                        Modifier
                            .fillMaxSize()
                            .semantics { contentDescription = "Kategori dağılımı grafiği" }
                    ) {
                        val stroke = 18.dp.toPx()
                        val inset = stroke / 2
                        var start = -90f
                        parts.forEach { g ->
                            val sweep = (g.cycleTotal / total * 360.0).toFloat() * reveal
                            if (sweep > 0.5f) {
                                drawArc(
                                    color = parseHexColor(g.colorHex),
                                    startAngle = start,
                                    sweepAngle = (sweep - 1.5f).coerceAtLeast(0.5f),
                                    useCenter = false,
                                    topLeft = Offset(inset, inset),
                                    size = Size(size.width - stroke, size.height - stroke),
                                    style = Stroke(width = stroke)
                                )
                            }
                            start += sweep
                        }
                    }
                    Text(
                        formatMoney(total, privacyMode, currency),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = DefterdarColors.InkPrimary,
                        maxLines = 1
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                    val shown = parts.take(5)
                    val rest = total - shown.sumOf { it.cycleTotal }
                    shown.forEach { g -> LegendRow(parseHexColor(g.colorHex), g.name, g.cycleTotal / total) }
                    if (rest > 0.005) LegendRow(DefterdarColors.InkMuted, "Diğer", rest / total)
                }
            }
        }
    }
}

@Composable
private fun LegendRow(color: Color, name: String, ratio: Double) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(name, fontSize = 12.sp, color = DefterdarColors.InkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text("%${(ratio * 100).toInt()}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = DefterdarColors.InkSecondary)
    }
}

/** Dönem içindeki günlük harcama çubukları; en yüksek gün kırmızı, ortalama metinde. */
@Composable
fun DailySpendCard(daily: List<Pair<String, Double>>, privacyMode: Boolean, currency: String) {
    DefterdarCard {
        Text("Günlük Harcama", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = DefterdarColors.InkPrimary)
        Spacer(Modifier.height(4.dp))
        if (daily.isEmpty()) {
            Text("Bu dönemde henüz harcama yok.", fontSize = 13.sp, color = DefterdarColors.InkMuted)
        } else {
            val max = daily.maxOf { it.second }.coerceAtLeast(1.0)
            val avg = daily.sumOf { it.second } / daily.size
            Text(
                "Ortalama ${formatMoney(avg, privacyMode, currency)}/gün • En yüksek ${formatMoney(max, privacyMode, currency)}",
                fontSize = 11.sp,
                color = DefterdarColors.InkSecondary
            )
            Spacer(Modifier.height(10.dp))
            val reveal = rememberChartRevealProgress()
            val barColor = DefterdarColors.Accent
            val peakColor = DefterdarColors.Danger
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(96.dp)
                    .semantics { contentDescription = "Günlük harcama grafiği" }
            ) {
                val n = daily.size
                val gap = 3.dp.toPx()
                val w = ((size.width - gap * (n - 1)) / n).coerceAtLeast(2f)
                daily.forEachIndexed { i, (_, v) ->
                    val h = ((v / max * size.height).toFloat() * reveal).coerceAtLeast(2f)
                    drawRoundRect(
                        color = if (v >= max) peakColor else barColor,
                        topLeft = Offset(i * (w + gap), size.height - h),
                        size = Size(w, h),
                        cornerRadius = CornerRadius(3.dp.toPx())
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(daily.first().first.substring(5), fontSize = 10.sp, color = DefterdarColors.InkMuted)
                Text(daily.last().first.substring(5), fontSize = 10.sp, color = DefterdarColors.InkMuted)
            }
        }
    }
}
