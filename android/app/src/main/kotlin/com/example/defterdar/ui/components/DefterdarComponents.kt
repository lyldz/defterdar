package com.example.defterdar.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import com.example.defterdar.R
import com.example.defterdar.ui.isValidIsoDate
import com.example.defterdar.ui.motion.SheetSpringEnter
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.DefterdarCorners
import com.example.defterdar.ui.theme.DefterdarSpacing
import com.example.defterdar.ui.theme.DefterdarSurface
import com.example.defterdar.ui.theme.DefterdarType
import com.example.defterdar.ui.theme.LocalReducedMotion

/**
 * Standart Defterdar kart yüzeyi: gölgesiz düz yüzey, 1dp ince kenarlık ve 12dp köşe.
 */
@Composable
fun DefterdarCard(
    modifier: Modifier = Modifier,
    containerColor: Color = DefterdarColors.SurfaceCard,
    borderColor: Color = DefterdarColors.Divider,
    cornerRadius: Dp = DefterdarCorners.Small,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = containerColor,
            border = BorderStroke(DefterdarSurface.DividerThickness, borderColor),
            shadowElevation = DefterdarSurface.FlatElevation
        ) {
            Column(modifier = Modifier.padding(DefterdarSpacing.Lg), content = content)
        }
    } else {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = containerColor,
            border = BorderStroke(DefterdarSurface.DividerThickness, borderColor),
            shadowElevation = DefterdarSurface.FlatElevation
        ) {
            Column(modifier = Modifier.padding(DefterdarSpacing.Lg), content = content)
        }
    }
}

/**
 * Sade bölüm başlığı ve isteğe bağlı sağ aksiyon etiketi.
 */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onActionClick: (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = DefterdarType.Title,
            color = DefterdarColors.InkPrimary,
            modifier = Modifier.weight(1f)
        )
        if (actionText != null && onActionClick != null) {
            TextButton(
                onClick = onActionClick,
                modifier = Modifier.defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
            ) {
                Text(
                    text = actionText,
                    style = DefterdarType.Body,
                    fontWeight = FontWeight.SemiBold,
                    color = DefterdarColors.Accent
                )
            }
        }
    }
}

/**
 * Yumuşak arka planlı durum / kapsam etiketi (örn. Ortak Ev, Şahsi, Ödendi).
 */
@Composable
fun StatusPill(
    text: String,
    bgColor: Color,
    textColor: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bgColor)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = textColor,
            maxLines = 1
        )
    }
}

/** Takvim düğmeli tarih alanı (YYYY-AA-GG); Bugün / Dün tek tık kısayolları ile. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String = "Tarih",
    modifier: Modifier = Modifier,
    showQuickChips: Boolean = true
) {
    var showPicker by remember { mutableStateOf(false) }
    val todayStr = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) }
    val yesterdayStr = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(System.currentTimeMillis() - 86_400_000L)) }

    Column(modifier = modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(label) },
            trailingIcon = {
                IconButton(onClick = { showPicker = true }) {
                    Icon(painter = painterResource(id = R.drawable.ic_calendar), contentDescription = "Takvim", modifier = Modifier.size(18.dp))
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        )
        if (showQuickChips) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 4.dp)
            ) {
                FilterChip(
                    selected = value == todayStr,
                    onClick = { onValueChange(todayStr) },
                    label = { Text("Bugün", fontSize = 11.sp) }
                )
                FilterChip(
                    selected = value == yesterdayStr,
                    onClick = { onValueChange(yesterdayStr) },
                    label = { Text("Dün", fontSize = 11.sp) }
                )
            }
        }
    }
    if (showPicker) {
        val state = rememberDatePickerState()
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let {
                        onValueChange(SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(it)))
                    }
                    showPicker = false
                }) { Text("Seç", fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { showPicker = false }) { Text("İptal") } }
        ) { DatePicker(state = state) }
    }
}

/** Aramalı kategori seçici; sık kullanılanlar üstte. */
@Composable
fun CategoryPickerDialog(
    categories: List<String>,
    usage: Map<String, Int>,
    selected: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val trLocale = Locale.forLanguageTag("tr-TR")
    val shown = remember(categories, usage, query) {
        val q = query.trim().lowercase(trLocale)
        categories.filter { q.isEmpty() || it.lowercase(trLocale).contains(q) }
            .sortedByDescending { usage[it] ?: 0 }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DefterdarColors.SurfaceCard,
        title = { Text("Kategori Seçin", fontWeight = FontWeight.Bold) },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Kategori ara...") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                    items(shown) { c ->
                        TextButton(onClick = { onPick(c) }, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                c,
                                color = if (c == selected) DefterdarColors.BrandNavy else DefterdarColors.InkPrimary,
                                fontWeight = if (c == selected) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.weight(1f)
                            )
                            val n = usage[c] ?: 0
                            if (n > 0) Text("$n", fontSize = 11.sp, color = DefterdarColors.InkMuted)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Kapat") } }
    )
}

/** Tek tip düzenleme alanı tanımı (EditRecordSheet için). */
data class EditField(val key: String, val label: String, val initial: String, val kind: EditKind = EditKind.TEXT)

enum class EditKind { TEXT, MONEY, DATE }

/**
 * Gelir, kesinti, kart, borç ve aidat için ortak düzenleme sayfası.
 * onSave sunucuya gönderilecek alanları (anahtar -> değer) alır, başarı durumunu döndürür.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditRecordSheet(
    title: String,
    fields: List<EditField>,
    onDismiss: () -> Unit,
    onSave: suspend (Map<String, Any>) -> Boolean
) {
    val values = remember { mutableStateMapOf<String, String>().apply { fields.forEach { put(it.key, it.initial) } } }
    var err by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    ModalBottomSheet(
        onDismissRequest = { if (!saving) onDismiss() },
        containerColor = DefterdarColors.SurfaceCard,
        shape = DefterdarCorners.TopSheetShape
    ) {
        SheetSpringEnter {
            Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = DefterdarColors.InkPrimary)
            fields.forEach { f ->
                when (f.kind) {
                    EditKind.DATE -> DateField(values[f.key].orEmpty(), { values[f.key] = it; err = "" }, f.label)
                    else -> OutlinedTextField(
                        value = values[f.key].orEmpty(),
                        onValueChange = { values[f.key] = it; err = "" },
                        label = { Text(f.label) },
                        keyboardOptions = if (f.kind == EditKind.MONEY) KeyboardOptions(keyboardType = KeyboardType.Decimal) else KeyboardOptions.Default,
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            if (err.isNotEmpty()) Text(err, color = DefterdarColors.Danger, style = DefterdarType.Caption, fontWeight = FontWeight.SemiBold)
            Button(
                onClick = {
                    val out = mutableMapOf<String, Any>()
                    for (f in fields) {
                        val v = values[f.key].orEmpty().trim()
                        when (f.kind) {
                            EditKind.MONEY -> {
                                val d = v.replace(",", ".").toDoubleOrNull()
                                if (d == null || d < 0.0) { err = "${f.label}: geçerli bir tutar girin."; return@Button }
                                out[f.key] = d
                            }
                            EditKind.DATE -> {
                                if (v.isNotEmpty() && !isValidIsoDate(v)) { err = "${f.label}: YYYY-AA-GG formatında olmalı."; return@Button }
                                if (v.isNotEmpty()) out[f.key] = v
                            }
                            EditKind.TEXT -> out[f.key] = v
                        }
                    }
                    scope.launch {
                        saving = true
                        val ok = onSave(out)
                        saving = false
                        if (ok) onDismiss() else err = "Kaydedilemedi. Bağlantıyı kontrol edin."
                    }
                },
                enabled = !saving,
                shape = DefterdarCorners.CardShape,
                colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Accent),
                modifier = Modifier.fillMaxWidth().height(DefterdarSurface.MinTouchTarget)
            ) { Text(if (saving) "Kaydediliyor..." else "Değişiklikleri Kaydet", fontWeight = FontWeight.Bold) }
        }
        }
    }
}

/**
 * Kategori adına göre anlamsal pastel dairesel rozet + ince çizgili (Outlined 2dp) vektör ikon.
 */
@Composable
fun CategoryBadge(
    category: String,
    size: Dp = 36.dp,
    modifier: Modifier = Modifier
) {
    val tr = Locale.forLanguageTag("tr-TR")
    val low = category.trim().lowercase(tr)
    val (bg, fg, iconRes) = when {
        low.contains("market") || low.contains("gıda") || low.contains("manav") || low.contains("fırın") || low.contains("kasap") ->
            Triple(DefterdarColors.IncomeSoft, DefterdarColors.IncomeDark, R.drawable.ic_cat_market)
        low.contains("elektrik") || low.contains("su ") || low == "su" || low.contains("doğalgaz") || low.contains("internet") || low.contains("fatura") || low.contains("vodafone") ->
            Triple(DefterdarColors.AccentSoft, DefterdarColors.Accent, R.drawable.ic_cat_bill)
        low.contains("aidat") || low.contains("kira") || low.contains("ev ") ->
            Triple(DefterdarColors.AccentSoft, DefterdarColors.Accent, R.drawable.ic_cat_home)
        low.contains("sağlık") || low.contains("eczane") || low.contains("hastane") ->
            Triple(DefterdarColors.DangerSoft, DefterdarColors.DangerDark, R.drawable.ic_cat_health)
        low.contains("ulaşım") || low.contains("yakıt") || low.contains("akaryakıt") || low.contains("otobüs") || low.contains("taksi") ->
            Triple(DefterdarColors.AccentSoft, DefterdarColors.Accent, R.drawable.ic_cat_transport)
        low.contains("yemek") || low.contains("kafe") || low.contains("kahve") || low.contains("taş ocağı") || low.contains("restoran") ->
            Triple(DefterdarColors.SurfaceSubtle, DefterdarColors.InkSecondary, R.drawable.ic_cat_food)
        low.contains("kart") ->
            Triple(DefterdarColors.AccentSoft, DefterdarColors.Accent, R.drawable.ic_cat_card)
        low.contains("altın") || low.contains("döviz") || low.contains("borç") ->
            Triple(DefterdarColors.AccentSoft, DefterdarColors.Accent, R.drawable.ic_cat_gold)
        low.contains("maaş") || low.contains("gelir") ->
            Triple(DefterdarColors.IncomeSoft, DefterdarColors.IncomeDark, R.drawable.ic_cat_income)
        low.contains("giyim") || low.contains("alışveriş") || low.contains("elektronik") ->
            Triple(DefterdarColors.SurfaceSubtle, DefterdarColors.InkSecondary, R.drawable.ic_cat_shopping)
        else ->
            Triple(DefterdarColors.SurfaceSubtle, DefterdarColors.InkSecondary, R.drawable.ic_cat_tag)
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(bg),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(id = iconRes),
            contentDescription = category,
            tint = fg,
            modifier = Modifier.size(size * 0.52f)
        )
    }
}

/**
 * Fintech tarzı animasyonlu Shimmer Skeleton yükleme iskeleti.
 */
@Composable
fun DefterdarLoadingSkeleton(modifier: Modifier = Modifier) {
    val reducedMotion = LocalReducedMotion.current
    val brush = if (reducedMotion) {
        Brush.linearGradient(listOf(DefterdarColors.SurfaceSubtle, DefterdarColors.SurfaceSubtle))
    } else {
        val transition = rememberInfiniteTransition(label = "shimmer")
        val translate by transition.animateFloat(
            initialValue = -300f,
            targetValue = 1100f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "shimmerX"
        )
        Brush.linearGradient(
            colors = listOf(
                DefterdarColors.SurfaceSubtle,
                DefterdarColors.Divider,
                DefterdarColors.SurfaceSubtle
            ),
            start = Offset(translate - 260f, 0f),
            end = Offset(translate, 220f)
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(DefterdarSpacing.Lg),
        verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Lg)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.6f)
                .height(44.dp)
                .clip(DefterdarCorners.CardShape)
                .background(brush)
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(DefterdarCorners.CardShape)
                .background(brush)
        )
        repeat(5) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(DefterdarCorners.CardShape)
                    .background(brush)
            )
        }
    }
}

