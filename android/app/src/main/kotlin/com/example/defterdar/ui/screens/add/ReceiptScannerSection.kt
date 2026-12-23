package com.example.defterdar.ui.screens.add

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.example.defterdar.R
import com.example.defterdar.data.DefterdarApi
import com.example.defterdar.data.LedgerSnapshot
import com.example.defterdar.ui.components.DateField
import com.example.defterdar.ui.formatMoney
import com.example.defterdar.ui.isReasonableReceiptDate
import com.example.defterdar.ui.isValidIsoDate
import com.example.defterdar.ui.parseMoney
import com.example.defterdar.ui.plainNumber
import com.example.defterdar.ui.sanitizeReceiptDate
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.DefterdarCorners
import com.example.defterdar.ui.theme.DefterdarSpacing
import com.example.defterdar.ui.theme.DefterdarSurface
import com.example.defterdar.ui.theme.DefterdarType
import com.example.defterdar.ui.todayIso
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.abs

@Composable
fun ReceiptScannerSection(
    snapshot: LedgerSnapshot,
    draft: AddSheetDraft,
    saveScope: CoroutineScope,
    onCloseScanner: () -> Unit,
    onSaved: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cur = snapshot.settings.currency
    val isSaving = draft.isSaving

    var isParsing by remember { mutableStateOf(false) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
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
            draft.parseError = ""
            val res = DefterdarApi.uploadReceiptFile(bytes, filename)
            isParsing = false
            res.onSuccess { pr ->
                draft.parsedResult = pr
                draft.parsedItems = pr.items
                draft.parsedMerchant = pr.merchant
                draft.parsedDate = sanitizeReceiptDate(pr.date, todayIso())
                if (pr.items.isEmpty()) {
                    draft.parseError = "Fişten otomatik ürün satırı ayıklanamadı. Satırları aşağıdan ekleyebilirsiniz."
                }
            }.onFailure { err ->
                draft.parseError = err.message ?: "Fiş okunamadı."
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
                    draft.parseError = "Fotoğraf okunamadı."
                }
            } catch (e: Exception) {
                draft.parseError = "Kamera dosyası okunamadı: ${e.message}"
            }
        }
    }

    fun launchRealCamera() {
        try {
            val file = File(context.cacheDir, "defterdar_cam_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            pendingCameraUri = uri
            takePictureLauncher.launch(uri)
        } catch (e: Exception) {
            draft.parseError = "Kamera açılamadı: ${e.message}"
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchRealCamera()
        else Toast.makeText(context, "Kamera izni verilmedi.", Toast.LENGTH_SHORT).show()
    }

    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            try {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes != null && bytes.isNotEmpty()) {
                    uploadBytes(bytes, getFileNameFromUri(uri))
                } else {
                    draft.parseError = "Dosya içeriği boş."
                }
            } catch (e: Exception) {
                draft.parseError = "Dosya okunamadı: ${e.message}"
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Md)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Fiş / PDF Tara", style = DefterdarType.Title, color = DefterdarColors.InkPrimary)
            TextButton(onClick = onCloseScanner) {
                Text("Manuel Giriş", style = DefterdarType.Caption, fontWeight = FontWeight.Bold, color = DefterdarColors.Accent)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)
        ) {
            Button(
                onClick = {
                    val hasCam = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                    if (hasCam) launchRealCamera() else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                },
                enabled = !isParsing && !isSaving,
                colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Accent),
                shape = DefterdarCorners.CardShape,
                modifier = Modifier.weight(1f).height(DefterdarSurface.MinTouchTarget)
            ) {
                Icon(painterResource(id = R.drawable.ic_camera), contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(DefterdarSpacing.Sm))
                Text("Kamera", style = DefterdarType.Body, fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = { galleryLauncher.launch("*/*") },
                enabled = !isParsing && !isSaving,
                shape = DefterdarCorners.CardShape,
                modifier = Modifier.weight(1f).height(DefterdarSurface.MinTouchTarget)
            ) {
                Icon(painterResource(id = R.drawable.ic_photo), contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(DefterdarSpacing.Sm))
                Text("Galeri / PDF", style = DefterdarType.Body, fontWeight = FontWeight.SemiBold)
            }
        }

        if (isParsing) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = DefterdarColors.Accent)
                Text("Fiş taranıyor...", style = DefterdarType.Caption, color = DefterdarColors.InkSecondary)
            }
        }

        if (draft.parseError.isNotBlank()) {
            Text(
                text = draft.parseError,
                style = DefterdarType.Caption,
                color = DefterdarColors.Danger,
                fontWeight = FontWeight.SemiBold
            )
        }

        if (draft.parsedResult != null) {
            HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)

            val pr = draft.parsedResult
            val ocrWarnings = buildList {
                if (pr != null) addAll(pr.warnings)
                val rawDate = pr?.date?.trim().orEmpty()
                if (rawDate.isNotEmpty() && !isReasonableReceiptDate(rawDate, todayIso()) && none { it.contains("tarih", ignoreCase = true) }) {
                    add("Fişten okunan tarih ($rawDate) geçersiz göründü; bugünün tarihi seçildi, lütfen kontrol edin.")
                }
            }
            if (ocrWarnings.isNotEmpty()) {
                Surface(
                    shape = DefterdarCorners.CardShape,
                    color = DefterdarColors.DangerSoft,
                    border = BorderStroke(DefterdarSurface.DividerThickness, DefterdarColors.DangerBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = ocrWarnings.joinToString("\n"),
                        style = DefterdarType.Caption,
                        fontWeight = FontWeight.SemiBold,
                        color = DefterdarColors.DangerDark,
                        modifier = Modifier.padding(DefterdarSpacing.Md)
                    )
                }
            }

            OutlinedTextField(
                value = draft.parsedMerchant,
                onValueChange = { draft.parsedMerchant = it; draft.parseError = "" },
                label = { Text("Mağaza") },
                singleLine = true,
                shape = DefterdarCorners.CardShape,
                modifier = Modifier.fillMaxWidth()
            )
            DateField(
                value = draft.parsedDate,
                onValueChange = { draft.parsedDate = it; draft.parseError = "" },
                label = "Tarih",
                showQuickChips = true
            )
            Row(horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)) {
                FilterChip(
                    selected = draft.parsedPayment == "Kredi Kartı",
                    onClick = { draft.parsedPayment = "Kredi Kartı" },
                    label = { Text("Kart") }
                )
                FilterChip(
                    selected = draft.parsedPayment != "Kredi Kartı",
                    onClick = { draft.parsedPayment = "Nakit / Banka Hesabı" },
                    label = { Text("Nakit") }
                )
            }

            key(draft.previewVersion) {
                draft.parsedItems.forEachIndexed { idx, obj ->
                    val sc = obj.optString("expense_scope", snapshot.settings.defaultExpenseScope)
                    val isSahsi = sc == "sahsi"
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = DefterdarSpacing.Xs),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = obj.optString("item_name"),
                            style = DefterdarType.Body,
                            color = DefterdarColors.InkPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                obj.put("expense_scope", if (isSahsi) "ortak" else "sahsi")
                                draft.previewVersion++
                            },
                            contentPadding = PaddingValues(horizontal = DefterdarSpacing.Sm)
                        ) {
                            Text(
                                text = if (isSahsi) "Şahsi" else "Ortak",
                                style = DefterdarType.Caption,
                                fontWeight = FontWeight.Bold,
                                color = if (isSahsi) DefterdarColors.Accent else DefterdarColors.IncomeDark
                            )
                        }
                        Text(
                            text = formatMoney(obj.optDouble("total_price", 0.0), false, cur),
                            style = DefterdarType.AmountBody,
                            color = DefterdarColors.Expense
                        )
                        IconButton(onClick = { editingOcrIdx = idx }) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_edit),
                                contentDescription = "Satırı Düzenle",
                                tint = DefterdarColors.InkSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = {
                                draft.parsedItems = draft.parsedItems.toMutableList().also { it.removeAt(idx) }
                                draft.previewVersion++
                            }
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_trash),
                                contentDescription = "Satırı Sil",
                                tint = DefterdarColors.Danger,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
                }
            }

            OutlinedButton(
                onClick = { showAddOcrDialog = true },
                shape = DefterdarCorners.CardShape,
                modifier = Modifier.fillMaxWidth().height(DefterdarSurface.MinTouchTarget)
            ) {
                Text("+ Eksik Satır Ekle", style = DefterdarType.Caption, fontWeight = FontWeight.SemiBold)
            }

            key(draft.previewVersion) {
                val liveTotal = draft.parsedItems.sumOf { it.optDouble("total_price", 0.0) }
                val declared = draft.parsedResult?.declaredTotal ?: 0.0
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Okunan Kalem Toplamı", style = DefterdarType.Caption, color = DefterdarColors.InkSecondary)
                        if (declared > 0.0) {
                            Text(
                                text = "Fiş Alt Toplamı: ${formatMoney(declared, false, cur)}",
                                style = DefterdarType.Caption,
                                color = DefterdarColors.InkMuted
                            )
                        }
                    }
                    Text(
                        text = formatMoney(liveTotal, false, cur),
                        style = DefterdarType.AmountTitle,
                        color = DefterdarColors.InkPrimary
                    )
                }
                if (declared > 0.0 && abs(liveTotal - declared) > 1.0) {
                    Surface(
                        shape = DefterdarCorners.CardShape,
                        color = DefterdarColors.DangerSoft,
                        border = BorderStroke(DefterdarSurface.DividerThickness, DefterdarColors.DangerBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Uyarı: Fiş alt toplamı (${formatMoney(declared, false, cur)}) ile kalem toplamı (${formatMoney(liveTotal, false, cur)}) uyuşmuyor.",
                            style = DefterdarType.Caption,
                            fontWeight = FontWeight.SemiBold,
                            color = DefterdarColors.DangerDark,
                            modifier = Modifier.padding(DefterdarSpacing.Md)
                        )
                    }
                }
            }

            Button(
                onClick = {
                    if (draft.isSaving || draft.parsedItems.isEmpty()) return@Button
                    val cleanDate = draft.parsedDate.trim().ifBlank { todayIso() }
                    if (!isValidIsoDate(cleanDate)) {
                        draft.parseError = "Geçerli bir tarih seçin (YYYY-AA-GG)."
                        return@Button
                    }
                    if (!isReasonableReceiptDate(cleanDate, todayIso())) {
                        draft.parseError = "Gelecekteki veya mantıksız bir fiş tarihi kaydedilemez; lütfen tarihi düzeltin."
                        return@Button
                    }
                    draft.isSaving = true
                    saveScope.launch {
                        draft.parseError = ""
                        val res = DefterdarApi.saveBulkReceipt(
                            date = cleanDate,
                            merchant = draft.parsedMerchant.trim().ifBlank { "Market" },
                            items = draft.parsedItems,
                            paymentMethod = draft.parsedPayment,
                            imageFilename = draft.parsedResult?.imageFilename.orEmpty()
                        )
                        draft.isSaving = false
                        res.onSuccess {
                            draft.clearOcrAfterSave()
                            onSaved("Fiş kalemleri kaydedildi.")
                        }.onFailure { err ->
                            draft.parseError = err.message ?: "Fiş kaydedilemedi."
                        }
                    }
                },
                enabled = !isSaving && draft.parsedItems.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Accent),
                shape = DefterdarCorners.CardShape,
                modifier = Modifier.fillMaxWidth().height(DefterdarSurface.MinTouchTarget)
            ) {
                Text(
                    text = if (isSaving) "Kaydediliyor..." else "Tüm Kalemleri Kaydet (${draft.parsedItems.size})",
                    style = DefterdarType.Body,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }

    val editIdx = editingOcrIdx
    if (editIdx != null && editIdx in draft.parsedItems.indices) {
        val target = draft.parsedItems[editIdx]
        var nameDraft by remember(editIdx, draft.previewVersion) { mutableStateOf(target.optString("item_name", "")) }
        var priceDraft by remember(editIdx, draft.previewVersion) { mutableStateOf(plainNumber(target.optDouble("total_price", 0.0))) }
        AlertDialog(
            onDismissRequest = { editingOcrIdx = null },
            containerColor = DefterdarColors.SurfaceCard,
            title = { Text("Fiş Satırını Düzenle", style = DefterdarType.Title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)) {
                    OutlinedTextField(
                        value = nameDraft,
                        onValueChange = { nameDraft = it },
                        label = { Text("Ürün Adı") },
                        singleLine = true,
                        shape = DefterdarCorners.CardShape,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = priceDraft,
                        onValueChange = { priceDraft = it },
                        label = { Text("Tutar ($cur) — indirim için eksi") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        shape = DefterdarCorners.CardShape,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val p = parseMoney(priceDraft)
                        if (nameDraft.isNotBlank() && p != null) {
                            target.put("item_name", nameDraft.trim())
                            target.put("total_price", p)
                            target.put("unit_price", p)
                            draft.previewVersion++
                            editingOcrIdx = null
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Accent),
                    shape = DefterdarCorners.CardShape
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
            title = { Text("Fişe Satır Ekle", style = DefterdarType.Title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("Ürün Adı") },
                        singleLine = true,
                        shape = DefterdarCorners.CardShape,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = newPrice,
                        onValueChange = { newPrice = it },
                        label = { Text("Tutar ($cur)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        shape = DefterdarCorners.CardShape,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val p = parseMoney(newPrice)
                        if (newName.isNotBlank() && p != null && p != 0.0) {
                            val obj = JSONObject()
                                .put("date", sanitizeReceiptDate(draft.parsedDate, todayIso()))
                                .put("merchant", draft.parsedMerchant.trim().ifBlank { "Market" })
                                .put("item_name", newName.trim())
                                .put("category", "Market & Gıda")
                                .put("quantity", 1)
                                .put("unit_price", p)
                                .put("total_price", p)
                                .put("expense_scope", snapshot.settings.defaultExpenseScope)
                                .put("is_bag", newName.lowercase(Locale.forLanguageTag("tr-TR")).contains("poşet"))
                            draft.parsedItems = draft.parsedItems + obj
                            draft.previewVersion++
                            draft.parseError = ""
                            showAddOcrDialog = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Accent),
                    shape = DefterdarCorners.CardShape
                ) { Text("Ekle", fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { showAddOcrDialog = false }) { Text("İptal") } }
        )
    }
}
