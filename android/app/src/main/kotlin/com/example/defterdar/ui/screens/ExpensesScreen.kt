package com.example.defterdar.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.defterdar.R
import com.example.defterdar.data.DefterdarApi
import com.example.defterdar.data.ExpenseItem
import com.example.defterdar.data.LedgerSnapshot
import com.example.defterdar.ui.components.CategoryBadge
import com.example.defterdar.ui.components.StatusPill
import com.example.defterdar.ui.computeExpenseFilterSummary
import com.example.defterdar.ui.formatExpenseFilterSummary
import com.example.defterdar.ui.formatMoney
import com.example.defterdar.ui.isDateInCycle
import com.example.defterdar.ui.motion.SheetSpringEnter
import com.example.defterdar.ui.motion.SwipeableTransactionRow
import com.example.defterdar.ui.parseHexColor
import com.example.defterdar.ui.parseMoney
import com.example.defterdar.ui.parseQuantity
import com.example.defterdar.ui.plainNumber
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.DefterdarCorners
import com.example.defterdar.ui.theme.DefterdarSpacing
import com.example.defterdar.ui.theme.DefterdarSurface
import com.example.defterdar.ui.theme.DefterdarType
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class ExpenseGroupBlock(
    val key: String,
    val isReceiptGroup: Boolean,
    val date: String,
    val merchant: String,
    val paymentMethod: String,
    val total: Double,
    val photoFilename: String,
    val items: List<ExpenseItem>
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExpensesScreen(
    snapshot: LedgerSnapshot,
    privacyMode: Boolean,
    initialScopeFilter: String,
    onScopeFilterConsumed: () -> Unit = {},
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onToggleScope: (String) -> Unit,
    onUpdateExpense: suspend (
        id: String,
        date: String,
        merchant: String,
        itemName: String,
        category: String,
        quantity: Double,
        totalPrice: Double,
        scope: String,
        paymentMethod: String
    ) -> Boolean,
    onDelete: (String) -> Unit,
    onGoEntry: () -> Unit
) {
    val cur = snapshot.settings.currency
    val scope = rememberCoroutineScope()

    var searchExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedGroupId by remember { mutableStateOf<String?>(null) }
    var scopeFilter by remember { mutableStateOf(initialScopeFilter) }
    // Özet'ten gelen filtre bir kez uygulanır; sonra kullanıcının seçimi geçerlidir
    LaunchedEffect(initialScopeFilter) {
        if (initialScopeFilter.isNotEmpty()) {
            scopeFilter = initialScopeFilter
            onScopeFilterConsumed()
        }
    }
    var onlyWithPhoto by remember { mutableStateOf(false) }

    var detailBlock by remember { mutableStateOf<ExpenseGroupBlock?>(null) }
    var editingItem by remember { mutableStateOf<ExpenseItem?>(null) }
    var pendingDeleteItem by remember { mutableStateOf<ExpenseItem?>(null) }
    var viewingPhotoFilename by remember { mutableStateOf<String?>(null) }

    val filtered = remember(snapshot.expenses, snapshot.cycleStart, snapshot.cycleEnd, searchQuery, selectedGroupId, scopeFilter, onlyWithPhoto) {
        val q = searchQuery.trim().lowercase(Locale.forLanguageTag("tr-TR"))
        snapshot.expenses.filter { e ->
            val matchGroup = selectedGroupId == null || e.groupId == selectedGroupId
            val matchScope = scopeFilter.isEmpty() || e.expenseScope == scopeFilter
            val matchPhoto = !onlyWithPhoto || e.receiptPhotoFilename.isNotBlank()
            val matchQuery = q.isEmpty() ||
                e.itemName.lowercase(Locale.forLanguageTag("tr-TR")).contains(q) ||
                e.merchant.lowercase(Locale.forLanguageTag("tr-TR")).contains(q) ||
                e.merchantTag.lowercase(Locale.forLanguageTag("tr-TR")).contains(q) ||
                e.category.lowercase(Locale.forLanguageTag("tr-TR")).contains(q)
            isDateInCycle(e.date, snapshot.cycleStart, snapshot.cycleEnd) &&
                matchGroup && matchScope && matchPhoto && matchQuery
        }
    }

    val blocks = remember(filtered) {
        val result = mutableListOf<ExpenseGroupBlock>()
        val receiptBuckets = linkedMapOf<String, MutableList<ExpenseItem>>()
        val singles = mutableListOf<ExpenseItem>()

        filtered.forEach { e ->
            if (e.receiptId.isNotBlank()) {
                receiptBuckets.getOrPut(e.receiptId) { mutableListOf() }.add(e)
            } else {
                singles.add(e)
            }
        }

        receiptBuckets.forEach { (rid, list) ->
            if (list.size > 1) {
                val first = list.first()
                result.add(
                    ExpenseGroupBlock(
                        key = "rcpt_$rid",
                        isReceiptGroup = true,
                        date = first.date,
                        merchant = first.merchant.ifBlank { first.merchantTag },
                        paymentMethod = first.paymentMethod,
                        total = list.sumOf { it.totalPrice },
                        photoFilename = list.firstNotNullOfOrNull { it.receiptPhotoFilename.ifBlank { null } }.orEmpty(),
                        items = list
                    )
                )
            } else {
                singles.addAll(list)
            }
        }

        singles.forEach { e ->
            result.add(
                ExpenseGroupBlock(
                    key = "exp_${e.id}",
                    isReceiptGroup = false,
                    date = e.date,
                    merchant = e.merchant.ifBlank { e.merchantTag },
                    paymentMethod = e.paymentMethod,
                    total = e.totalPrice,
                    photoFilename = e.receiptPhotoFilename,
                    items = listOf(e)
                )
            )
        }
        result.sortedByDescending { it.date }
    }

    fun requestDelete(item: ExpenseItem) {
        if (snapshot.settings.confirmBeforeDelete) {
            pendingDeleteItem = item
        } else {
            onDelete(item.id)
        }
    }

    val selectedGroupName = remember(selectedGroupId, snapshot.groups) {
        snapshot.groups.firstOrNull { it.id == selectedGroupId }?.name
    }
    val filterSummary = remember(
        filtered,
        scopeFilter,
        selectedGroupName,
        onlyWithPhoto,
        snapshot.cycleStart,
        snapshot.cycleEnd
    ) {
        computeExpenseFilterSummary(
            items = filtered,
            scopeFilter = scopeFilter,
            selectedGroupName = selectedGroupName,
            onlyWithPhoto = onlyWithPhoto,
            cycleStart = snapshot.cycleStart,
            cycleEnd = snapshot.cycleEnd
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DefterdarColors.CanvasBg)
    ) {
        // Kompakt üst alan: arama ikonu + tek sıra filtreler
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(DefterdarColors.SurfaceCard)
                .padding(horizontal = DefterdarSpacing.Sm, vertical = DefterdarSpacing.Xs),
            verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Xs)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Xs)
            ) {
                IconButton(
                    onClick = {
                        if (searchExpanded) {
                            searchExpanded = false
                            searchQuery = ""
                        } else {
                            searchExpanded = true
                        }
                    },
                    modifier = Modifier.size(DefterdarSurface.MinTouchTarget)
                ) {
                    Icon(
                        painter = painterResource(id = if (searchExpanded) R.drawable.ic_close else R.drawable.ic_search),
                        contentDescription = if (searchExpanded) "Aramayı Kapat" else "Ara",
                        tint = if (searchExpanded || searchQuery.isNotEmpty()) DefterdarColors.Accent else DefterdarColors.InkSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }

                LazyRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val scopes = listOf("" to "Tümü", "ortak" to "Ortak Ev", "sahsi" to "Şahsi")
                    items(scopes) { (key, label) ->
                        val isSel = scopeFilter == key
                        FilterChip(
                            selected = isSel,
                            onClick = { scopeFilter = key },
                            label = {
                                Text(
                                    text = label,
                                    style = DefterdarType.Caption,
                                    fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = DefterdarColors.Accent,
                                selectedLabelColor = Color.White
                            )
                        )
                    }

                    item {
                        FilterChip(
                            selected = onlyWithPhoto,
                            onClick = { onlyWithPhoto = !onlyWithPhoto },
                            label = {
                                Text(
                                    text = "Fotoğraflı",
                                    style = DefterdarType.Caption,
                                    fontWeight = if (onlyWithPhoto) FontWeight.Bold else FontWeight.Medium
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = DefterdarColors.Accent,
                                selectedLabelColor = Color.White
                            )
                        )
                    }

                    items(snapshot.groups, key = { it.id }) { grp ->
                        val grpColor = parseHexColor(grp.colorHex)
                        val isSel = selectedGroupId == grp.id
                        FilterChip(
                            selected = isSel,
                            onClick = { selectedGroupId = if (isSel) null else grp.id },
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(if (isSel) Color.White else grpColor)
                                )
                            },
                            label = {
                                Text(
                                    text = grp.name,
                                    style = DefterdarType.Caption,
                                    fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = grpColor,
                                selectedLabelColor = Color.White
                            )
                        )
                    }
                }
            }

            AnimatedVisibility(visible = searchExpanded || searchQuery.isNotEmpty()) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Ürün, market veya kategori ara...", style = DefterdarType.Caption, color = DefterdarColors.InkMuted) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_close),
                                    contentDescription = "Temizle",
                                    tint = DefterdarColors.InkSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = DefterdarCorners.CardShape,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = DefterdarColors.SurfaceSubtle,
                        unfocusedContainerColor = DefterdarColors.SurfaceSubtle,
                        focusedBorderColor = DefterdarColors.Accent,
                        unfocusedBorderColor = Color.Transparent
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = DefterdarSpacing.Sm, vertical = DefterdarSpacing.Xs)
                )
            }
        }
        HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)

        // Liste üstünde seçili filtre ve dönem toplamı
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(DefterdarColors.SurfaceSubtle)
                .padding(horizontal = DefterdarSpacing.Lg, vertical = DefterdarSpacing.Sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = formatExpenseFilterSummary(filterSummary, privacyMode, cur),
                style = DefterdarType.AmountCaption,
                color = DefterdarColors.InkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)

        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize()
        ) {
            if (blocks.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(DefterdarSpacing.Xl),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)
                    ) {
                        Text(
                            text = if (searchQuery.isNotBlank() || scopeFilter.isNotEmpty() || selectedGroupId != null || onlyWithPhoto)
                                "Filtreye uyan harcama bulunamadı"
                            else
                                "Henüz harcama kaydı yok",
                            style = DefterdarType.Title,
                            color = DefterdarColors.InkPrimary
                        )
                        Text(
                            text = "Kamerayla fiş çekebilir veya el ile hızlıca yeni harcama ekleyebilirsiniz.",
                            style = DefterdarType.Body,
                            color = DefterdarColors.InkSecondary
                        )
                        Spacer(Modifier.height(DefterdarSpacing.Xs))
                        Button(
                            onClick = onGoEntry,
                            shape = DefterdarCorners.CardShape,
                            colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Accent),
                            modifier = Modifier.defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
                        ) {
                            Text("Yeni Harcama Ekle", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = DefterdarSpacing.Lg, vertical = DefterdarSpacing.Xs),
                    modifier = Modifier.fillMaxSize()
                ) {
                    itemsIndexed(blocks, key = { _, b -> b.key }) { blockIdx, block ->
                        if (block.isReceiptGroup) {
                            val firstItem = block.items.first()
                            CompactTransactionRow(
                                category = firstItem.category.ifBlank { "Market" },
                                badgeTitle = firstItem.itemName,
                                merchant = block.merchant,
                                title = "${block.merchant.ifBlank { "Fiş" }} · ${block.items.size} kalem",
                                subtitle = "${block.date} · ${block.paymentMethod}",
                                amountText = "−${formatMoney(block.total, privacyMode, cur)}",
                                onClick = { detailBlock = block }
                            )
                        } else {
                            val item = block.items.first()
                            val isSahsi = item.expenseScope == "sahsi"
                            val titleText = item.itemName.ifBlank { item.category }
                            val merchantText = item.merchant.ifBlank { item.merchantTag }
                            val subText = buildString {
                                append(item.date)
                                append(" · ")
                                append(if (isSahsi) "Şahsi" else "Ortak")
                                if (merchantText.isNotBlank() && !merchantText.equals("Genel", ignoreCase = true) && !merchantText.equals(titleText, ignoreCase = true)) {
                                    append(" · ")
                                    append(merchantText)
                                }
                            }
                            SwipeableTransactionRow(
                                onEdit = { editingItem = item },
                                onDelete = { requestDelete(item) }
                            ) {
                                CompactTransactionRow(
                                    category = item.category,
                                    badgeTitle = item.itemName,
                                    merchant = merchantText,
                                    title = titleText,
                                    subtitle = subText,
                                    amountText = "−${formatMoney(item.totalPrice, privacyMode, cur)}",
                                    onClick = { detailBlock = block }
                                )
                            }
                        }
                        if (blockIdx < blocks.lastIndex) {
                            HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
                        }
                    }
                }
            }
        }
    }

    // Satır Detay Paneli (tek harcama veya fiş grubu)
    detailBlock?.let { blk ->
        if (blk.isReceiptGroup) {
            ReceiptDetailSheet(
                block = blk,
                currency = cur,
                privacyMode = privacyMode,
                onDismiss = { detailBlock = null },
                onViewPhoto = { fname ->
                    detailBlock = null
                    viewingPhotoFilename = fname
                },
                onToggleScope = { id ->
                    detailBlock = null
                    onToggleScope(id)
                },
                onEdit = { item ->
                    detailBlock = null
                    editingItem = item
                },
                onDelete = { item ->
                    detailBlock = null
                    requestDelete(item)
                }
            )
        } else {
            val item = blk.items.first()
            ExpenseDetailSheet(
                item = item,
                currency = cur,
                privacyMode = privacyMode,
                onDismiss = { detailBlock = null },
                onViewPhoto = if (item.receiptPhotoFilename.isNotBlank()) {
                    {
                        detailBlock = null
                        viewingPhotoFilename = item.receiptPhotoFilename
                    }
                } else null,
                onToggleScope = {
                    detailBlock = null
                    onToggleScope(item.id)
                },
                onEdit = {
                    detailBlock = null
                    editingItem = item
                },
                onDelete = {
                    detailBlock = null
                    requestDelete(item)
                }
            )
        }
    }

    // Silme Onay Diyaloğu (confirmBeforeDelete)
    pendingDeleteItem?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingDeleteItem = null },
            containerColor = DefterdarColors.SurfaceCard,
            title = { Text("Harcamayı Sil", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "\"${item.itemName}\" (${formatMoney(item.totalPrice, privacyMode, cur)}) kaydını silmek istediğinize emin misiniz?",
                    fontSize = 14.sp,
                    color = DefterdarColors.InkSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val id = item.id
                        pendingDeleteItem = null
                        onDelete(id)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Coral),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Sil", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteItem = null }) {
                    Text("Vazgeç")
                }
            }
        )
    }

    // Harcama Düzenle BottomSheet
    editingItem?.let { item ->
        EditExpenseBottomSheet(
            item = item,
            categories = snapshot.pickableExpenseCategories.ifEmpty { listOf("Market", "Fırın & Unlu Mamul", "Yeme & İçme", "Diğer") },
            categoryUsage = snapshot.categoryUsage,
            onDismiss = { editingItem = null },
            onSave = { date, merchant, name, cat, qty, total, expScope, payment, onFailed ->
                scope.launch {
                    val ok = onUpdateExpense(item.id, date, merchant, name, cat, qty, total, expScope, payment)
                    if (ok) editingItem = null else onFailed()
                }
            },
            onDelete = {
                editingItem = null
                requestDelete(item)
            }
        )
    }

    // Fiş Fotoğrafı Tam Ekran Önizleyici
    viewingPhotoFilename?.let { fname ->
        ReceiptPhotoDialog(
            filename = fname,
            onDismiss = { viewingPhotoFilename = null }
        )
    }
}

@Composable
private fun CompactTransactionRow(
    category: String,
    badgeTitle: String = "",
    merchant: String = "",
    title: String,
    subtitle: String,
    amountText: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
            .clickable(onClick = onClick)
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
                category = category,
                title = badgeTitle.ifBlank { title },
                merchant = merchant,
                size = 36.dp
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = DefterdarType.Body,
                    fontWeight = FontWeight.Medium,
                    color = DefterdarColors.InkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = DefterdarType.Caption,
                    color = DefterdarColors.InkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.width(DefterdarSpacing.Sm))
        Text(
            text = amountText,
            style = DefterdarType.AmountBody,
            color = DefterdarColors.Expense,
            maxLines = 1,
            softWrap = false
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExpenseDetailSheet(
    item: ExpenseItem,
    currency: String,
    privacyMode: Boolean,
    onDismiss: () -> Unit,
    onViewPhoto: (() -> Unit)?,
    onToggleScope: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val isSahsi = item.expenseScope == "sahsi"
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = DefterdarColors.SurfaceCard,
        shape = DefterdarCorners.TopSheetShape
    ) {
        SheetSpringEnter {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = DefterdarSpacing.Lg)
                    .padding(bottom = DefterdarSpacing.Xl),
                verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Md)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Md)
                    ) {
                        CategoryBadge(
                            category = item.category,
                            title = item.itemName,
                            merchant = item.merchant.ifBlank { item.merchantTag },
                            size = 40.dp
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = item.itemName.ifBlank { item.category },
                                style = DefterdarType.Title,
                                color = DefterdarColors.InkPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${item.date} · ${item.merchant.ifBlank { item.merchantTag }} · ${item.category}",
                                style = DefterdarType.Caption,
                                color = DefterdarColors.InkSecondary
                            )
                        }
                    }
                    Spacer(Modifier.width(DefterdarSpacing.Sm))
                    Text(
                        text = "−${formatMoney(item.totalPrice, privacyMode, currency)}",
                        style = DefterdarType.AmountTitle,
                        color = DefterdarColors.Expense,
                        softWrap = false
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)) {
                    StatusPill(
                        text = when {
                            item.lockScope && isSahsi -> "Sabit Şahsi"
                            item.lockScope -> "Sabit Ortak"
                            isSahsi -> "Şahsi"
                            else -> "Ortak Ev"
                        },
                        bgColor = DefterdarColors.AccentSoft,
                        textColor = DefterdarColors.Accent
                    )
                    StatusPill(
                        text = item.paymentMethod,
                        bgColor = DefterdarColors.SurfaceSubtle,
                        textColor = DefterdarColors.InkSecondary
                    )
                }

                if (onViewPhoto != null) {
                    OutlinedButton(
                        onClick = onViewPhoto,
                        shape = DefterdarCorners.CardShape,
                        modifier = Modifier.fillMaxWidth().height(DefterdarSurface.MinTouchTarget)
                    ) {
                        Icon(painterResource(id = R.drawable.ic_photo), contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(DefterdarSpacing.Sm))
                        Text("Fiş Fotoğrafını Gör", style = DefterdarType.Body, fontWeight = FontWeight.SemiBold)
                    }
                }

                if (!item.lockScope) {
                    OutlinedButton(
                        onClick = onToggleScope,
                        shape = DefterdarCorners.CardShape,
                        modifier = Modifier.fillMaxWidth().height(DefterdarSurface.MinTouchTarget)
                    ) {
                        Text(
                            text = if (isSahsi) "Ortak Ev Olarak Değiştir" else "Şahsi Olarak Değiştir",
                            style = DefterdarType.Body,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)
                ) {
                    Button(
                        onClick = onEdit,
                        colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Accent),
                        shape = DefterdarCorners.CardShape,
                        modifier = Modifier.weight(1f).height(DefterdarSurface.MinTouchTarget)
                    ) {
                        Text("Düzenle", style = DefterdarType.Body, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onDelete,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = DefterdarColors.Danger),
                        shape = DefterdarCorners.CardShape,
                        modifier = Modifier.weight(1f).height(DefterdarSurface.MinTouchTarget)
                    ) {
                        Text("Sil", style = DefterdarType.Body, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReceiptDetailSheet(
    block: ExpenseGroupBlock,
    currency: String,
    privacyMode: Boolean,
    onDismiss: () -> Unit,
    onViewPhoto: (String) -> Unit,
    onToggleScope: (String) -> Unit,
    onEdit: (ExpenseItem) -> Unit,
    onDelete: (ExpenseItem) -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = DefterdarColors.SurfaceCard,
        shape = DefterdarCorners.TopSheetShape
    ) {
        SheetSpringEnter {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = DefterdarSpacing.Lg)
                    .padding(bottom = DefterdarSpacing.Xl),
                verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Md)
            ) {
                val firstReceiptItem = block.items.firstOrNull()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Md)
                    ) {
                        CategoryBadge(
                            category = firstReceiptItem?.category.orEmpty().ifBlank { "Market" },
                            title = firstReceiptItem?.itemName.orEmpty(),
                            merchant = block.merchant,
                            size = 40.dp
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = block.merchant.ifBlank { "Fiş" },
                                style = DefterdarType.Title,
                                color = DefterdarColors.InkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${block.date} · ${block.items.size} kalem · ${block.paymentMethod}",
                                style = DefterdarType.Caption,
                                color = DefterdarColors.InkSecondary
                            )
                        }
                    }
                    Spacer(Modifier.width(DefterdarSpacing.Sm))
                    Text(
                        text = "−${formatMoney(block.total, privacyMode, currency)}",
                        style = DefterdarType.AmountTitle,
                        color = DefterdarColors.Expense,
                        softWrap = false
                    )
                }

                if (block.photoFilename.isNotBlank()) {
                    OutlinedButton(
                        onClick = { onViewPhoto(block.photoFilename) },
                        shape = DefterdarCorners.CardShape,
                        modifier = Modifier.fillMaxWidth().height(DefterdarSurface.MinTouchTarget)
                    ) {
                        Icon(painterResource(id = R.drawable.ic_photo), contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(DefterdarSpacing.Sm))
                        Text("Fiş Fotoğrafını Gör", style = DefterdarType.Body, fontWeight = FontWeight.SemiBold)
                    }
                }

                HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)

                block.items.forEachIndexed { idx, item ->
                    val isSahsi = item.expenseScope == "sahsi"
                    Column(verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Xs)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)
                            ) {
                                CategoryBadge(
                                    category = item.category,
                                    title = item.itemName,
                                    merchant = item.merchant.ifBlank { block.merchant },
                                    size = 30.dp
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.itemName,
                                        style = DefterdarType.BodyStrong,
                                        color = DefterdarColors.InkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${item.category} · ${if (isSahsi) "Şahsi" else "Ortak"}",
                                        style = DefterdarType.Caption,
                                        color = DefterdarColors.InkMuted
                                    )
                                }
                            }
                            Spacer(Modifier.width(DefterdarSpacing.Sm))
                            Text(
                                text = "−${formatMoney(item.totalPrice, privacyMode, currency)}",
                                style = DefterdarType.AmountBody,
                                color = DefterdarColors.Expense,
                                softWrap = false
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (!item.lockScope) {
                                TextButton(
                                    onClick = { onToggleScope(item.id) },
                                    modifier = Modifier.defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
                                ) {
                                    Text(if (isSahsi) "Ortak Yap" else "Şahsi Yap", style = DefterdarType.Caption, color = DefterdarColors.Accent)
                                }
                            }
                            TextButton(
                                onClick = { onEdit(item) },
                                modifier = Modifier.defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
                            ) {
                                Text("Düzenle", style = DefterdarType.Caption, fontWeight = FontWeight.SemiBold, color = DefterdarColors.Accent)
                            }
                            TextButton(
                                onClick = { onDelete(item) },
                                modifier = Modifier.defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
                            ) {
                                Text("Sil", style = DefterdarType.Caption, fontWeight = FontWeight.SemiBold, color = DefterdarColors.Danger)
                            }
                        }
                    }
                    if (idx < block.items.lastIndex) {
                        HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditExpenseBottomSheet(
    item: ExpenseItem,
    categories: List<String>,
    categoryUsage: Map<String, Int>,
    onDismiss: () -> Unit,
    onSave: (
        date: String,
        merchant: String,
        itemName: String,
        category: String,
        quantity: Double,
        totalPrice: Double,
        scope: String,
        paymentMethod: String,
        onFailed: () -> Unit
    ) -> Unit,
    onDelete: () -> Unit
) {
    var date by remember { mutableStateOf(item.date) }
    var merchant by remember { mutableStateOf(item.merchant) }
    var name by remember { mutableStateOf(item.itemName) }
    var category by remember { mutableStateOf(item.category) }
    var qtyStr by remember { mutableStateOf(plainNumber(item.quantity)) }
    var totalStr by remember { mutableStateOf(plainNumber(item.totalPrice)) }
    var expScope by remember { mutableStateOf(item.expenseScope) }
    var payment by remember { mutableStateOf(item.paymentMethod) }
    var validationError by remember { mutableStateOf("") }
    var isSaving by remember { mutableStateOf(false) }
    var showCategoryPicker by remember { mutableStateOf(false) }
    var showDatePicker by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = { if (!isSaving) onDismiss() },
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Harcama Kalemini Düzenle", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = DefterdarColors.InkPrimary)
                TextButton(onClick = onDelete, enabled = !isSaving) {
                    Text("Sil", color = DefterdarColors.Coral, fontWeight = FontWeight.Bold)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = date,
                    onValueChange = { date = it; validationError = "" },
                    label = { Text("Tarih") },
                    trailingIcon = {
                        IconButton(onClick = { showDatePicker = true }) {
                            Icon(painter = painterResource(id = R.drawable.ic_calendar), contentDescription = "Takvim", modifier = Modifier.size(18.dp))
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = merchant,
                    onValueChange = { merchant = it },
                    label = { Text("Mağaza") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                )
            }

            OutlinedTextField(
                value = name,
                onValueChange = { name = it; validationError = "" },
                label = { Text("Ürün / Açıklama") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            )

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = qtyStr,
                    onValueChange = { qtyStr = it; validationError = "" },
                    label = { Text("Adet") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(0.4f)
                )
                OutlinedTextField(
                    value = totalStr,
                    onValueChange = { totalStr = it; validationError = "" },
                    label = { Text("Toplam Tutar") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(0.6f)
                )
            }

            OutlinedButton(
                onClick = { showCategoryPicker = true },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Kategori: $category", fontWeight = FontWeight.SemiBold, color = DefterdarColors.InkPrimary)
            }

            if (!item.lockScope) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    FilterChip(
                        selected = expScope == "ortak",
                        onClick = { expScope = "ortak" },
                        label = { Text("Ortak Ev", fontWeight = FontWeight.SemiBold) },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = expScope == "sahsi",
                        onClick = { expScope = "sahsi" },
                        label = { Text("Şahsi", fontWeight = FontWeight.SemiBold) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                FilterChip(
                    selected = payment == "Kredi Kartı",
                    onClick = { payment = "Kredi Kartı" },
                    label = { Text("Kredi Kartı", fontWeight = FontWeight.SemiBold) },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = payment != "Kredi Kartı",
                    onClick = { payment = "Nakit / Banka Hesabı" },
                    label = { Text("Nakit / Banka", fontWeight = FontWeight.SemiBold) },
                    modifier = Modifier.weight(1f)
                )
            }

            if (validationError.isNotEmpty()) {
                Text(validationError, color = DefterdarColors.Coral, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }

            Button(
                onClick = {
                    val total = parseMoney(totalStr) ?: 0.0
                    val qty = parseQuantity(qtyStr) ?: 0.0
                    when {
                        !com.example.defterdar.ui.isValidIsoDate(date) -> validationError = "Tarih YYYY-AA-GG formatında olmalı."
                        name.isBlank() -> validationError = "Lütfen bir ürün/açıklama adı girin."
                        qty <= 0.0 -> validationError = "Adet sıfırdan büyük olmalı."
                        total == 0.0 -> validationError = "Geçerli bir tutar girin."
                        // Eksi tutar yalnız fiş indirim satırıdır; normal harcama yanlışlıkla eksiye çevrilmesin.
                        total < 0.0 && item.totalPrice >= 0.0 -> validationError = "Tutar sıfırdan büyük olmalı."
                        !isSaving -> {
                            isSaving = true
                            validationError = ""
                            onSave(date.trim(), merchant.trim(), name.trim(), category, qty, total, expScope, payment) {
                                isSaving = false
                                validationError = DefterdarApi.errorOr("Kaydedilemedi. Bağlantıyı kontrol edip yeniden deneyin.")
                            }
                        }
                    }
                },
                enabled = !isSaving,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.BrandNavyDark),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text(if (isSaving) "Kaydediliyor..." else "Değişiklikleri Kaydet", fontWeight = FontWeight.Bold)
            }
        }
    }

    if (showCategoryPicker) {
        com.example.defterdar.ui.components.CategoryPickerDialog(
            categories = categories,
            usage = categoryUsage,
            selected = category,
            onPick = { category = it; showCategoryPicker = false },
            onDismiss = { showCategoryPicker = false }
        )
    }

    if (showDatePicker) {
        val datePickerState = rememberDatePickerState()
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    datePickerState.selectedDateMillis?.let { millis ->
                        date = SimpleDateFormat("yyyy-MM-dd", Locale.US)
                            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
                            .format(Date(millis))
                    }
                    showDatePicker = false
                }) { Text("Seç", fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { showDatePicker = false }) { Text("İptal") } }
        ) {
            DatePicker(state = datePickerState)
        }
    }
}

@Composable
private fun ReceiptPhotoDialog(
    filename: String,
    onDismiss: () -> Unit
) {
    var bitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var errorText by remember { mutableStateOf("") }

    LaunchedEffect(filename) {
        isLoading = true
        errorText = ""
        val res = DefterdarApi.fetchReceiptPhotoBytes(filename)
        isLoading = false
        res.onSuccess { bytes ->
            val bmp = decodeSampledBitmap(bytes, maxDim = 1600)
            if (bmp != null) bitmap = bmp else errorText = "Görsel çözümlenemedi."
        }.onFailure {
            errorText = it.message ?: "Fotoğraf yüklenemedi."
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = DefterdarColors.SurfaceCard,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Orijinal Fiş Fotoğrafı", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    IconButton(onClick = onDismiss) {
                        Icon(painter = painterResource(id = R.drawable.ic_close), contentDescription = "Kapat")
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 240.dp, max = 460.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(DefterdarColors.SurfaceSubtle),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        isLoading -> CircularProgressIndicator(color = DefterdarColors.BrandNavy)
                        errorText.isNotEmpty() -> Text(errorText, color = DefterdarColors.Coral, fontSize = 13.sp)
                        bitmap != null -> Image(
                            bitmap = bitmap!!.asImageBitmap(),
                            contentDescription = "Fiş",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }
    }
}

private fun decodeSampledBitmap(bytes: ByteArray, maxDim: Int): android.graphics.Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sampleSize = 1
    val largest = maxOf(bounds.outWidth, bounds.outHeight)
    while (largest / sampleSize > maxDim) {
        sampleSize *= 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
}

