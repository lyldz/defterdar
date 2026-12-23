package com.example.defterdar.ui.screens

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.defterdar.BuildConfig
import com.example.defterdar.ui.KEY_PIN_LENGTH
import com.example.defterdar.data.AppSettings
import com.example.defterdar.data.DefterdarApi
import com.example.defterdar.data.LedgerSnapshot
import com.example.defterdar.security.BiometricHelper
import com.example.defterdar.ui.components.DefterdarCard
import com.example.defterdar.ui.normalizeServerUrl
import com.example.defterdar.ui.parseMoney
import com.example.defterdar.ui.plainNumber
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.update.AppReleaseInfo
import com.example.defterdar.update.UpdateManager
import com.example.defterdar.update.UpdatePhase
import com.example.defterdar.update.UpdaterStatus
import kotlinx.coroutines.launch

enum class SettingsSection(val title: String) {
    SECURITY_SERVER("Güvenlik & Sunucu"),
    ACCOUNTING("Muhasebe & Dönem"),
    OCR_UI("Fiş OCR & Arayüz"),
    CATEGORIES_BACKUP("Kategoriler & Yedekleme")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    initial: AppSettings,
    onSave: (AppSettings) -> Unit,
    onAddCategory: (group: String, name: String) -> Unit,
    onReset: () -> Unit,
    onExport: () -> Unit,
    onImport: (String) -> Unit,
    availableUpdate: AppReleaseInfo? = null,
    isCheckingUpdate: Boolean = false,
    updateStatus: UpdaterStatus = UpdaterStatus(),
    onCheckUpdate: () -> Unit = {},
    onOpenUpdate: () -> Unit = {},
    onStartOrInstallUpdate: () -> Unit = {},
    onCancelUpdate: () -> Unit = {},
    snapshot: LedgerSnapshot = LedgerSnapshot(),
    onRefreshLedger: () -> Unit = {},
    onFeedback: (String) -> Unit = {},
    themeMode: String = "light",
    onThemeModeChange: (String) -> Unit = {},
    section: SettingsSection? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("defterdar_prefs", Context.MODE_PRIVATE) }
    val bioSupported = remember { BiometricHelper.isDeviceSupported(context) }
    var bioEnabled by remember { mutableStateOf(BiometricHelper.isEnabled(context)) }

    var s by remember(initial) { mutableStateOf(initial) }
    var serverUrl by remember { mutableStateOf(DefterdarApi.baseUrl) }
    var isTestingServer by remember { mutableStateOf(false) }
    var serverTestOk by remember { mutableStateOf("") }
    var serverTestErr by remember { mutableStateOf("") }
    var openingStr by remember(initial) { mutableStateOf(plainNumber(initial.openingBalance)) }
    var aidatStr by remember(initial) { mutableStateOf(plainNumber(initial.monthlyAidatAmount)) }
    var autoLockStr by remember(initial) { mutableStateOf(initial.autoLockMinutes.toString()) }
    var sessionDaysStr by remember(initial) { mutableStateOf(initial.sessionMaxAgeDays.toString()) }
    var cycleDayStr by remember(initial) { mutableStateOf(initial.cycleStartDay.toString()) }
    var ocrEdgeStr by remember(initial) { mutableStateOf(initial.ocrTargetShortEdge.toString()) }
    var toastMsStr by remember(initial) { mutableStateOf(initial.toastDurationMs.toString()) }
    var newCategoryName by remember { mutableStateOf("") }
    var newCategoryGroup by remember { mutableStateOf("expenses") }
    var showResetDialog by remember { mutableStateOf(false) }
    var showPinSheet by remember { mutableStateOf(false) }
    var showCategorySheet by remember { mutableStateOf(false) }

    var pendingImport by remember { mutableStateOf<String?>(null) }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            try {
                val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                if (text.isNullOrBlank()) Toast.makeText(context, "Dosya boş.", Toast.LENGTH_SHORT).show()
                else pendingImport = text
            } catch (e: Exception) {
                Toast.makeText(context, "Dosya okunamadı: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    pendingImport?.let { json ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            containerColor = DefterdarColors.SurfaceCard,
            title = { Text("Ayarları İçe Aktar", fontWeight = FontWeight.Bold) },
            text = { Text("Mevcut ayarların üzerine dosyadaki ayarlar yazılsın mı? Muhasebe verileriniz değişmez.") },
            confirmButton = {
                Button(onClick = { pendingImport = null; onImport(json) }) { Text("İçe Aktar", fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { pendingImport = null }) { Text("İptal") } }
        )
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            containerColor = DefterdarColors.SurfaceCard,
            title = { Text("Varsayılanlara Sıfırla", fontWeight = FontWeight.Bold) },
            text = { Text("Tüm sistem ayarları varsayılan değerlere dönsün mü? PIN kodlarınız ve muhasebe verileriniz korunur.") },
            confirmButton = {
                Button(
                    onClick = { showResetDialog = false; onReset() },
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Coral),
                    shape = RoundedCornerShape(10.dp)
                ) { Text("Sıfırla", fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { showResetDialog = false }) { Text("İptal") } }
        )
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        // 1. GÜVENLİK & SUNUCU
        if (section == null || section == SettingsSection.SECURITY_SERVER) {
            item {
                DefterdarCard {
                    Text("Güvenlik & Sunucu Bağlantısı", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = DefterdarColors.InkPrimary)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = serverUrl,
                    onValueChange = { serverUrl = it; serverTestOk = ""; serverTestErr = "" },
                    label = { Text("Sunucu URL") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val valid = normalizeServerUrl(serverUrl)
                            if (valid == null) {
                                serverTestErr = "Geçerli bir URL girin (http:// veya https://)."
                                serverTestOk = ""
                            } else {
                                scope.launch {
                                    isTestingServer = true
                                    serverTestOk = ""
                                    serverTestErr = ""
                                    val res = DefterdarApi.testConnection(valid)
                                    isTestingServer = false
                                    res.onSuccess { ms -> serverTestOk = "Bağlantı başarılı ($ms ms)" }
                                        .onFailure { err -> serverTestErr = err.message ?: "Bağlanılamadı" }
                                }
                            }
                        },
                        enabled = !isTestingServer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (isTestingServer) "Test ediliyor..." else "Bağlantıyı Test Et", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = { showPinSheet = true },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("PIN & Kullanıcılar", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (serverTestOk.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(serverTestOk, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = DefterdarColors.EmeraldDark)
                }
                if (serverTestErr.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(serverTestErr, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = DefterdarColors.Coral)
                }
                Spacer(Modifier.height(8.dp))
                CleanToggleRow(
                    "PIN Kilidini Etkinleştir",
                    "Kapatılırsa açılışta doğrudan 1. kullanıcı olarak girer",
                    s.lockEnabled
                ) { s = s.copy(lockEnabled = it) }
                CleanToggleRow(
                    "Açılışta Gizli Mod (XXXXXX)",
                    "Tüm parasal tutarları varsayılan olarak maskeler",
                    s.privacyModeDefault
                ) { s = s.copy(privacyModeDefault = it) }
                if (bioSupported) {
                    CleanToggleRow(
                        "Parmak İzi / Yüz Tanıma ile Giriş",
                        "Sonraki PIN girişinizden sonra biyometrik hızlı açılış aktif olur",
                        bioEnabled
                    ) { enabled ->
                        bioEnabled = enabled
                        BiometricHelper.setEnabled(context, enabled)
                        onFeedback(if (enabled) "Biyometrik giriş açıldı. Bir kez PIN ile giriş yaptığınızda aktifleşir." else "Biyometrik giriş kapatıldı.")
                    }
                }
                var cycleNotifEnabled by remember {
                    mutableStateOf(com.example.defterdar.update.NotificationHelper.isCycleSummaryEnabled(context))
                }
                CleanToggleRow(
                    "Dönem Başı (15'i) Kapanış Özeti Bildirimi",
                    "Yeni döneme girildiğinde ayda 1 kez özet bildirim gönderir",
                    cycleNotifEnabled
                ) { enabled ->
                    cycleNotifEnabled = enabled
                    com.example.defterdar.update.NotificationHelper.setCycleSummaryEnabled(context, enabled)
                }
                Spacer(Modifier.height(6.dp))
                Text("Görünüm & Tema", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = DefterdarColors.InkPrimary)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = themeMode == "light", onClick = { onThemeModeChange("light") }, label = { Text("Aydınlık") })
                    FilterChip(selected = themeMode == "dark", onClick = { onThemeModeChange("dark") }, label = { Text("Koyu") })
                    FilterChip(selected = themeMode == "system", onClick = { onThemeModeChange("system") }, label = { Text("Sistem") })
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = autoLockStr,
                        onValueChange = { autoLockStr = it },
                        label = { Text("Otomatik Kilit (dk)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = sessionDaysStr,
                        onValueChange = { sessionDaysStr = it },
                        label = { Text("Oturum (gün)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
        }

        // 2. MUHASEBE & DÖNEM KURALLARI
        if (section == null || section == SettingsSection.ACCOUNTING) {
            item {
                DefterdarCard {
                    Text("Muhasebe & Dönem Kuralları", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = DefterdarColors.InkPrimary)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = openingStr,
                        onValueChange = { openingStr = it },
                        label = { Text("Başlangıç Bakiyesi") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = aidatStr,
                        onValueChange = { aidatStr = it },
                        label = { Text("Aylık Aidat") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = cycleDayStr,
                    onValueChange = { cycleDayStr = it },
                    label = { Text("Dönem Başlangıç Günü (1–31)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("TRY", "USD", "EUR").forEach { cur ->
                        FilterChip(
                            selected = s.currency == cur,
                            onClick = { s = s.copy(currency = cur) },
                            label = { Text(cur, fontWeight = FontWeight.SemiBold) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = s.defaultExpenseScope == "ortak",
                        onClick = { s = s.copy(defaultExpenseScope = "ortak") },
                        label = { Text("Varsayılan: Ortak Ev") }
                    )
                    FilterChip(
                        selected = s.defaultExpenseScope == "sahsi",
                        onClick = { s = s.copy(defaultExpenseScope = "sahsi") },
                        label = { Text("Varsayılan: Şahsi") }
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = s.defaultPaymentMethod == "Kredi Kartı",
                        onClick = { s = s.copy(defaultPaymentMethod = "Kredi Kartı") },
                        label = { Text("Varsayılan: Kart") }
                    )
                    FilterChip(
                        selected = s.defaultPaymentMethod != "Kredi Kartı",
                        onClick = { s = s.copy(defaultPaymentMethod = "Nakit / Banka Hesabı") },
                        label = { Text("Varsayılan: Nakit") }
                    )
                }
                CleanToggleRow(
                    "Otomatik Fatura / Vodafone / Taş Ocağı Kuralları",
                    "Ev faturalarını Ortak, Vodafone ve Taş Ocağını Şahsi sabitler",
                    s.enforceSpecialRules
                ) { s = s.copy(enforceSpecialRules = it) }
                CleanToggleRow(
                    "Günlük Otomatik Yedekleme",
                    "Her gün ilk kayıtta sunucuda yedek alır",
                    s.autoDailyBackup
                ) { s = s.copy(autoDailyBackup = it) }
                CleanToggleRow(
                    "Otomatik Dönem Kapanış Arşivi",
                    "Dönem sonunda geçmiş dönemi mühürler",
                    s.autoClosingSnapshot
                ) { s = s.copy(autoClosingSnapshot = it) }
                CleanToggleRow(
                    "Dönem Başı Özet Bandı",
                    "Dönem başlangıç günlerinde önceki ay özetini gösterir",
                    s.showMorningClosingBanner
                ) { s = s.copy(showMorningClosingBanner = it) }
            }
        }
        }

        // 3. FİŞ OCR & ARAYÜZ
        if (section == null || section == SettingsSection.OCR_UI) {
            item {
                DefterdarCard {
                    Text("Fiş OCR & Arayüz", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = DefterdarColors.InkPrimary)
                Spacer(Modifier.height(8.dp))
                CleanToggleRow("Fiş Otomatik Kırpma", "Arka planı temizleyip fiş kağıdına odaklanır", s.ocrAutoCrop) { s = s.copy(ocrAutoCrop = it) }
                CleanToggleRow("Fiş Otomatik Döndürme", "Yan çekilmiş fiş fotoğraflarını düzeltir", s.ocrAutoRotate) { s = s.copy(ocrAutoRotate = it) }
                CleanToggleRow("Silme Onayı", "Harcama, aidat veya borç silmeden önce onay ister", s.confirmBeforeDelete) { s = s.copy(confirmBeforeDelete = it) }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = ocrEdgeStr,
                        onValueChange = { ocrEdgeStr = it },
                        label = { Text("OCR Kenar (px)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = toastMsStr,
                        onValueChange = { toastMsStr = it },
                        label = { Text("Bildirim (ms)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
        }

        // KAYDET BUTONU
        if (section == null || section != SettingsSection.CATEGORIES_BACKUP) {
            item {
                Button(
                    onClick = {
                        val validUrl = com.example.defterdar.ui.normalizeServerUrl(serverUrl)
                        if (validUrl == null) {
                            Toast.makeText(context, "Sunucu URL http:// veya https:// ile başlamalı.", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        val opening = parseMoney(openingStr)
                        val aidat = parseMoney(aidatStr)
                        if (opening == null || aidat == null || aidat < 0.0) {
                            Toast.makeText(context, "Başlangıç bakiyesi veya aidat tutarı geçersiz.", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        val invalidField = listOf(
                            Triple("Otomatik kilit (1-60 dk)", autoLockStr, 1..60),
                            Triple("Oturum süresi (1-30 gün)", sessionDaysStr, 1..30),
                            Triple("Dönem başlangıç günü (1-31)", cycleDayStr, 1..31),
                            Triple("OCR kenar (600-1600 px)", ocrEdgeStr, 600..1600),
                            Triple("Bildirim süresi (1500-8000 ms)", toastMsStr, 1500..8000)
                        ).firstOrNull { (_, value, range) -> value.trim().toIntOrNull()?.let { it in range } != true }
                        if (invalidField != null) {
                            Toast.makeText(context, "${invalidField.first} geçersiz.", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        DefterdarApi.baseUrl = validUrl
                        prefs.edit().putString("server_url", validUrl).apply()
                        val updated = s.copy(
                            openingBalance = opening,
                            monthlyAidatAmount = aidat,
                            autoLockMinutes = autoLockStr.trim().toInt(),
                            sessionMaxAgeDays = sessionDaysStr.trim().toInt(),
                            cycleStartDay = cycleDayStr.trim().toInt(),
                            ocrTargetShortEdge = ocrEdgeStr.trim().toInt(),
                            toastDurationMs = toastMsStr.trim().toInt()
                        )
                        onSave(updated)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Accent),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text("Ayarları Kaydet", fontWeight = FontWeight.Bold)
                }
            }
        }

        // 4. KATEGORİ EKLE & YEDEKLEME
        if (section == null || section == SettingsSection.CATEGORIES_BACKUP) {
            item {
                DefterdarCard {
                    Text("Kategoriler & Yedekleme", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = DefterdarColors.InkPrimary)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = newCategoryGroup == "expenses", onClick = { newCategoryGroup = "expenses" }, label = { Text("Harcama") })
                    FilterChip(selected = newCategoryGroup == "incomes", onClick = { newCategoryGroup = "incomes" }, label = { Text("Gelir") })
                    FilterChip(selected = newCategoryGroup == "hand_debt_subtabs", onClick = { newCategoryGroup = "hand_debt_subtabs" }, label = { Text("Borç Sekmesi") })
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newCategoryName,
                        onValueChange = { newCategoryName = it },
                        placeholder = { Text("Yeni kategori adı...") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            if (newCategoryName.isBlank()) {
                                Toast.makeText(context, "Lütfen kategori adı girin.", Toast.LENGTH_SHORT).show()
                            } else {
                                onAddCategory(newCategoryGroup, newCategoryName.trim())
                                newCategoryName = ""
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.BrandNavy),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.height(52.dp)
                    ) { Text("Ekle", fontWeight = FontWeight.Bold) }
                }

                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { showCategorySheet = true },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Kategorileri Sırala / Gizle", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }

                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = DefterdarColors.SurfaceSubtle)
                Spacer(Modifier.height(12.dp))

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onExport, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)) {
                        Text("JSON Dışa Aktar", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(onClick = {
                        try {
                            importLauncher.launch("application/json")
                        } catch (e: Exception) {
                            Toast.makeText(context, "Dosya seçici açılamadı: ${e.message}", Toast.LENGTH_SHORT).show()
                        }
                    }, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)) {
                        Text("JSON İçe Aktar", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { showResetDialog = true },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = DefterdarColors.Danger),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text("Varsayılanlara Sıfırla", fontWeight = FontWeight.Bold)
                }
            }
        }
        }

        // 5. UYGULAMA & GÜNCELLEMELER
        if (section == null || section == SettingsSection.SECURITY_SERVER) {
            item {
            val rel = updateStatus.release ?: availableUpdate
            val isBusy = updateStatus.phase == UpdatePhase.DOWNLOADING || updateStatus.phase == UpdatePhase.VERIFYING
            val badgeText = when (updateStatus.phase) {
                UpdatePhase.CHECKING -> "Denetleniyor..."
                UpdatePhase.UP_TO_DATE -> "Güncel"
                UpdatePhase.AVAILABLE -> rel?.let { "v${it.versionName} hazır" } ?: "Hazır"
                UpdatePhase.DOWNLOADING -> "İndiriliyor %${(updateStatus.progress * 100).toInt()}"
                UpdatePhase.VERIFYING -> "Doğrulanıyor"
                UpdatePhase.READY_TO_INSTALL -> "Kuruluma hazır"
                UpdatePhase.NEEDS_INSTALL_PERMISSION -> "İzin gerekli"
                UpdatePhase.ERROR -> "Hata"
                UpdatePhase.IDLE -> if (rel != null) "v${rel.versionName} hazır" else ""
            }
            val badgeColor = when (updateStatus.phase) {
                UpdatePhase.ERROR -> DefterdarColors.Danger
                UpdatePhase.NEEDS_INSTALL_PERMISSION -> DefterdarColors.DangerDark
                UpdatePhase.CHECKING, UpdatePhase.DOWNLOADING, UpdatePhase.VERIFYING -> DefterdarColors.Accent
                else -> DefterdarColors.IncomeDark
            }
            DefterdarCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Uygulama & Güncellemeler",
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = DefterdarColors.InkPrimary
                        )
                        Text(
                            "Yüklü sürüm: v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                            fontSize = 12.sp,
                            color = DefterdarColors.InkSecondary
                        )
                    }
                    if (badgeText.isNotBlank()) {
                        Text(
                            text = badgeText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = badgeColor
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))

                if (updateStatus.phase == UpdatePhase.DOWNLOADING) {
                    val dlStr = UpdateManager.formatFileSize(updateStatus.downloadedBytes)
                    val totStr = UpdateManager.formatFileSize(updateStatus.totalBytes)
                    val sizeInfo = if (totStr.isNotBlank()) "$dlStr / $totStr" else dlStr
                    Text(
                        text = if (sizeInfo.isNotBlank()) "İndiriliyor ($sizeInfo)..." else "İndiriliyor...",
                        fontSize = 12.sp,
                        color = DefterdarColors.InkSecondary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { updateStatus.progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = DefterdarColors.Emerald,
                        trackColor = DefterdarColors.SurfaceSubtle,
                        drawStopIndicator = {}
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onCancelUpdate,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(42.dp)
                    ) {
                        Text("İndirmeyi İptal Et", fontWeight = FontWeight.SemiBold, color = DefterdarColors.Coral)
                    }
                    Spacer(Modifier.height(8.dp))
                } else if (updateStatus.phase == UpdatePhase.VERIFYING) {
                    Text(
                        text = "APK bütünlüğü ve imza doğrulanıyor...",
                        fontSize = 12.sp,
                        color = DefterdarColors.BrandNavy,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = DefterdarColors.BrandNavy,
                        trackColor = DefterdarColors.SurfaceSubtle
                    )
                    Spacer(Modifier.height(8.dp))
                }

                if (updateStatus.phase == UpdatePhase.ERROR && updateStatus.message.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = DefterdarColors.CoralSoft,
                        border = BorderStroke(1.dp, DefterdarColors.CoralBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = updateStatus.message,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = DefterdarColors.CoralDark,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                } else if (updateStatus.phase == UpdatePhase.NEEDS_INSTALL_PERMISSION && updateStatus.message.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = DefterdarColors.DangerSoft,
                        border = BorderStroke(1.dp, DefterdarColors.DangerBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = updateStatus.message,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = DefterdarColors.DangerDark,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                }

                if (rel != null && !isBusy) {
                    val primaryText = when (updateStatus.phase) {
                        UpdatePhase.READY_TO_INSTALL -> "İndirilen v${rel.versionName}'yi Kur"
                        UpdatePhase.NEEDS_INSTALL_PERMISSION -> "Yükleme İznini Aç"
                        else -> "v${rel.versionName} İndir ve Kur"
                    }
                    val primaryColor = when (updateStatus.phase) {
                        UpdatePhase.NEEDS_INSTALL_PERMISSION -> DefterdarColors.Danger
                        else -> DefterdarColors.Income
                    }
                    Button(
                        onClick = onStartOrInstallUpdate,
                        colors = ButtonDefaults.buttonColors(containerColor = primaryColor),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Text(primaryText, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(6.dp))
                    TextButton(
                        onClick = onOpenUpdate,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Sürüm Notlarını Gör", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = DefterdarColors.InkSecondary)
                    }
                }

                OutlinedButton(
                    onClick = onCheckUpdate,
                    enabled = !isCheckingUpdate && !isBusy,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text(
                        if (isCheckingUpdate) "Güncellemeler denetleniyor..." else "Güncellemeleri Denetle",
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(Modifier.height(6.dp))
                TextButton(
                    onClick = {
                        runCatching {
                            val intent = android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse("https://github.com/lyldz/defterdar/releases/latest")
                            )
                            context.startActivity(intent)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("GitHub Releases Sayfasını Aç", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = DefterdarColors.Accent)
                }
            }
        }
        }
    }

    if (showPinSheet) {
        var u1Name by remember(snapshot.user1Name) { mutableStateOf(snapshot.user1Name) }
        var u1Pin by remember { mutableStateOf("") }
        var u2Enabled by remember(snapshot.user2Enabled) { mutableStateOf(snapshot.user2Enabled) }
        var u2Name by remember(snapshot.user2Name) { mutableStateOf(snapshot.user2Name) }
        var u2Pin by remember { mutableStateOf("") }
        var err by remember { mutableStateOf("") }
        var saving by remember { mutableStateOf(false) }

        ModalBottomSheet(
            onDismissRequest = { if (!saving) showPinSheet = false },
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
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("PIN & Kullanıcı Yönetimi", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = DefterdarColors.InkPrimary)
                Text("Boş bırakılan PIN alanları değiştirilmez. Yeni PIN en az 4 hane olmalıdır.", fontSize = 12.sp, color = DefterdarColors.InkSecondary)

                OutlinedTextField(
                    value = u1Name,
                    onValueChange = { u1Name = it; err = "" },
                    label = { Text("1. Kullanıcı Adı") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = u1Pin,
                    onValueChange = { if (it.length <= 8) { u1Pin = it.filter(Char::isDigit); err = "" } },
                    label = { Text("1. Kullanıcı Yeni PIN (isteğe bağlı)") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                HorizontalDivider(color = DefterdarColors.SurfaceSubtle)
                CleanToggleRow(
                    "2. Kullanıcıyı Etkinleştir",
                    "Ortak ev görünümü için ikinci kullanıcı PIN girişi",
                    u2Enabled
                ) { u2Enabled = it }

                if (u2Enabled) {
                    OutlinedTextField(
                        value = u2Name,
                        onValueChange = { u2Name = it; err = "" },
                        label = { Text("2. Kullanıcı Adı") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = u2Pin,
                        onValueChange = { if (it.length <= 8) { u2Pin = it.filter(Char::isDigit); err = "" } },
                        label = { Text("2. Kullanıcı Yeni PIN (isteğe bağlı)") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (err.isNotEmpty()) {
                    Text(err, color = DefterdarColors.Coral, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }

                Button(
                    onClick = {
                        if (u1Pin.isNotEmpty() && u1Pin.length < 4) {
                            err = "1. Kullanıcı PIN en az 4 rakam olmalı."
                            return@Button
                        }
                        if (u2Enabled && u2Pin.isNotEmpty() && u2Pin.length < 4) {
                            err = "2. Kullanıcı PIN en az 4 rakam olmalı."
                            return@Button
                        }
                        scope.launch {
                            saving = true
                            val res = DefterdarApi.updateSecurityUsers(
                                user1Name = u1Name,
                                user1NewPin = u1Pin.ifBlank { null },
                                user2Enabled = u2Enabled,
                                user2Name = if (u2Enabled) u2Name else null,
                                user2NewPin = if (u2Enabled) u2Pin.ifBlank { null } else null
                            )
                            saving = false
                            res.onSuccess { msg ->
                                if (u1Pin.isNotBlank() || u2Pin.isNotBlank()) {
                                    // Cihazda saklanan eski PIN artık geçersiz olabilir
                                    BiometricHelper.clearSavedPin(context)
                                    prefs.edit().remove(KEY_PIN_LENGTH).apply()
                                }
                                showPinSheet = false
                                onFeedback(msg)
                                onRefreshLedger()
                            }.onFailure { e ->
                                err = e.message ?: "Kaydedilemedi."
                            }
                        }
                    },
                    enabled = !saving,
                    colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.BrandNavyDark),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text(if (saving) "Kaydediliyor..." else "Kullanıcı Ayarlarını Kaydet", fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if (showCategorySheet) {
        var manageGroup by remember { mutableStateOf("expenses") }
        val baseList = when (manageGroup) {
            "incomes" -> snapshot.incomeCategories
            "bank_deductions" -> snapshot.deductionCategories
            else -> snapshot.expenseCategories
        }
        var workingList by remember(manageGroup, baseList) { mutableStateOf(baseList) }
        var hiddenSet by remember(snapshot.hiddenCategories) { mutableStateOf(snapshot.hiddenCategories.toSet()) }
        var busy by remember { mutableStateOf(false) }

        ModalBottomSheet(
            onDismissRequest = { if (!busy) showCategorySheet = false },
            containerColor = DefterdarColors.SurfaceCard,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Kategorileri Sırala / Gizle", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = DefterdarColors.InkPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = manageGroup == "expenses", onClick = { manageGroup = "expenses" }, label = { Text("Harcama") })
                    FilterChip(selected = manageGroup == "incomes", onClick = { manageGroup = "incomes" }, label = { Text("Gelir") })
                    FilterChip(selected = manageGroup == "bank_deductions", onClick = { manageGroup = "bank_deductions" }, label = { Text("Kesinti") })
                }

                LazyColumn(
                    modifier = Modifier.heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    itemsIndexed(workingList) { idx, cat ->
                        val isHidden = cat in hiddenSet
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isHidden) DefterdarColors.SurfaceSubtle else DefterdarColors.SurfaceCard,
                            border = BorderStroke(1.dp, DefterdarColors.BorderHairline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = if (isHidden) "$cat (Gizli)" else cat,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isHidden) DefterdarColors.InkMuted else DefterdarColors.InkPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    TextButton(
                                        enabled = !busy && idx > 0,
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                        onClick = {
                                            val previous = workingList
                                            val next = workingList.toMutableList()
                                            val tmp = next[idx - 1]
                                            next[idx - 1] = next[idx]
                                            next[idx] = tmp
                                            workingList = next
                                            scope.launch {
                                                busy = true
                                                val ok = DefterdarApi.reorderCategories(manageGroup, next)
                                                busy = false
                                                if (!ok) {
                                                    workingList = previous
                                                    Toast.makeText(context, DefterdarApi.errorOr("Sıralama kaydedilemedi."), Toast.LENGTH_SHORT).show()
                                                }
                                                onRefreshLedger()
                                            }
                                        }
                                    ) { Text("↑", fontWeight = FontWeight.Bold) }
                                    TextButton(
                                        enabled = !busy && idx < workingList.lastIndex,
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                        onClick = {
                                            val previous = workingList
                                            val next = workingList.toMutableList()
                                            val tmp = next[idx + 1]
                                            next[idx + 1] = next[idx]
                                            next[idx] = tmp
                                            workingList = next
                                            scope.launch {
                                                busy = true
                                                val ok = DefterdarApi.reorderCategories(manageGroup, next)
                                                busy = false
                                                if (!ok) {
                                                    workingList = previous
                                                    Toast.makeText(context, DefterdarApi.errorOr("Sıralama kaydedilemedi."), Toast.LENGTH_SHORT).show()
                                                }
                                                onRefreshLedger()
                                            }
                                        }
                                    ) { Text("↓", fontWeight = FontWeight.Bold) }
                                    TextButton(
                                        enabled = !busy,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        onClick = {
                                            scope.launch {
                                                busy = true
                                                val ok = DefterdarApi.toggleHideCategory(manageGroup, cat)
                                                busy = false
                                                if (ok) {
                                                    hiddenSet = if (isHidden) hiddenSet - cat else hiddenSet + cat
                                                    onRefreshLedger()
                                                } else {
                                                    Toast.makeText(context, DefterdarApi.errorOr("Kategori güncellenemedi."), Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        }
                                    ) {
                                        Text(
                                            if (isHidden) "Göster" else "Gizle",
                                            fontSize = 12.sp,
                                            color = if (isHidden) DefterdarColors.EmeraldDark else DefterdarColors.Coral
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
}

@Composable
private fun CleanToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = DefterdarColors.InkPrimary)
            Text(subtitle, fontSize = 11.sp, color = DefterdarColors.InkSecondary)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
