package com.example.defterdar.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.defterdar.R
import com.example.defterdar.data.LedgerSnapshot
import com.example.defterdar.ui.components.CategoryBadge
import com.example.defterdar.ui.formatMoney
import com.example.defterdar.ui.shouldShowClosingBanner
import com.example.defterdar.ui.recentCycleExpenses
import com.example.defterdar.ui.motion.AnimatedBalanceText
import com.example.defterdar.ui.motion.pressScale
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.DefterdarCorners
import com.example.defterdar.ui.theme.DefterdarMotion
import com.example.defterdar.ui.theme.DefterdarSpacing
import com.example.defterdar.ui.theme.DefterdarSurface
import com.example.defterdar.ui.theme.DefterdarType
import com.example.defterdar.ui.theme.LocalReducedMotion
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Sadeleştirilmiş Özet ekranı:
 * - Yalnız bakiye (dokununca giren/çıkan ve dönem kırılımı açılır)
 * - En fazla tek uyarı satırı
 * - Son 5 işlem + "Tümü ›"
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OverviewScreen(
    snapshot: LedgerSnapshot,
    privacyMode: Boolean,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onOpenExpensesWithScope: (String) -> Unit,
    onOpenAnalysis: () -> Unit,
    onOpenBills: () -> Unit,
    onOpenDebts: () -> Unit,
    onAddTasOcagi: () -> Unit,
    dismissedClosingCycleEnd: String? = null,
    onDismissClosing: () -> Unit = {}
) {
    val cur = snapshot.settings.currency
    val reducedMotion = LocalReducedMotion.current
    val remainingDays = computeRemainingDays(snapshot.cycleStart, snapshot.cycleEnd)
    var showBalanceDetails by remember { mutableStateOf(false) }

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize()
    ) {
        LazyColumn(
            contentPadding = PaddingValues(
                horizontal = DefterdarSpacing.Lg,
                vertical = DefterdarSpacing.Lg
            ),
            verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Xl),
            modifier = Modifier.fillMaxSize()
        ) {
            // 1. BAKİYE BLOĞU (dokununca giren/çıkan açılır)
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showBalanceDetails = !showBalanceDetails }
                        .padding(vertical = DefterdarSpacing.Xs),
                    verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Xs)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Dönem geliri − gideri",
                            style = DefterdarType.Body,
                            color = DefterdarColors.InkSecondary
                        )
                        Text(
                            text = if (showBalanceDetails) "Gizle ▴" else "Giren / çıkan ▾",
                            style = DefterdarType.Caption,
                            color = DefterdarColors.Accent,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    AnimatedBalanceText(
                        amount = snapshot.cycleIncome - snapshot.cycleDeductions - snapshot.cycleTotal,
                        privacyMode = privacyMode,
                        currency = cur,
                        style = DefterdarType.Amount,
                        color = if (snapshot.cycleIncome - snapshot.cycleDeductions - snapshot.cycleTotal < 0.0) DefterdarColors.Danger else DefterdarColors.InkPrimary
                    )

                    if (remainingDays != null) {
                        Text(
                            text = if (remainingDays > 0) "$remainingDays gün kaldı" else "Dönem sonu",
                            style = DefterdarType.Caption,
                            color = DefterdarColors.InkMuted
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenExpensesWithScope("ortak") }
                            .padding(top = DefterdarSpacing.Xs),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Ortak harcama",
                            style = DefterdarType.Caption,
                            color = DefterdarColors.InkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(DefterdarSpacing.Sm))
                        Text(
                            text = formatMoney(snapshot.cycleOrtak, privacyMode, cur),
                            style = DefterdarType.AmountCaption,
                            color = DefterdarColors.InkPrimary,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    if (snapshot.totalCcDebt > 0.0) {
                        val afterCardDebt = snapshot.walletBalance - snapshot.totalCcDebt
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenDebts() }
                                .padding(top = DefterdarSpacing.Xs),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Kart borcu çıkınca kalan",
                                style = DefterdarType.Caption,
                                color = DefterdarColors.InkSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(DefterdarSpacing.Sm))
                            Text(
                                text = formatMoney(afterCardDebt, privacyMode, cur),
                                style = DefterdarType.AmountCaption,
                                color = if (afterCardDebt < 0.0) DefterdarColors.Danger else DefterdarColors.InkPrimary,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    AnimatedVisibility(
                        visible = showBalanceDetails,
                        enter = expandVertically(DefterdarMotion.tabSpec(reducedMotion)) + fadeIn(DefterdarMotion.tabSpec(reducedMotion)),
                        exit = shrinkVertically(DefterdarMotion.tabSpec(reducedMotion)) + fadeOut(DefterdarMotion.tabSpec(reducedMotion))
                    ) {
                        Column {
                            Spacer(Modifier.height(DefterdarSpacing.Sm))
                            HorizontalDivider(
                                thickness = DefterdarSurface.DividerThickness,
                                color = DefterdarColors.Divider
                            )
                            Spacer(Modifier.height(DefterdarSpacing.Sm))

                            BalanceDetailRow(
                                label = "Devreden bakiye",
                                value = formatMoney(snapshot.carryoverBalance, privacyMode, cur),
                                valueColor = if (snapshot.carryoverBalance < 0.0) DefterdarColors.Danger else DefterdarColors.InkSecondary
                            )
                            BalanceDetailRow(
                                label = "Hesapta kalan (devreden + bu dönem)",
                                value = formatMoney(snapshot.walletBalance, privacyMode, cur),
                                valueColor = if (snapshot.walletBalance < 0.0) DefterdarColors.Danger else DefterdarColors.InkPrimary
                            )
                            BalanceDetailRow(
                                label = "Giren",
                                value = "+${formatMoney(snapshot.cycleIncome, privacyMode, cur)}",
                                valueColor = DefterdarColors.Income
                            )
                            BalanceDetailRow(
                                label = "Çıkan",
                                value = "−${formatMoney(snapshot.cycleDeductions + snapshot.cycleTotal, privacyMode, cur)}",
                                valueColor = DefterdarColors.Expense
                            )
                            if (snapshot.totalCcDebt > 0.0) {
                                BalanceDetailRow(
                                    label = "Kalan kart borcu",
                                    value = formatMoney(snapshot.totalCcDebt, privacyMode, cur),
                                    valueColor = DefterdarColors.Expense,
                                    onClick = onOpenDebts
                                )
                            }
                            if (snapshot.cardCycleSpend > 0.0) {
                                BalanceDetailRow(
                                    label = "Kartlarda biriken",
                                    value = formatMoney(snapshot.cardCycleSpend, privacyMode, cur),
                                    valueColor = DefterdarColors.InkSecondary,
                                    onClick = onOpenDebts
                                )
                            }
                            BalanceDetailRow(
                                label = "Ortak harcama",
                                value = formatMoney(snapshot.cycleOrtak, privacyMode, cur),
                                valueColor = DefterdarColors.InkSecondary,
                                onClick = { onOpenExpensesWithScope("ortak") }
                            )
                            if (snapshot.cycleSahsi > 0.0) {
                                BalanceDetailRow(
                                    label = "Şahsi harcama",
                                    value = formatMoney(snapshot.cycleSahsi, privacyMode, cur),
                                    valueColor = DefterdarColors.InkSecondary,
                                    onClick = { onOpenExpensesWithScope("sahsi") }
                                )
                            }
                        }
                    }
                }
            }

            // 2. TEK UYARI (en fazla bir öncelikli satır)
            val alert = pickPrimaryAlert(
                snapshot, privacyMode, cur, onOpenBills, onOpenAnalysis, onOpenDebts, onAddTasOcagi,
                dismissedClosingCycleEnd, onDismissClosing
            )
            if (alert != null) {
                item {
                    val alertInteraction = remember { MutableInteractionSource() }
                    Surface(
                        onClick = alert.onClick,
                        interactionSource = alertInteraction,
                        shape = DefterdarCorners.CardShape,
                        color = if (alert.isDanger) DefterdarColors.DangerSoft else DefterdarColors.AccentSoft,
                        border = BorderStroke(
                            DefterdarSurface.DividerThickness,
                            if (alert.isDanger) DefterdarColors.DangerBorder else DefterdarColors.AccentBorder
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
                            .pressScale(alertInteraction)
                    ) {
                        val fg = if (alert.isDanger) DefterdarColors.DangerDark else DefterdarColors.Accent
                        Row(
                            modifier = Modifier.padding(
                                horizontal = DefterdarSpacing.Lg,
                                vertical = DefterdarSpacing.Md
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_alert_circle),
                                    contentDescription = null,
                                    tint = fg,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = alert.text,
                                    style = DefterdarType.Body,
                                    fontWeight = FontWeight.SemiBold,
                                    color = fg,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (alert.onDismiss != null) {
                                TextButton(onClick = alert.onDismiss) {
                                    Text("Kapat", style = DefterdarType.Caption, color = fg)
                                }
                            } else {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_chevron_right),
                                    contentDescription = "Aç",
                                    tint = fg,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 3. SON 5 İŞLEM (düz liste, ince çizgiyle ayrılmış, kutu içinde kutu yok)
            item {
                val recent = recentCycleExpenses(snapshot.expenses, snapshot.cycleStart, snapshot.cycleEnd)
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Son işlemler",
                            style = DefterdarType.Title,
                            color = DefterdarColors.InkPrimary
                        )
                        if (recent.isNotEmpty()) {
                            TextButton(onClick = { onOpenExpensesWithScope("") }) {
                                Text(
                                    text = "Tümü ›",
                                    style = DefterdarType.Body,
                                    fontWeight = FontWeight.SemiBold,
                                    color = DefterdarColors.Accent
                                )
                            }
                        }
                    }

                    if (recent.isEmpty()) {
                        Text(
                            text = "Bu dönemde henüz kayıtlı işlem yok.",
                            style = DefterdarType.Body,
                            color = DefterdarColors.InkMuted,
                            modifier = Modifier.padding(vertical = DefterdarSpacing.Md)
                        )
                    } else {
                        recent.forEachIndexed { idx, item ->
                            val primaryLabel = buildString {
                                val cat = item.category.ifBlank { item.itemName }
                                append(cat)
                                val place = item.merchant.ifBlank { item.merchantTag }
                                if (place.isNotBlank() && !place.equals("Genel", ignoreCase = true) && !place.equals(cat, ignoreCase = true)) {
                                    append(" · ")
                                    append(place)
                                }
                            }
                            val subLabel = buildString {
                                if (item.itemName.isNotBlank() && !item.itemName.equals(item.category, ignoreCase = true)) {
                                    append(item.itemName)
                                    append(" · ")
                                }
                                append(item.date)
                                append(" · ")
                                append(if (item.expenseScope == "sahsi") "Şahsi" else "Ortak")
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
                                    .clickable { onOpenExpensesWithScope("") }
                                    .padding(vertical = DefterdarSpacing.Md),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Md),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    CategoryBadge(
                                        category = item.category,
                                        title = item.itemName,
                                        merchant = item.merchant.ifBlank { item.merchantTag },
                                        size = 36.dp
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = primaryLabel,
                                            style = DefterdarType.Body,
                                            fontWeight = FontWeight.Medium,
                                            color = DefterdarColors.InkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = subLabel,
                                            style = DefterdarType.Caption,
                                            color = DefterdarColors.InkMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                Spacer(Modifier.width(DefterdarSpacing.Sm))
                                Text(
                                    text = "−${formatMoney(item.totalPrice, privacyMode, cur)}",
                                    style = DefterdarType.AmountBody,
                                    color = DefterdarColors.Expense,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                            if (idx < recent.lastIndex) {
                                HorizontalDivider(
                                    thickness = DefterdarSurface.DividerThickness,
                                    color = DefterdarColors.Divider
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class OverviewAlert(
    val text: String,
    val isDanger: Boolean,
    val onClick: () -> Unit,
    val onDismiss: (() -> Unit)? = null
)

private fun pickPrimaryAlert(
    snapshot: LedgerSnapshot,
    privacyMode: Boolean,
    currency: String,
    onOpenBills: () -> Unit,
    onOpenAnalysis: () -> Unit,
    onOpenDebts: () -> Unit,
    onAddTasOcagi: () -> Unit,
    dismissedClosingCycleEnd: String?,
    onDismissClosing: () -> Unit
): OverviewAlert? {
    if (snapshot.aidatUnpaidCount > 0) {
        return OverviewAlert(
            text = "${snapshot.aidatUnpaidCount} ödenmemiş aidat (${formatMoney(snapshot.aidatUnpaidTl, privacyMode, currency)})",
            isDanger = true,
            onClick = onOpenBills
        )
    }
    if (shouldShowClosingBanner(snapshot.showMorningClosingBanner, snapshot.previousClosing, dismissedClosingCycleEnd)) {
        val prev = snapshot.previousClosing!!
        return OverviewAlert(
            text = "Önceki dönem (${prev.cycleLabel}): ${formatMoney(prev.cycleTotal, privacyMode, currency)}",
            isDanger = false,
            onClick = onOpenAnalysis,
            onDismiss = onDismissClosing
        )
    }
    if (!snapshot.tasOcagiDone && snapshot.tasOcagiRecords.isNotEmpty()) {
        return OverviewAlert(
            text = "Taş Ocağı bu dönem henüz girilmedi",
            isDanger = true,
            onClick = onAddTasOcagi
        )
    }
    return null
}

@Composable
private fun BalanceDetailRow(
    label: String,
    value: String,
    valueColor: Color,
    onClick: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = DefterdarSpacing.Xs),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = DefterdarType.Body,
            color = DefterdarColors.InkSecondary
        )
        Text(
            text = value,
            style = DefterdarType.AmountBody,
            color = valueColor
        )
    }
}

private fun computeRemainingDays(cycleStart: String, cycleEnd: String): Int? {
    if (cycleStart.isBlank() || cycleEnd.isBlank()) return null
    return try {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val startMs = sdf.parse(cycleStart)?.time ?: return null
        val endMs = sdf.parse(cycleEnd)?.time ?: return null
        val dayMs = 86_400_000L
        val totalDays = (((endMs - startMs) / dayMs).toInt() + 1).coerceAtLeast(1)
        val nowMs = System.currentTimeMillis()
        val elapsedDays = (((nowMs - startMs) / dayMs).toInt() + 1).coerceIn(1, totalDays)
        (totalDays - elapsedDays).coerceAtLeast(0)
    } catch (_: Exception) {
        null
    }
}
