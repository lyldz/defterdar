package com.example.defterdar.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import com.example.defterdar.ui.components.DefterdarCard
import com.example.defterdar.ui.components.StatusPill
import com.example.defterdar.ui.formatMoney
import com.example.defterdar.ui.motion.SwipeableTransactionRow
import com.example.defterdar.ui.parseHexColor
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.DefterdarCorners
import com.example.defterdar.ui.theme.DefterdarSpacing
import com.example.defterdar.ui.theme.DefterdarSurface
import com.example.defterdar.ui.theme.DefterdarType
import com.example.defterdar.ui.theme.moneyStyle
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

    var searchQuery by remember { mutableStateOf("") }
    var selectedGroupId by remember { mutableStateOf<String?>(null) }
    var scopeFilter by remember(initialScopeFilter) { mutableStateOf(initialScopeFilter) }
    var onlyWithPhoto by remember { mutableStateOf(false) }
    var expandedReceipts by remember { mutableStateOf<Set<String>>(emptySet()) }

    var editingItem by remember { mutableStateOf<ExpenseItem?>(null) }
    var pendingDeleteItem by remember { mutableStateOf<ExpenseItem?>(null) }
    var viewingPhotoFilename by remember { mutableStateOf<String?>(null) }

    val filtered = remember(snapshot.expenses, searchQuery, selectedGroupId, scopeFilter, onlyWithPhoto) {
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DefterdarColors.CanvasBg)
    ) {
        // Arama ve Sade Filtre Alanı
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(DefterdarColors.SurfaceCard)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Ürün, market veya kategori ara...", fontSize = 13.sp, color = DefterdarColors.InkMuted) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_search),
                        contentDescription = null,
                        tint = DefterdarColors.InkMuted,
                        modifier = Modifier.size(18.dp)
                    )
                },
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
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = DefterdarColors.SurfaceSubtle,
                    unfocusedContainerColor = DefterdarColors.SurfaceSubtle,
                    focusedBorderColor = DefterdarColors.BrandNavy,
                    unfocusedBorderColor = Color.Transparent
                ),
                modifier = Modifier.fillMaxWidth()
            )

            // Kapsam + Kategori filtre satırı
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val scopes = listOf("" to "Tümü (${filtered.size})", "ortak" to "Ortak Ev", "sahsi" to "Şahsi")
                items(scopes) { (key, label) ->
                    val isSel = scopeFilter == key
                    FilterChip(
                        selected = isSel,
                        onClick = { scopeFilter = key },
                        label = {
                            Text(
                                text = label,
                                fontSize = 12.sp,
                                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = DefterdarColors.BrandNavyDark,
                            selectedLabelColor = Color.White
                        )
                    )
                }

                item {
                    FilterChip(
                        selected = onlyWithPhoto,
                        onClick = { onlyWithPhoto = !onlyWithPhoto },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_photo),
                                contentDescription = null,
                                tint = if (onlyWithPhoto) Color.White else DefterdarColors.BrandNavy,
                                modifier = Modifier.size(15.dp)
                            )
                        },
                        label = {
                            Text(
                                text = "Fotoğraflı Fişler",
                                fontSize = 12.sp,
                                fontWeight = if (onlyWithPhoto) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = DefterdarColors.BrandNavy,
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
                                fontSize = 12.sp,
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
        HorizontalDivider(color = DefterdarColors.BorderHairline)

        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize()
        ) {
            if (blocks.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = if (searchQuery.isNotBlank() || scopeFilter.isNotEmpty() || selectedGroupId != null)
                                "Filtreye uyan harcama bulunamadı"
                            else
                                "Henüz harcama kaydı yok",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = DefterdarColors.InkPrimary
                        )
                        Text(
                            text = "Kamerayla fiş çekebilir veya el ile hızlıca yeni harcama ekleyebilirsiniz.",
                            fontSize = 13.sp,
                            color = DefterdarColors.InkSecondary
                        )
                        Spacer(Modifier.height(4.dp))
                        Button(
                            onClick = onGoEntry,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.BrandNavyDark)
                        ) {
                            Text("Yeni Harcama Ekle", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = DefterdarSpacing.Lg, vertical = DefterdarSpacing.Sm),
                    modifier = Modifier.fillMaxSize()
                ) {
                    itemsIndexed(blocks, key = { _, b -> b.key }) { blockIdx, block ->
                        if (block.isReceiptGroup) {
                            val isExpanded = expandedReceipts.contains(block.key)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        expandedReceipts = if (isExpanded) expandedReceipts - block.key else expandedReceipts + block.key
                                    }
                                    .padding(vertical = DefterdarSpacing.Md)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = block.merchant,
                                            style = DefterdarType.BodyStrong,
                                            color = DefterdarColors.InkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = "${block.date} • ${block.items.size} kalem • ${block.paymentMethod}",
                                            style = DefterdarType.Caption,
                                            color = DefterdarColors.InkSecondary
                                        )
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(
                                            text = formatMoney(block.total, privacyMode, cur),
                                            style = DefterdarType.AmountBody,
                                            color = DefterdarColors.Expense
                                        )
                                        Text(
                                            text = if (isExpanded) "Gizle ▴" else "Kalemleri Gör ▾",
                                            style = DefterdarType.Caption,
                                            fontWeight = FontWeight.SemiBold,
                                            color = DefterdarColors.Accent
                                        )
                                    }
                                }

                                if (block.photoFilename.isNotBlank()) {
                                    Spacer(Modifier.height(DefterdarSpacing.Sm))
                                    OutlinedButton(
                                        onClick = { viewingPhotoFilename = block.photoFilename },
                                        shape = DefterdarCorners.CardShape,
                                        modifier = Modifier.defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
                                    ) {
                                        Icon(
                                            painter = painterResource(id = R.drawable.ic_photo),
                                            contentDescription = null,
                                            tint = DefterdarColors.Accent,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(DefterdarSpacing.Sm))
                                        Text("Fiş Fotoğrafını Gör", style = DefterdarType.Caption, fontWeight = FontWeight.SemiBold)
                                    }
                                }

                                AnimatedVisibility(visible = isExpanded) {
                                    Column(
                                        modifier = Modifier.padding(top = DefterdarSpacing.Md, start = DefterdarSpacing.Md),
                                        verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)
                                    ) {
                                        HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
                                        block.items.forEachIndexed { idx, item ->
                                            SwipeableTransactionRow(
                                                onEdit = { editingItem = item },
                                                onDelete = { requestDelete(item) }
                                            ) {
                                                ExpenseItemRow(
                                                    item = item,
                                                    currency = cur,
                                                    privacyMode = privacyMode,
                                                    onEdit = { editingItem = item },
                                                    onToggleScope = { onToggleScope(item.id) },
                                                    onDelete = { requestDelete(item) }
                                                )
                                            }
                                            if (idx < block.items.lastIndex) {
                                                HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            val item = block.items.first()
                            SwipeableTransactionRow(
                                onEdit = { editingItem = item },
                                onDelete = { requestDelete(item) }
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { editingItem = item }
                                        .padding(vertical = DefterdarSpacing.Sm)
                                ) {
                                    ExpenseItemRow(
                                        item = item,
                                        currency = cur,
                                        privacyMode = privacyMode,
                                        onEdit = { editingItem = item },
                                        onToggleScope = { onToggleScope(item.id) },
                                        onDelete = { requestDelete(item) },
                                        onViewPhoto = if (item.receiptPhotoFilename.isNotBlank()) {
                                            { viewingPhotoFilename = item.receiptPhotoFilename }
                                        } else null
                                    )
                                }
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
            categories = snapshot.expenseCategories.ifEmpty { listOf("Market", "Fırın & Unlu Mamul", "Yeme & İçme", "Diğer") },
            categoryUsage = snapshot.categoryUsage,
            onDismiss = { editingItem = null },
            onSave = { date, merchant, name, cat, qty, total, expScope, payment ->
                scope.launch {
                    val ok = onUpdateExpense(item.id, date, merchant, name, cat, qty, total, expScope, payment)
                    if (ok) editingItem = null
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
private fun ExpenseItemRow(
    item: ExpenseItem,
    currency: String,
    privacyMode: Boolean,
    onEdit: () -> Unit,
    onToggleScope: () -> Unit,
    onDelete: () -> Unit,
    onViewPhoto: (() -> Unit)? = null
) {
    val isSahsi = item.expenseScope == "sahsi"
    val grpColor = parseHexColor(item.groupColor)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onEdit() },
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(grpColor)
                    )
                    Text(
                        text = item.itemName,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = DefterdarColors.InkPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${item.date} • ${item.merchant.ifBlank { item.merchantTag }} • ${item.category}",
                    fontSize = 12.sp,
                    color = DefterdarColors.InkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = formatMoney(item.totalPrice, privacyMode, currency),
                style = moneyStyle(15, FontWeight.ExtraBold),
                color = DefterdarColors.InkPrimary
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = { if (!item.lockScope) onToggleScope() },
                    enabled = !item.lockScope,
                    shape = RoundedCornerShape(999.dp),
                    color = if (isSahsi) DefterdarColors.AccentSoft else DefterdarColors.SurfaceSubtle,
                    border = BorderStroke(
                        DefterdarSurface.DividerThickness,
                        if (isSahsi) DefterdarColors.AccentBorder else DefterdarColors.Divider
                    )
                ) {
                    Text(
                        text = when {
                            item.lockScope && isSahsi -> "Sabit Şahsi"
                            item.lockScope -> "Sabit Ortak"
                            isSahsi -> "Şahsi ⇄"
                            else -> "Ortak Ev ⇄"
                        },
                        style = DefterdarType.Caption,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isSahsi) DefterdarColors.Accent else DefterdarColors.InkSecondary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }

                if (onViewPhoto != null) {
                    Surface(
                        onClick = onViewPhoto,
                        shape = RoundedCornerShape(999.dp),
                        color = DefterdarColors.BrandNavySoft
                    ) {
                        Text(
                            text = "Fişi Gör",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = DefterdarColors.BrandNavy,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                IconButton(
                    onClick = onEdit,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_edit),
                        contentDescription = "Düzenle",
                        tint = DefterdarColors.InkSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_trash),
                        contentDescription = "Sil",
                        tint = DefterdarColors.Coral,
                        modifier = Modifier.size(18.dp)
                    )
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
        paymentMethod: String
    ) -> Unit,
    onDelete: () -> Unit
) {
    var date by remember { mutableStateOf(item.date) }
    var merchant by remember { mutableStateOf(item.merchant) }
    var name by remember { mutableStateOf(item.itemName) }
    var category by remember { mutableStateOf(item.category) }
    var qtyStr by remember { mutableStateOf(item.quantity.toString()) }
    var totalStr by remember { mutableStateOf(item.totalPrice.toString()) }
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
                    val total = totalStr.replace(",", ".").toDoubleOrNull() ?: 0.0
                    val qty = qtyStr.replace(",", ".").toDoubleOrNull() ?: 0.0
                    when {
                        !com.example.defterdar.ui.isValidIsoDate(date) -> validationError = "Tarih YYYY-AA-GG formatında olmalı."
                        name.isBlank() -> validationError = "Lütfen bir ürün/açıklama adı girin."
                        qty <= 0.0 -> validationError = "Adet sıfırdan büyük olmalı."
                        total <= 0.0 -> validationError = "Tutar sıfırdan büyük olmalı."
                        !isSaving -> {
                            isSaving = true
                            onSave(date.trim(), merchant.trim(), name.trim(), category, qty, total, expScope, payment)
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
                        date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(millis))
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

