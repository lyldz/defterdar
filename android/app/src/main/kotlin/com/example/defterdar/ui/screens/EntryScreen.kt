package com.example.defterdar.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.example.defterdar.R
import com.example.defterdar.data.DefterdarApi
import com.example.defterdar.data.ExpenseAddResult
import com.example.defterdar.data.LedgerSnapshot
import com.example.defterdar.data.ParsedReceiptResult
import com.example.defterdar.ui.components.CategoryPickerDialog
import com.example.defterdar.ui.components.DateField
import com.example.defterdar.ui.components.DefterdarCard
import com.example.defterdar.ui.currentMonthIso
import com.example.defterdar.ui.formatMoney
import com.example.defterdar.ui.isValidIsoDate
import com.example.defterdar.ui.sanitizeReceiptDate
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.moneyStyle
import com.example.defterdar.ui.todayIso
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EntryScreen(
    snapshot: LedgerSnapshot,
    initialMode: Int = 0,
    onSaved: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cur = snapshot.settings.currency

    var mode by remember(initialMode) { mutableIntStateOf(initialMode.coerceIn(0, 4)) }
    var showHub by remember(initialMode) { mutableStateOf(initialMode == 0) }
    var isSaving by remember { mutableStateOf(false) }

    // OCR state
    var parsedResult by remember { mutableStateOf<ParsedReceiptResult?>(null) }
    var parsedItems by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var parsedMerchant by remember { mutableStateOf("") }
    var parsedDate by remember { mutableStateOf(todayIso()) }
    var parsedPayment by remember(snapshot.settings.defaultPaymentMethod) {
        mutableStateOf(snapshot.settings.defaultPaymentMethod)
    }
    var isParsing by remember { mutableStateOf(false) }
    var parseError by remember { mutableStateOf("") }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    var previewVersion by remember { mutableIntStateOf(0) }
    var editingOcrIdx by remember { mutableStateOf<Int?>(null) }
    var showAddOcrDialog by remember { mutableStateOf(false) }

    fun getFileNameFromUri(uri: Uri): String {
        var name = "android_upload.jpg"
        try {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) {
                    name = cursor.getString(idx) ?: name
                }
            }
        } catch (_: Exception) {}
        return name
    }

    fun uploadBytes(bytes: ByteArray, filename: String) {
        scope.launch {
            isParsing = true
            parseError = ""
            val res = DefterdarApi.uploadReceiptFile(bytes, filename)
            isParsing = false
            res.onSuccess { pr ->
                parsedResult = pr
                parsedItems = pr.items
                parsedMerchant = pr.merchant
                parsedDate = sanitizeReceiptDate(pr.date, todayIso())
                if (pr.items.isEmpty()) {
                    parseError = "Fişten otomatik ürün satırı ayıklanamadı. Manuel sekmesinden ekleyebilirsiniz."
                }
            }.onFailure { err ->
                parseError = err.message ?: "Fiş okunamadı."
            }
        }
    }

    val takePictureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val uri = pendingCameraUri
        if (success && uri != null) {
            try {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes != null && bytes.isNotEmpty()) {
                    uploadBytes(bytes, "kamera_fisi_${System.currentTimeMillis()}.jpg")
                } else {
                    parseError = "Fotoğraf okunamadı."
                }
            } catch (e: Exception) {
                parseError = "Kamera dosyası okunamadı: ${e.message}"
            }
        }
    }

    fun launchRealCamera() {
        try {
            val file = java.io.File(context.cacheDir, "defterdar_cam_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            pendingCameraUri = uri
            takePictureLauncher.launch(uri)
        } catch (e: Exception) {
            parseError = "Kamera açılamadı: ${e.message}"
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchRealCamera()
        else Toast.makeText(context, "Kamera izni verilmedi.", Toast.LENGTH_SHORT).show()
    }

    fun openCameraWithPermissionCheck() {
        try {
            val perm = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA)
            if (perm == PackageManager.PERMISSION_GRANTED) launchRealCamera()
            else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        } catch (e: Exception) {
            parseError = "Kamera açılamadı: ${e.message}"
        }
    }

    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            try {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes != null && bytes.isNotEmpty()) {
                    uploadBytes(bytes, getFileNameFromUri(uri))
                } else {
                    parseError = "Seçilen dosya boş."
                }
            } catch (e: Exception) {
                parseError = "Dosya okunamadı: ${e.message}"
            }
        }
    }

    val modes = listOf("Fiş / PDF", "Harcama", "Fatura & Aidat", "Maaş & Gelir", "Elden Borç & Kart")

    if (showHub) {
        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            item {
                Text("Hızlı Ekle", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = DefterdarColors.InkPrimary)
                Spacer(Modifier.height(2.dp))
                Text("Eklemek istediğiniz işlem türünü seçin", fontSize = 13.sp, color = DefterdarColors.InkSecondary)
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    QuickEntryTile(
                        title = "Fiş / PDF Tara",
                        subtitle = "Kamera & OCR ile kalem kalem",
                        iconRes = R.drawable.ic_camera,
                        bgColor = DefterdarColors.EmeraldSoft,
                        accentColor = DefterdarColors.EmeraldDark,
                        modifier = Modifier.weight(1f)
                    ) { mode = 0; showHub = false }
                    QuickEntryTile(
                        title = "Hızlı Harcama",
                        subtitle = "Market, nakit, kart, +1 poşet",
                        iconRes = R.drawable.ic_cat_market,
                        bgColor = DefterdarColors.BrandNavySoft,
                        accentColor = DefterdarColors.BrandNavy,
                        modifier = Modifier.weight(1f)
                    ) { mode = 1; showHub = false }
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    QuickEntryTile(
                        title = "Fatura & Aidat",
                        subtitle = "Elektrik, su, doğalgaz, aidat",
                        iconRes = R.drawable.ic_cat_bill,
                        bgColor = DefterdarColors.GoldSoft,
                        accentColor = DefterdarColors.GoldDark,
                        modifier = Modifier.weight(1f)
                    ) { mode = 2; showHub = false }
                    QuickEntryTile(
                        title = "Maaş & Gelir",
                        subtitle = "Maaş, ek gelir, banka kesintisi",
                        iconRes = R.drawable.ic_cat_income,
                        bgColor = DefterdarColors.IndigoSoft,
                        accentColor = DefterdarColors.IndigoDark,
                        modifier = Modifier.weight(1f)
                    ) { mode = 3; showHub = false }
                }
            }
            item {
                DefterdarCard(
                    containerColor = DefterdarColors.GoldSoft,
                    borderColor = DefterdarColors.GoldBorder,
                    onClick = { mode = 4; showHub = false }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = DefterdarColors.SurfaceCard,
                            modifier = Modifier.size(42.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_cat_gold),
                                    contentDescription = null,
                                    tint = DefterdarColors.GoldDark,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Elden / Altın Borcu & Kredi Kartı", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, color = DefterdarColors.GoldDark)
                            Text("TL, altın, döviz elden borç veya kart ekstresi ekle", fontSize = 12.sp, color = DefterdarColors.InkSecondary)
                        }
                        Icon(
                            painter = painterResource(id = R.drawable.ic_chevron_right),
                            contentDescription = null,
                            tint = DefterdarColors.GoldDark,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
        return
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        // Geri + Mod seçici
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(
                    onClick = { showHub = true },
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                ) {
                    Text("← Hızlı Ekle Kartları", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = DefterdarColors.BrandNavy)
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(modes.indices.toList()) { idx ->
                    val sel = mode == idx
                    FilterChip(
                        selected = sel,
                        onClick = { mode = idx },
                        label = {
                            Text(
                                text = modes[idx],
                                fontSize = 12.sp,
                                fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = DefterdarColors.BrandNavyDark,
                            selectedLabelColor = Color.White
                        )
                    )
                }
            }
        }

        when (mode) {
            0 -> {
                item {
                    DefterdarCard {
                        Text("Fiş / Slip Fotoğrafı veya PDF Tara", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = DefterdarColors.InkPrimary)
                        Spacer(Modifier.height(4.dp))
                        Text("Fişi çektiğiniz anda otomatik kırpar ve kalemleri listeler.", fontSize = 12.sp, color = DefterdarColors.InkSecondary)
                        Spacer(Modifier.height(14.dp))

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = { openCameraWithPermissionCheck() },
                                colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.BrandNavyDark),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) {
                                Icon(painter = painterResource(id = R.drawable.ic_camera), contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Kamera", fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = {
                                    try {
                                        parseError = ""
                                        fileLauncher.launch("*/*")
                                    } catch (e: Exception) {
                                        parseError = "Galeri / dosya seçici açılamadı: ${e.message}"
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) {
                                Text("Galeri / PDF", fontWeight = FontWeight.SemiBold, color = DefterdarColors.InkPrimary)
                            }
                        }

                        if (isParsing) {
                            Spacer(Modifier.height(12.dp))
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = DefterdarColors.BrandNavy)
                            Spacer(Modifier.height(4.dp))
                            Text("Fiş okunuyor, lütfen bekleyin...", fontSize = 12.sp, color = DefterdarColors.InkSecondary)
                        }
                        if (parseError.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            Text(parseError, fontSize = 12.sp, color = DefterdarColors.Coral, fontWeight = FontWeight.SemiBold)
                        }

                        if (parsedResult != null && parsedItems.isNotEmpty()) {
                            Spacer(Modifier.height(14.dp))
                            HorizontalDivider(color = DefterdarColors.BorderHairline)
                            Spacer(Modifier.height(12.dp))

                            OutlinedTextField(
                                value = parsedMerchant,
                                onValueChange = { parsedMerchant = it; parseError = "" },
                                label = { Text("Mağaza") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(8.dp))
                            DateField(
                                value = parsedDate,
                                onValueChange = { parsedDate = it; parseError = "" },
                                label = "Tarih",
                                showQuickChips = true
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = parsedPayment == "Kredi Kartı",
                                    onClick = { parsedPayment = "Kredi Kartı" },
                                    label = { Text("Kredi Kartı") }
                                )
                                FilterChip(
                                    selected = parsedPayment != "Kredi Kartı",
                                    onClick = { parsedPayment = "Nakit / Banka Hesabı" },
                                    label = { Text("Nakit / Banka") }
                                )
                            }
                            Spacer(Modifier.height(8.dp))

                            key(previewVersion) {
                                parsedItems.forEachIndexed { idx, obj ->
                                    val sc = obj.optString("expense_scope", snapshot.settings.defaultExpenseScope)
                                    val isSahsi = sc == "sahsi"
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = obj.optString("item_name"),
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.weight(1f)
                                        )
                                        TextButton(
                                            onClick = {
                                                obj.put("expense_scope", if (isSahsi) "ortak" else "sahsi")
                                                previewVersion++
                                            },
                                            contentPadding = PaddingValues(horizontal = 6.dp)
                                        ) {
                                            Text(
                                                text = if (isSahsi) "Şahsi" else "Ortak",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (isSahsi) DefterdarColors.Indigo else DefterdarColors.Emerald
                                            )
                                        }
                                        Text(
                                            text = formatMoney(obj.optDouble("total_price", 0.0), false, cur),
                                            style = moneyStyle(13, FontWeight.Bold)
                                        )
                                        IconButton(
                                            onClick = { editingOcrIdx = idx },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                painter = painterResource(id = R.drawable.ic_edit),
                                                contentDescription = "Satırı Düzenle",
                                                tint = DefterdarColors.InkSecondary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                parsedItems = parsedItems.toMutableList().also { it.removeAt(idx) }
                                                previewVersion++
                                            },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                painter = painterResource(id = R.drawable.ic_trash),
                                                contentDescription = "Satırı Sil",
                                                tint = DefterdarColors.Coral,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                    HorizontalDivider(color = DefterdarColors.SurfaceSubtle)
                                }
                            }

                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { showAddOcrDialog = true },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("+ Eksik Satır Ekle", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }

                            key(previewVersion) {
                                val liveTotal = parsedItems.sumOf { it.optDouble("total_price", 0.0) }
                                val declared = parsedResult?.declaredTotal ?: 0.0
                                Spacer(Modifier.height(10.dp))
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = DefterdarColors.SurfaceSubtle,
                                    border = BorderStroke(1.dp, DefterdarColors.BorderHairline),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "Okunan Kalem Toplamı",
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = DefterdarColors.InkSecondary
                                            )
                                            Text(
                                                text = formatMoney(liveTotal, false, cur),
                                                style = moneyStyle(14, FontWeight.ExtraBold)
                                            )
                                        }
                                        if (declared > 0.0) {
                                            Text(
                                                text = "Fiş Alt Toplamı: ${formatMoney(declared, false, cur)}",
                                                fontSize = 11.sp,
                                                color = DefterdarColors.InkSecondary
                                            )
                                        }
                                    }
                                }
                                if (declared > 0.0 && abs(liveTotal - declared) > 1.0) {
                                    Spacer(Modifier.height(8.dp))
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = DefterdarColors.GoldSoft,
                                        border = BorderStroke(1.dp, DefterdarColors.GoldBorder),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = "Uyarı: Fiş alt toplamı (${formatMoney(declared, false, cur)}) ile kalem toplamı (${formatMoney(liveTotal, false, cur)}) uyuşmuyor. Kaydetmeden önce satırları kontrol edin veya eksik satır ekleyin.",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = DefterdarColors.GoldDark,
                                            modifier = Modifier.padding(10.dp)
                                        )
                                    }
                                }
                            }

                            Spacer(Modifier.height(10.dp))
                            Button(
                                onClick = {
                                    if (isSaving || parsedItems.isEmpty()) return@Button
                                    val cleanDate = parsedDate.trim().ifBlank { todayIso() }
                                    if (!isValidIsoDate(cleanDate)) {
                                        parseError = "Geçerli bir tarih seçin (YYYY-AA-GG, örn. ${todayIso()})."
                                        return@Button
                                    }
                                    scope.launch {
                                        isSaving = true
                                        parseError = ""
                                        val res = DefterdarApi.saveBulkReceipt(
                                            date = cleanDate,
                                            merchant = parsedMerchant.trim().ifBlank { "Market" },
                                            items = parsedItems,
                                            paymentMethod = parsedPayment,
                                            imageFilename = parsedResult?.imageFilename.orEmpty()
                                        )
                                        isSaving = false
                                        res.onSuccess {
                                            parsedResult = null
                                            parsedItems = emptyList()
                                            onSaved("Fiş kalemleri kaydedildi.")
                                        }.onFailure { err ->
                                            parseError = err.message ?: "Fiş kaydedilemedi."
                                        }
                                    }
                                },
                                enabled = !isSaving,
                                colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Emerald),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth().height(48.dp)
                            ) {
                                Text(if (isSaving) "Kaydediliyor..." else "Tüm Kalemleri Kaydet (${parsedItems.size})", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            1 -> {
                item {
                    ManualExpenseFormCard(
                        snapshot = snapshot,
                        isSaving = isSaving,
                        setSaving = { isSaving = it },
                        onSaved = onSaved
                    )
                }
            }

            2 -> {
                item {
                    BillAndAidatFormCard(
                        snapshot = snapshot,
                        isSaving = isSaving,
                        setSaving = { isSaving = it },
                        onSaved = onSaved
                    )
                }
            }

            3 -> {
                item {
                    IncomeAndDeductionFormCard(
                        snapshot = snapshot,
                        isSaving = isSaving,
                        setSaving = { isSaving = it },
                        onSaved = onSaved
                    )
                }
            }

            else -> {
                item {
                    DebtAndCardFormCard(
                        snapshot = snapshot,
                        isSaving = isSaving,
                        setSaving = { isSaving = it },
                        onSaved = onSaved
                    )
                }
            }
        }
    }

    // OCR Satır Düzenleme / Yeni Satır Ekleme Penceresi
    val editIdx = editingOcrIdx
    if (editIdx != null && editIdx in parsedItems.indices) {
        val target = parsedItems[editIdx]
        var nameDraft by remember(editIdx, previewVersion) { mutableStateOf(target.optString("item_name", "")) }
        var priceDraft by remember(editIdx, previewVersion) { mutableStateOf(target.optDouble("total_price", 0.0).toString()) }
        AlertDialog(
            onDismissRequest = { editingOcrIdx = null },
            containerColor = DefterdarColors.SurfaceCard,
            title = { Text("Fiş Satırını Düzenle", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = nameDraft,
                        onValueChange = { nameDraft = it },
                        label = { Text("Ürün Adı") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = priceDraft,
                        onValueChange = { priceDraft = it },
                        label = { Text("Tutar ($cur) — indirim için eksi") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val p = priceDraft.trim().replace(",", ".").toDoubleOrNull()
                        if (nameDraft.isNotBlank() && p != null) {
                            target.put("item_name", nameDraft.trim())
                            target.put("total_price", p)
                            target.put("unit_price", p)
                            previewVersion++
                            editingOcrIdx = null
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.BrandNavyDark),
                    shape = RoundedCornerShape(10.dp)
                ) { Text("Güncelle", fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { editingOcrIdx = null }) { Text("İptal") } }
        )
    }

    if (showAddOcrDialog) {
        var newName by remember { mutableStateOf("") }
        var newPrice by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddOcrDialog = false },
            containerColor = DefterdarColors.SurfaceCard,
            title = { Text("Fişe Satır Ekle", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("Ürün Adı") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = newPrice,
                        onValueChange = { newPrice = it },
                        label = { Text("Tutar ($cur)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val p = newPrice.trim().replace(",", ".").toDoubleOrNull()
                        if (newName.isNotBlank() && p != null && p != 0.0) {
                            val obj = JSONObject()
                                .put("date", sanitizeReceiptDate(parsedDate, todayIso()))
                                .put("merchant", parsedMerchant.trim().ifBlank { "Market" })
                                .put("item_name", newName.trim())
                                .put("category", "Market & Gıda")
                                .put("quantity", 1)
                                .put("unit_price", p)
                                .put("total_price", p)
                                .put("expense_scope", snapshot.settings.defaultExpenseScope)
                                .put("is_bag", newName.lowercase(Locale.forLanguageTag("tr-TR")).contains("poşet"))
                            parsedItems = parsedItems + obj
                            previewVersion++
                            showAddOcrDialog = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Emerald),
                    shape = RoundedCornerShape(10.dp)
                ) { Text("Ekle", fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { showAddOcrDialog = false }) { Text("İptal") } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ManualExpenseFormCard(
    snapshot: LedgerSnapshot,
    isSaving: Boolean,
    setSaving: (Boolean) -> Unit,
    onSaved: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var dateStr by remember { mutableStateOf(todayIso()) }
    var merchant by remember { mutableStateOf("") }
    var itemName by remember { mutableStateOf("") }
    var amountStr by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("Market") }
    var isSahsi by remember(snapshot.settings.defaultExpenseScope) {
        mutableStateOf(snapshot.settings.defaultExpenseScope == "sahsi")
    }
    var isNakit by remember(snapshot.settings.defaultPaymentMethod) {
        mutableStateOf(snapshot.settings.defaultPaymentMethod != "Kredi Kartı")
    }
    var isTasOcagi by remember { mutableStateOf(false) }
    var repeatEveryCycle by remember { mutableStateOf(false) }
    var cardId by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf("") }
    var showCategoryDialog by remember { mutableStateOf(false) }
    var pendingDuplicateConfirm by remember { mutableStateOf(false) }

    fun performSaveExpense(cleanDate: String, amt: Double) {
        scope.launch {
            setSaving(true)
            errorMsg = ""
            val requestId = java.util.UUID.randomUUID().toString()
            val result = DefterdarApi.addExpenseWithResult(
                date = cleanDate,
                merchant = merchant.ifBlank { "Genel" },
                itemName = itemName.trim(),
                category = if (isTasOcagi) "Taş Ocağı Yemek Parası" else selectedCategory,
                amount = amt,
                scope = if (isSahsi) "sahsi" else "ortak",
                paymentMethod = if (isNakit) "Nakit / Banka Hesabı" else "Kredi Kartı",
                isTasOcagi = isTasOcagi,
                cardId = if (isNakit) "" else cardId,
                clientRequestId = requestId
            )
            when (result) {
                ExpenseAddResult.Saved -> {
                    var message = "Harcama kaydedildi."
                    if (repeatEveryCycle) {
                        val recurringSaved = DefterdarApi.createRecurring(
                            "expense", itemName.trim(), amt,
                            if (isTasOcagi) "Taş Ocağı Yemek Parası" else selectedCategory,
                            merchant.ifBlank { "Genel" },
                            if (isNakit) "Nakit / Banka Hesabı" else "Kredi Kartı",
                            if (isSahsi) "sahsi" else "ortak",
                            if (isNakit) "" else cardId,
                            markAppliedDate = cleanDate
                        )
                        repeatEveryCycle = false
                        if (!recurringSaved) {
                            message = "Harcama kaydedildi; ancak tekrar kuralı kaydedilemedi."
                        }
                    }
                    setSaving(false)
                    itemName = ""
                    amountStr = ""
                    onSaved(message)
                }
                is ExpenseAddResult.Retryable -> {
                    com.example.defterdar.data.OfflineOutbox.enqueue(
                        context = context,
                        requestId = requestId,
                        date = cleanDate,
                        merchant = merchant.ifBlank { "Genel" },
                        itemName = itemName.trim(),
                        category = if (isTasOcagi) "Taş Ocağı Yemek Parası" else selectedCategory,
                        amount = amt,
                        scope = if (isSahsi) "sahsi" else "ortak",
                        paymentMethod = if (isNakit) "Nakit / Banka Hesabı" else "Kredi Kartı",
                        isTasOcagi = isTasOcagi,
                        cardId = if (isNakit) "" else cardId
                    )
                    setSaving(false)
                    itemName = ""
                    amountStr = ""
                    onSaved("Sunucuya ulaşılamadı; harcama çevrimdışı kuyruğa alındı.")
                }
                is ExpenseAddResult.Rejected -> {
                    setSaving(false)
                    errorMsg = result.message
                }
            }
        }
    }

    if (pendingDuplicateConfirm) {
        val amt = amountStr.replace(",", ".").toDoubleOrNull() ?: 0.0
        val cleanDate = dateStr.ifBlank { todayIso() }.trim()
        AlertDialog(
            onDismissRequest = { pendingDuplicateConfirm = false },
            containerColor = DefterdarColors.SurfaceCard,
            title = { Text("Benzer Harcama Zaten Var", fontWeight = FontWeight.Bold) },
            text = { Text("$cleanDate tarihinde aynı tutarda (${formatMoney(amt, false, snapshot.settings.currency)}) benzer bir kayıt bulunuyor. Yine de kaydetmek ister misiniz?") },
            confirmButton = {
                Button(
                    onClick = {
                        pendingDuplicateConfirm = false
                        performSaveExpense(cleanDate, amt)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.BrandNavyDark),
                    shape = RoundedCornerShape(10.dp)
                ) { Text("Yine de Kaydet", fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { pendingDuplicateConfirm = false }) { Text("İptal") } }
        )
    }

    DefterdarCard {
        Text("Manuel Harcama Ekle", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = DefterdarColors.InkPrimary)
        Spacer(Modifier.height(10.dp))

        DateField(value = dateStr, onValueChange = { dateStr = it }, label = "Tarih (YYYY-AA-GG)")
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = merchant,
            onValueChange = { merchant = it },
            label = { Text("Market / İşyeri (Örn: BİM, Fırın)") },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        )
        // Hızlı giriş: en sık kullanılan 6 işyeri tek dokunuşla
        val recentMerchants = remember(snapshot.expenses) {
            snapshot.expenses.map { it.merchant }.filter { it.isNotBlank() && it != "Genel" }
                .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(6).map { it.key }
        }
        if (recentMerchants.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            ChoiceChips(recentMerchants, merchant) { merchant = it }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = itemName,
            onValueChange = { itemName = it; errorMsg = "" },
            label = { Text("Ürün / Açıklama *") },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = amountStr,
            onValueChange = { amountStr = it; errorMsg = "" },
            label = { Text("Tutar *") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(10.dp))

        OutlinedButton(
            onClick = { showCategoryDialog = true },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Kategori: $selectedCategory", fontWeight = FontWeight.SemiBold, color = DefterdarColors.InkPrimary)
        }
        Spacer(Modifier.height(8.dp))

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TogglePillButton("Ortak Ev", !isSahsi, DefterdarColors.Emerald, Modifier.weight(1f)) { isSahsi = false }
            TogglePillButton("Şahsi", isSahsi, DefterdarColors.Indigo, Modifier.weight(1f)) { isSahsi = true }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TogglePillButton("Kredi Kartı", !isNakit, DefterdarColors.BrandNavy, Modifier.weight(1f)) { isNakit = false }
            TogglePillButton("Nakit / Banka", isNakit, DefterdarColors.EmeraldDark, Modifier.weight(1f)) { isNakit = true }
        }
        // Kart seçimi: harcama kartın dönem harcamasına yazılır
        if (!isNakit && snapshot.creditCards.isNotEmpty()) {
            val cardLabels = snapshot.creditCards.associate { "${it.bankName} • ${it.cardName}" to it.id }
            Spacer(Modifier.height(6.dp))
            ChoiceChips(cardLabels.keys.toList(), cardLabels.entries.firstOrNull { it.value == cardId }?.key.orEmpty()) {
                cardId = if (cardLabels[it] == cardId) "" else cardLabels[it].orEmpty()
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
            Checkbox(checked = isTasOcagi, onCheckedChange = { isTasOcagi = it; if (it) isSahsi = true })
            Text("Taş Ocağı Yemek Parası (Otomatik Şahsi)", fontSize = 13.sp, color = DefterdarColors.InkSecondary)
        }
        RepeatRow(repeatEveryCycle) { repeatEveryCycle = it }

        if (errorMsg.isNotEmpty()) {
            Text(errorMsg, color = DefterdarColors.Coral, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
        }

        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    if (isSaving) return@OutlinedButton
                    scope.launch {
                        setSaving(true)
                        val ok = DefterdarApi.addExpense(
                            date = dateStr.ifBlank { todayIso() },
                            merchant = merchant.ifBlank { "Market" },
                            itemName = "Plastik Market Poşeti",
                            category = "Poşet & Ambalaj",
                            amount = 1.0,
                            scope = "ortak",
                            paymentMethod = if (isNakit) "Nakit / Banka Hesabı" else "Kredi Kartı",
                            isTasOcagi = false
                        )
                        setSaving(false)
                        if (ok) onSaved("1 Poşet eklendi.") else errorMsg = "Poşet eklenemedi. Bağlantıyı kontrol edin."
                    }
                },
                enabled = !isSaving,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(0.45f).height(48.dp)
            ) { Text("+1 Poşet", fontWeight = FontWeight.SemiBold) }

            Button(
                onClick = {
                    val amt = amountStr.replace(",", ".").toDoubleOrNull() ?: 0.0
                    val cleanDate = dateStr.ifBlank { todayIso() }.trim()
                    if (!com.example.defterdar.ui.isValidIsoDate(cleanDate)) {
                        errorMsg = "Tarih YYYY-AA-GG formatında olmalı."
                        return@Button
                    }
                    if (itemName.isBlank() || amt <= 0.0) {
                        errorMsg = "Lütfen ürün adı ve geçerli bir tutar girin."
                        return@Button
                    }
                    if (isSaving) return@Button
                    val hasDuplicate = snapshot.expenses.any {
                        it.date == cleanDate &&
                            kotlin.math.abs(it.totalPrice - amt) < 0.01 &&
                            (it.itemName.equals(itemName.trim(), ignoreCase = true) ||
                                (merchant.isNotBlank() && it.merchant.equals(merchant.trim(), ignoreCase = true)))
                    }
                    if (hasDuplicate) {
                        pendingDuplicateConfirm = true
                    } else {
                        performSaveExpense(cleanDate, amt)
                    }
                },
                enabled = !isSaving,
                colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.BrandNavyDark),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(0.55f).height(48.dp)
            ) { Text(if (isSaving) "Kaydediliyor..." else "Kaydet", fontWeight = FontWeight.Bold) }
        }
    }

    if (showCategoryDialog) {
        CategoryPickerDialog(
            categories = snapshot.expenseCategories.ifEmpty { listOf("Market", "Fırın & Unlu Mamul", "Yeme & İçme", "Diğer") },
            usage = snapshot.categoryUsage,
            selected = selectedCategory,
            onPick = { selectedCategory = it; showCategoryDialog = false },
            onDismiss = { showCategoryDialog = false }
        )
    }
}

@Composable
private fun BillAndAidatFormCard(
    snapshot: LedgerSnapshot,
    isSaving: Boolean,
    setSaving: (Boolean) -> Unit,
    onSaved: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var sub by remember { mutableIntStateOf(0) } // 0=Ev Faturası, 1=Vodafone, 2=Aidat
    var dateStr by remember { mutableStateOf(todayIso()) }
    var billType by remember { mutableStateOf("Elektrik Faturası") }
    var kurum by remember { mutableStateOf("") }
    var amountStr by remember { mutableStateOf("") }
    var aidatMonth by remember { mutableStateOf(currentMonthIso()) }
    var aidatAmount by remember { mutableStateOf(snapshot.settings.monthlyAidatAmount.toString()) }
    var aidatPaid by remember { mutableStateOf(false) }
    var notes by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    var repeatBill by remember { mutableStateOf(false) }

    DefterdarCard {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = sub == 0, onClick = { sub = 0; err = "" }, label = { Text("Ev Faturası") })
            FilterChip(selected = sub == 1, onClick = { sub = 1; err = "" }, label = { Text("Vodafone") })
            FilterChip(selected = sub == 2, onClick = { sub = 2; err = "" }, label = { Text("Aidat") })
        }
        Spacer(Modifier.height(10.dp))

        when (sub) {
            0 -> {
                Text("Ev Faturası (Sabit Ortak Ev)", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val types = listOf("Elektrik Faturası", "Doğalgaz Faturası", "Su Faturası", "Ev İnterneti Faturası")
                    items(types) { t ->
                        FilterChip(selected = billType == t, onClick = { billType = t }, label = { Text(t.removeSuffix(" Faturası"), fontSize = 12.sp) })
                    }
                }
                Spacer(Modifier.height(8.dp))
                DateField(value = dateStr, onValueChange = { dateStr = it }, label = "Tarih")
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = kurum, onValueChange = { kurum = it }, label = { Text("Kurum (Enerjisa, İGDAŞ...)") }, singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = amountStr, onValueChange = { amountStr = it; err = "" }, label = { Text("Tutar *") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                if (err.isNotEmpty()) Text(err, color = DefterdarColors.Coral, fontSize = 12.sp)
                RepeatRow(repeatBill) { repeatBill = it }
                Button(
                    onClick = {
                        val amt = amountStr.replace(",", ".").toDoubleOrNull() ?: 0.0
                        if (amt <= 0.0) { err = "Geçerli bir tutar girin."; return@Button }
                        if (isSaving) return@Button
                        scope.launch {
                            setSaving(true)
                            val ok = DefterdarApi.addExpense(dateStr.ifBlank { todayIso() }, kurum.ifBlank { billType }, billType, billType, amt, "ortak", "Nakit / Banka Hesabı", false)
                            if (ok && repeatBill) {
                                DefterdarApi.createRecurring("expense", billType, amt, billType, kurum.ifBlank { billType }, "Nakit / Banka Hesabı", "ortak", markAppliedDate = dateStr.ifBlank { todayIso() })
                                repeatBill = false
                            }
                            setSaving(false)
                            if (ok) { amountStr = ""; onSaved("Ev faturası kaydedildi.") } else err = "Kaydedilemedi."
                        }
                    },
                    enabled = !isSaving,
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Emerald),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) { Text("Ev Faturasını Kaydet", fontWeight = FontWeight.Bold) }
            }
            1 -> {
                Text("Vodafone Cep Faturası (Sabit Şahsi)", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                DateField(value = dateStr, onValueChange = { dateStr = it }, label = "Tarih")
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = amountStr, onValueChange = { amountStr = it; err = "" }, label = { Text("Tutar *") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Not") }, singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                if (err.isNotEmpty()) Text(err, color = DefterdarColors.Coral, fontSize = 12.sp)
                RepeatRow(repeatBill) { repeatBill = it }
                Button(
                    onClick = {
                        val amt = amountStr.replace(",", ".").toDoubleOrNull() ?: 0.0
                        if (amt <= 0.0) { err = "Geçerli bir tutar girin."; return@Button }
                        if (isSaving) return@Button
                        scope.launch {
                            setSaving(true)
                            val ok = DefterdarApi.addExpense(dateStr.ifBlank { todayIso() }, "Vodafone", "Vodafone Cep Faturası", "Vodafone Cep Faturası", amt, "sahsi", "Kredi Kartı", false, notes)
                            if (ok && repeatBill) {
                                DefterdarApi.createRecurring("expense", "Vodafone Cep Faturası", amt, "Vodafone Cep Faturası", "Vodafone", "Kredi Kartı", "sahsi", markAppliedDate = dateStr.ifBlank { todayIso() })
                                repeatBill = false
                            }
                            setSaving(false)
                            if (ok) { amountStr = ""; notes = ""; onSaved("Vodafone faturası kaydedildi.") } else err = "Kaydedilemedi."
                        }
                    },
                    enabled = !isSaving,
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Indigo),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) { Text("Vodafone (Şahsi) Kaydet", fontWeight = FontWeight.Bold) }
            }
            else -> {
                Text("Bina Aidatı Dönemi (Sabit Ortak)", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = aidatMonth, onValueChange = { aidatMonth = it }, label = { Text("Aidat Ayı (YYYY-AA)") }, singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = aidatAmount, onValueChange = { aidatAmount = it; err = "" }, label = { Text("Tutar *") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !aidatPaid, onClick = { aidatPaid = false }, label = { Text("Ödenmedi") })
                    FilterChip(selected = aidatPaid, onClick = { aidatPaid = true }, label = { Text("Ödendi") })
                }
                Spacer(Modifier.height(10.dp))
                if (err.isNotEmpty()) Text(err, color = DefterdarColors.Coral, fontSize = 12.sp)
                Button(
                    onClick = {
                        val amt = aidatAmount.replace(",", ".").toDoubleOrNull() ?: 0.0
                        if (aidatMonth.length < 7 || amt <= 0.0) { err = "Ay (YYYY-AA) ve tutar girin."; return@Button }
                        if (isSaving) return@Button
                        scope.launch {
                            setSaving(true)
                            val ok = DefterdarApi.addAidatMonth(aidatMonth.trim(), amt, if (aidatPaid) "paid" else "unpaid", notes)
                            setSaving(false)
                            if (ok) onSaved("Aidat dönemi eklendi.") else err = "Kaydedilemedi."
                        }
                    },
                    enabled = !isSaving,
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.GoldDark),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) { Text("Aidat Dönemi Ekle", fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
private fun IncomeAndDeductionFormCard(
    snapshot: LedgerSnapshot,
    isSaving: Boolean,
    setSaving: (Boolean) -> Unit,
    onSaved: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var sub by remember { mutableIntStateOf(0) } // 0=Maaş/KMH, 1=Ek Gelir, 2=Kesinti
    var title by remember { mutableStateOf("Aylık Maaş") }
    var grossStr by remember { mutableStateOf("") }
    var dedStr by remember { mutableStateOf("") }
    var netStr by remember { mutableStateOf("") }
    var kmhStr by remember { mutableStateOf("0") }
    var bank by remember { mutableStateOf("Maaş Bankası") }
    var amountStr by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    var entryDate by remember { mutableStateOf(todayIso()) }
    val incCats = snapshot.incomeCategories.filter { !it.startsWith("Maaş") }.ifEmpty { listOf("Diğer Gelir") }
    val dedCats = snapshot.deductionCategories.ifEmpty { listOf("Banka Kesintisi / Masraf") }
    var incCat by remember(incCats) { mutableStateOf(incCats.first()) }
    var repeatInc by remember { mutableStateOf(false) }
    var dedCat by remember(dedCats) { mutableStateOf(dedCats.first()) }

    DefterdarCard {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = sub == 0, onClick = { sub = 0; err = "" }, label = { Text("Maaş & KMH") })
            FilterChip(selected = sub == 1, onClick = { sub = 1; title = ""; err = "" }, label = { Text("Ek Gelir") })
            FilterChip(selected = sub == 2, onClick = { sub = 2; title = ""; err = "" }, label = { Text("Kesinti") })
        }
        Spacer(Modifier.height(10.dp))

        when (sub) {
            0 -> {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Açıklama") }, singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = grossStr, onValueChange = { grossStr = it }, label = { Text("Hak Edilen") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f))
                    OutlinedTextField(value = dedStr, onValueChange = { dedStr = it }, label = { Text("Kesilen") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = netStr, onValueChange = { netStr = it; err = "" }, label = { Text("Hesaba Net Yatan *") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = bank, onValueChange = { bank = it }, label = { Text("Banka") }, singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f))
                    OutlinedTextField(value = kmhStr, onValueChange = { kmhStr = it }, label = { Text("KMH Kesintisi") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                if (err.isNotEmpty()) Text(err, color = DefterdarColors.Coral, fontSize = 12.sp)
                Button(
                    onClick = {
                        val net = netStr.replace(",", ".").toDoubleOrNull() ?: 0.0
                        if (net <= 0.0) { err = "Net yatan tutarı girin."; return@Button }
                        if (isSaving) return@Button
                        scope.launch {
                            setSaving(true)
                            val ok = DefterdarApi.addPayroll(
                                todayIso(), title.ifBlank { "Aylık Maaş" },
                                grossStr.replace(",", ".").toDoubleOrNull() ?: 0.0,
                                dedStr.replace(",", ".").toDoubleOrNull() ?: 0.0,
                                net, kmhStr.replace(",", ".").toDoubleOrNull() ?: 0.0, bank
                            )
                            setSaving(false)
                            if (ok) { netStr = ""; onSaved("Maaş kaydedildi.") } else err = "Kaydedilemedi."
                        }
                    },
                    enabled = !isSaving,
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Emerald),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) { Text("Maaş & KMH Kaydet", fontWeight = FontWeight.Bold) }
            }
            1 -> {
                OutlinedTextField(value = title, onValueChange = { title = it; err = "" }, label = { Text("Gelir Açıklaması *") }, singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                ChoiceChips(incCats, incCat) { incCat = it }
                Spacer(Modifier.height(8.dp))
                DateField(entryDate, { entryDate = it; err = "" })
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = amountStr, onValueChange = { amountStr = it; err = "" }, label = { Text("Tutar *") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                if (err.isNotEmpty()) Text(err, color = DefterdarColors.Coral, fontSize = 12.sp)
                RepeatRow(repeatInc) { repeatInc = it }
                Button(
                    onClick = {
                        val amt = amountStr.replace(",", ".").toDoubleOrNull() ?: 0.0
                        if (title.isBlank() || amt <= 0.0) { err = "Açıklama ve tutar girin."; return@Button }
                        if (!com.example.defterdar.ui.isValidIsoDate(entryDate)) { err = "Tarih YYYY-AA-GG formatında olmalı."; return@Button }
                        if (isSaving) return@Button
                        scope.launch {
                            setSaving(true)
                            val ok = DefterdarApi.addIncome(entryDate.trim(), incCat, title.trim(), amt)
                            if (ok && repeatInc) {
                                DefterdarApi.createRecurring("income", title.trim(), amt, incCat, markAppliedDate = entryDate.trim())
                                repeatInc = false
                            }
                            setSaving(false)
                            if (ok) { title = ""; amountStr = ""; onSaved("Ek gelir kaydedildi.") } else err = "Kaydedilemedi."
                        }
                    },
                    enabled = !isSaving,
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.BrandNavyDark),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) { Text("Ek Gelir Kaydet", fontWeight = FontWeight.Bold) }
            }
            else -> {
                OutlinedTextField(value = bank, onValueChange = { bank = it }, label = { Text("Banka / Kurum") }, singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = title, onValueChange = { title = it; err = "" }, label = { Text("Kesinti Açıklaması *") }, singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                ChoiceChips(dedCats, dedCat) { dedCat = it }
                Spacer(Modifier.height(8.dp))
                DateField(entryDate, { entryDate = it; err = "" })
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = amountStr, onValueChange = { amountStr = it; err = "" }, label = { Text("Tutar *") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                if (err.isNotEmpty()) Text(err, color = DefterdarColors.Coral, fontSize = 12.sp)
                RepeatRow(repeatInc) { repeatInc = it }
                Button(
                    onClick = {
                        val amt = amountStr.replace(",", ".").toDoubleOrNull() ?: 0.0
                        if (title.isBlank() || amt <= 0.0) { err = "Açıklama ve tutar girin."; return@Button }
                        if (!com.example.defterdar.ui.isValidIsoDate(entryDate)) { err = "Tarih YYYY-AA-GG formatında olmalı."; return@Button }
                        if (isSaving) return@Button
                        scope.launch {
                            setSaving(true)
                            val ok = DefterdarApi.addBankDeduction(entryDate.trim(), dedCat, bank.ifBlank { "Banka" }, title.trim(), amt)
                            if (ok && repeatInc) {
                                DefterdarApi.createRecurring("deduction", title.trim(), amt, dedCat, bankName = bank.ifBlank { "Banka" }, markAppliedDate = entryDate.trim())
                                repeatInc = false
                            }
                            setSaving(false)
                            if (ok) { title = ""; amountStr = ""; onSaved("Kesinti kaydedildi.") } else err = "Kaydedilemedi."
                        }
                    },
                    enabled = !isSaving,
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Coral),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) { Text("Kesintiyi Kaydet", fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
private fun DebtAndCardFormCard(
    snapshot: LedgerSnapshot,
    isSaving: Boolean,
    setSaving: (Boolean) -> Unit,
    onSaved: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var sub by remember { mutableIntStateOf(0) } // 0=Elden/Altın, 1=Kredi Kartı
    var creditor by remember { mutableStateOf("") }
    var assetType by remember { mutableStateOf("gram_24") }
    var amountStr by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var bankName by remember { mutableStateOf("") }
    var cardName by remember { mutableStateOf("") }
    var minStr by remember { mutableStateOf("") }
    var dueDate by remember { mutableStateOf(todayIso()) }
    var err by remember { mutableStateOf("") }

    DefterdarCard {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = sub == 0, onClick = { sub = 0; err = "" }, label = { Text("Elden / Altın Borcu") })
            FilterChip(selected = sub == 1, onClick = { sub = 1; err = "" }, label = { Text("Kredi Kartı") })
        }
        Spacer(Modifier.height(10.dp))

        if (sub == 0) {
            OutlinedTextField(value = creditor, onValueChange = { creditor = it; err = "" }, label = { Text("Alacaklı Kişi *") }, singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
                    FilterChip(selected = assetType == k, onClick = { assetType = k }, label = { Text(lbl, fontSize = 12.sp) })
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(value = amountStr, onValueChange = { amountStr = it; err = "" }, label = { Text("Miktar (Gram / Adet / Tutar) *") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Not") }, singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            if (err.isNotEmpty()) Text(err, color = DefterdarColors.Coral, fontSize = 12.sp)
            Button(
                onClick = {
                    val amt = amountStr.replace(",", ".").toDoubleOrNull() ?: 0.0
                    if (creditor.isBlank() || amt <= 0.0) { err = "Alacaklı ve miktar girin."; return@Button }
                    if (isSaving) return@Button
                    scope.launch {
                        setSaving(true)
                        val st = if (assetType in listOf("TRY", "usd", "eur")) "Elden Nakit / Döviz" else "Altın Borcu"
                        val ok = DefterdarApi.addHandDebt(st, creditor.trim(), assetType, amt, todayIso(), notes.trim())
                        setSaving(false)
                        if (ok) { creditor = ""; amountStr = ""; notes = ""; onSaved("Borç kaydedildi.") } else err = "Kaydedilemedi."
                    }
                },
                enabled = !isSaving,
                colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.GoldDark),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().height(48.dp)
            ) { Text("Borcu Kaydet", fontWeight = FontWeight.Bold) }
        } else {
            OutlinedTextField(value = bankName, onValueChange = { bankName = it; err = "" }, label = { Text("Banka *") }, singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(value = cardName, onValueChange = { cardName = it; err = "" }, label = { Text("Kart Adı / Dönem *") }, singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = amountStr, onValueChange = { amountStr = it; err = "" }, label = { Text("Dönem Borcu *") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f))
                OutlinedTextField(value = minStr, onValueChange = { minStr = it }, label = { Text("Asgari") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(value = dueDate, onValueChange = { dueDate = it }, label = { Text("Son Ödeme (YYYY-AA-GG)") }, singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            if (err.isNotEmpty()) Text(err, color = DefterdarColors.Coral, fontSize = 12.sp)
            Button(
                onClick = {
                    val amt = amountStr.replace(",", ".").toDoubleOrNull() ?: 0.0
                    if (bankName.isBlank() || cardName.isBlank() || amt <= 0.0) { err = "Banka, kart adı ve borç tutarı girin."; return@Button }
                    if (isSaving) return@Button
                    scope.launch {
                        setSaving(true)
                        val ok = DefterdarApi.addCreditCard(bankName.trim(), cardName.trim(), amt, minStr.replace(",", ".").toDoubleOrNull() ?: 0.0, dueDate.trim())
                        setSaving(false)
                        if (ok) { bankName = ""; cardName = ""; amountStr = ""; minStr = ""; onSaved("Kredi kartı borcu kaydedildi.") } else err = "Kaydedilemedi."
                    }
                },
                enabled = !isSaving,
                colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Coral),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().height(48.dp)
            ) { Text("Kredi Kartı Borcunu Kaydet", fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
private fun ChoiceChips(options: List<String>, selected: String, onSelect: (String) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(options) { o ->
            FilterChip(selected = o == selected, onClick = { onSelect(o) }, label = { Text(o, fontSize = 12.sp) })
        }
    }
}

@Composable
private fun RepeatRow(checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text("Her dönem tekrarla", fontSize = 13.sp, color = DefterdarColors.InkSecondary)
    }
}

@Composable
private fun TogglePillButton(
    label: String,
    selected: Boolean,
    activeColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) activeColor else DefterdarColors.SurfaceSubtle,
        border = BorderStroke(1.dp, if (selected) activeColor else DefterdarColors.BorderHairline),
        modifier = modifier.height(44.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) Color.White else DefterdarColors.InkSecondary
            )
        }
    }
}

@Composable
private fun QuickEntryTile(
    title: String,
    subtitle: String,
    iconRes: Int,
    bgColor: Color,
    accentColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    DefterdarCard(
        modifier = modifier,
        onClick = onClick
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = bgColor,
            modifier = Modifier.size(44.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(id = iconRes),
                    contentDescription = title,
                    tint = accentColor,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = DefterdarColors.InkPrimary)
        Spacer(Modifier.height(2.dp))
        Text(subtitle, fontSize = 11.sp, lineHeight = 15.sp, color = DefterdarColors.InkSecondary)
    }
}
