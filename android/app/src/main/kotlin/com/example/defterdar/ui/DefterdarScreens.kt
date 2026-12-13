package com.example.defterdar.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.defterdar.BuildConfig
import com.example.defterdar.R
import com.example.defterdar.data.DefterdarApi
import com.example.defterdar.data.LedgerCache
import com.example.defterdar.ui.components.DefterdarLoadingSkeleton
import com.example.defterdar.ui.screens.*
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.viewmodel.DefterdarViewModel
import com.example.defterdar.update.NotificationHelper
import com.example.defterdar.update.UpdateManager
import com.example.defterdar.update.UpdatePhase
import com.example.defterdar.update.UpdaterStatus
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DefterdarApp(
    openUpdateSignal: Int = 0,
    quickEntryMode: Int = -1,
    quickEntrySignal: Int = 0,
    themeMode: String = "light",
    onThemeModeChange: (String) -> Unit = {},
    vm: DefterdarViewModel = viewModel()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val ui by vm.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showCycleSheet by remember { mutableStateOf(false) }
    var showUpdateSheet by remember { mutableStateOf(false) }

    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* izin sonucu NotificationHelper içinde dinamik kontrol edilir */ }

    // Başlangıçta kalıcı sunucu URL'sini yükle, önbelleği bağla ve oturum durumunu kontrol et
    LaunchedEffect(Unit) {
        vm.initCacheContext(context)
        val prefs = context.getSharedPreferences("defterdar_prefs", Context.MODE_PRIVATE)
        val savedUrl = prefs.getString("server_url", null)
        if (!savedUrl.isNullOrBlank()) {
            DefterdarApi.baseUrl = savedUrl
        }
        vm.checkInitialAuth()
    }

    // Android 13+ bildirim iznini kilit açıldıktan sonra bir kez iste
    LaunchedEffect(ui.isUnlocked) {
        if (ui.isUnlocked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val prefs = context.getSharedPreferences("defterdar_prefs", Context.MODE_PRIVATE)
            if (!NotificationHelper.hasNotificationPermission(context) && !prefs.getBoolean("notif_permission_asked", false)) {
                prefs.edit().putBoolean("notif_permission_asked", true).apply()
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    // Güncelleme bildirimine tıklanarak açıldıysa çekmeceyi göster
    LaunchedEffect(openUpdateSignal) {
        if (openUpdateSignal > 0) {
            vm.checkForUpdates(force = true)
            showUpdateSheet = true
        }
    }

    // Ana ekran widget kısayolundan (+ Fiş Tara / + Harcama) açıldıysa ilgili giriş moduna geç
    LaunchedEffect(quickEntrySignal) {
        if (quickEntrySignal > 0 && quickEntryMode >= 0) {
            vm.openEntryWithMode(quickEntryMode)
        }
    }

    fun showFeedback(msg: String) {
        // Ağ çağrısı sonrası arka plan iş parçacığından çağrılabiliyor; Snackbar durumu yalnızca ana iş parçacığında değişsin.
        scope.launch(kotlinx.coroutines.Dispatchers.Main) {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
        }
    }

    // Otomatik kilit (autoLockMinutes) ve kurulum izni dönüşü için yaşam döngüsü gözlemcisi
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> vm.onAppBackgrounded()
                Lifecycle.Event.ON_START -> vm.onAppForegrounded()
                Lifecycle.Event.ON_RESUME -> vm.onResumeCheckInstallPermission(context) { showFeedback(it) }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    suspend fun editRecord(path: String, body: Map<String, Any>): Boolean {
        val ok = DefterdarApi.updateRecord(path, org.json.JSONObject(body))
        if (ok) { showFeedback("Kayıt güncellendi."); vm.refreshLedger() }
        return ok
    }

    if (ui.isCheckingAuth) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(DefterdarColors.CanvasBg),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(color = DefterdarColors.BrandNavy)
        }
        return
    }

    if (!ui.isUnlocked) {
        PinLockScreen(onUnlockSuccess = { vm.onUnlockSuccess() })
        return
    }

    // Sistem geri tuşu: Bakiye dışındaki bir sekmedeyken ana sekmeye dön
    BackHandler(enabled = ui.activeTab != 0) {
        vm.selectTab(0)
    }

    Scaffold(
        containerColor = DefterdarColors.CanvasBg,
        topBar = {
            Column {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = DefterdarColors.SurfaceCard,
                        titleContentColor = DefterdarColors.InkPrimary,
                        actionIconContentColor = DefterdarColors.InkSecondary
                    ),
                    title = {
                        // Bar yüksekliği sabit (64dp): iki satırın taşmaması için yazı ölçeği sınırlanır
                        val density = LocalDensity.current
                        CompositionLocalProvider(
                            LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.3f)),
                            LocalMinimumInteractiveComponentSize provides 0.dp
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Image(
                                    painter = painterResource(id = R.drawable.ic_brand_badge),
                                    contentDescription = "Defterdar Logo",
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(RoundedCornerShape(9.dp))
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Text(
                                            text = "Defterdar",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp,
                                            lineHeight = 19.sp,
                                            color = DefterdarColors.InkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .weight(1f, fill = false)
                                                .alignByBaseline()
                                        )
                                        Text(
                                            text = "v${BuildConfig.VERSION_NAME}",
                                            fontWeight = FontWeight.Medium,
                                            fontSize = 11.sp,
                                            lineHeight = 19.sp,
                                            color = DefterdarColors.InkMuted,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.alignByBaseline()
                                        )
                                    }
                                    if (ui.activeTab == 5) {
                                        Text(
                                            text = "Ayarlar",
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 12.sp,
                                            lineHeight = 16.sp,
                                            color = DefterdarColors.InkSecondary
                                        )
                                    } else if (ui.snapshot.cycleLabel.isNotBlank()) {
                                        Surface(
                                            onClick = { if (ui.snapshot.availableCycles.isNotEmpty()) showCycleSheet = true },
                                            shape = RoundedCornerShape(999.dp),
                                            color = DefterdarColors.SurfaceSubtle,
                                            border = BorderStroke(1.dp, DefterdarColors.BorderHairline)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Text(
                                                    text = ui.snapshot.cycleLabel,
                                                    fontSize = 11.sp,
                                                    lineHeight = 16.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = DefterdarColors.InkPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                                if (ui.snapshot.availableCycles.isNotEmpty()) {
                                                    Icon(
                                                        painter = painterResource(id = R.drawable.ic_chevron_down),
                                                        contentDescription = "Dönem Seç",
                                                        tint = DefterdarColors.InkSecondary,
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    },
                    actions = {
                        IconButton(onClick = { vm.togglePrivacy() }) {
                            Icon(
                                painter = painterResource(id = if (ui.privacyMode) R.drawable.ic_eye_off else R.drawable.ic_eye_open),
                                contentDescription = if (ui.privacyMode) "Tutarları Göster" else "Tutarları Gizle",
                                tint = if (ui.privacyMode) DefterdarColors.BrandNavy else DefterdarColors.InkSecondary,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                        IconButton(onClick = { vm.selectTab(if (ui.activeTab == 5) 0 else 5) }) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_settings_gear),
                                contentDescription = "Ayarlar",
                                tint = if (ui.activeTab == 5) DefterdarColors.BrandNavy else DefterdarColors.InkSecondary,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                        IconButton(onClick = { vm.lockNow() }) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_lock_closed),
                                contentDescription = "Kilitle",
                                tint = DefterdarColors.InkSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                )
                HorizontalDivider(color = DefterdarColors.BorderHairline)
            }
        },
        bottomBar = {
            Column {
                HorizontalDivider(color = DefterdarColors.BorderHairline)
                NavigationBar(
                    containerColor = DefterdarColors.SurfaceCard,
                    tonalElevation = 0.dp
                ) {
                    val items = listOf(
                        R.drawable.ic_nav_wallet to "Bakiye",
                        R.drawable.ic_nav_receipt to "Harcamalar",
                        R.drawable.ic_nav_add to "Ekle",
                        R.drawable.ic_nav_bills to "Faturalar",
                        R.drawable.ic_nav_debts to "Borçlar"
                    )
                    items.forEachIndexed { index, (iconRes, label) ->
                        val isSel = ui.activeTab == index
                        val isCenterAdd = index == 2
                        NavigationBarItem(
                            selected = isSel,
                            onClick = { vm.selectTab(index) },
                            icon = {
                                if (isCenterAdd) {
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = if (isSel) DefterdarColors.BrandNavy else DefterdarColors.BrandNavyDark
                                    ) {
                                        Box(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                painter = painterResource(id = iconRes),
                                                contentDescription = label,
                                                tint = Color.White,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                } else {
                                    Icon(
                                        painter = painterResource(id = iconRes),
                                        contentDescription = label,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            },
                            label = {
                                Text(
                                    text = label,
                                    fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                    fontSize = 11.sp,
                                    maxLines = 1
                                )
                            },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = DefterdarColors.BrandNavy,
                                selectedTextColor = DefterdarColors.BrandNavy,
                                indicatorColor = if (isCenterAdd) Color.Transparent else DefterdarColors.BrandNavySoft,
                                unselectedIconColor = DefterdarColors.InkMuted,
                                unselectedTextColor = DefterdarColors.InkMuted
                            )
                        )
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Bekleyen çevrimdışı harcama kuyruğu bandı
            if (ui.pendingOutboxCount > 0) {
                Surface(
                    color = DefterdarColors.IndigoSoft,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${ui.pendingOutboxCount} harcama çevrimdışı kuyrukta bekliyor",
                            fontSize = 12.sp,
                            color = DefterdarColors.IndigoDark,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { vm.flushOutboxNow { showFeedback(it) } }) {
                            Text("Şimdi Gönder", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = DefterdarColors.IndigoDark)
                        }
                    }
                }
            }

            // Çevrimdışı önbellek bandı (Ağ yokken son başarılı veri gösterilir)
            if (ui.isOfflinePreview) {
                val savedStr = LedgerCache.formatSavedTime(ui.offlineCachedAtMs)
                Surface(
                    color = DefterdarColors.GoldSoft,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (savedStr.isNotBlank()) "Çevrimdışı Önizleme • Son veri: $savedStr" else "Çevrimdışı Önizleme",
                            fontSize = 12.sp,
                            color = DefterdarColors.GoldDark,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { vm.refreshLedger() }) {
                            Text("Yenile", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = DefterdarColors.GoldDark)
                        }
                    }
                }
            }

            // Ağ hatası bandı (Tekrar Dene aksiyonu ile)
            ui.errorMessage?.let { err ->
                Surface(
                    color = DefterdarColors.CoralSoft,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = err,
                            fontSize = 12.sp,
                            color = DefterdarColors.CoralDark,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { vm.refreshLedger() }) {
                            Text("Tekrar Dene", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = DefterdarColors.CoralDark)
                        }
                    }
                }
            }

            // Kompakt uygulama güncelleme bandı (yeni sürüm hazır veya indirme sürerken görünür)
            val bannerRel = ui.availableUpdate
            val bannerPhase = ui.updateStatus.phase
            if (bannerRel != null && bannerPhase in listOf(
                    UpdatePhase.AVAILABLE,
                    UpdatePhase.DOWNLOADING,
                    UpdatePhase.VERIFYING,
                    UpdatePhase.READY_TO_INSTALL,
                    UpdatePhase.NEEDS_INSTALL_PERMISSION
                )
            ) {
                Surface(
                    onClick = { showUpdateSheet = true },
                    color = DefterdarColors.EmeraldSoft,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val bannerText = when (bannerPhase) {
                            UpdatePhase.DOWNLOADING -> "Defterdar v${bannerRel.versionName} indiriliyor (%${(ui.updateStatus.progress * 100).toInt()})"
                            UpdatePhase.VERIFYING -> "APK doğrulanıyor..."
                            UpdatePhase.READY_TO_INSTALL -> "Defterdar v${bannerRel.versionName} kuruluma hazır"
                            UpdatePhase.NEEDS_INSTALL_PERMISSION -> "v${bannerRel.versionName} için yükleme izni bekleniyor"
                            else -> "Yeni sürüm hazır: Defterdar v${bannerRel.versionName}"
                        }
                        Text(
                            text = bannerText,
                            fontSize = 12.sp,
                            color = DefterdarColors.EmeraldDark,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = if (bannerPhase == UpdatePhase.READY_TO_INSTALL) "Kur" else "Aç",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = DefterdarColors.EmeraldDark
                        )
                    }
                }
            }

            Box(modifier = Modifier.fillMaxSize()) {
                if (ui.isLoading && ui.snapshot.expenses.isEmpty()) {
                    DefterdarLoadingSkeleton()
                } else {
                    Crossfade(
                        targetState = ui.activeTab,
                        animationSpec = tween(durationMillis = 180),
                        label = "tabCrossfade"
                    ) { tab ->
                        when (tab) {
                            0 -> OverviewScreen(
                                snapshot = ui.snapshot,
                                privacyMode = ui.privacyMode,
                                isRefreshing = ui.isRefreshing,
                                onRefresh = { vm.refreshLedger(isPullRefresh = true) },
                                onOpenExpensesWithScope = { vm.openExpensesWithScope(it) },
                                onGoTab = { vm.selectTab(it) },
                                onApplyRecurring = { id, amount, date ->
                                    val ok = DefterdarApi.applyRecurring(id, amount, date)
                                    if (ok) { showFeedback("Tekrarlayan işlem eklendi."); vm.refreshLedger() }
                                    ok
                                },
                                onDeleteRecurring = { id ->
                                    val ok = DefterdarApi.deleteRecurring(id)
                                    showFeedback(if (ok) "Tekrarlayan işlem silindi." else "Silinemedi.")
                                    if (ok) vm.refreshLedger()
                                    ok
                                },
                                onSaveBudgets = { b ->
                                    val ok = DefterdarApi.updateBudgets(b)
                                    if (ok) { showFeedback("Bütçe limitleri kaydedildi."); vm.refreshLedger() }
                                    ok
                                },
                                onCreateGoal = { title, target, current, targetDate ->
                                    val ok = DefterdarApi.createGoal(title, target, current, targetDate)
                                    showFeedback(if (ok) "Hedef oluşturuldu." else "Hedef oluşturulamadı.")
                                    if (ok) vm.refreshLedger()
                                    ok
                                },
                                onAddGoalProgress = { goalId, addAmt ->
                                    val ok = DefterdarApi.addGoalProgress(goalId, addAmt)
                                    showFeedback(if (ok) "Birikim eklendi." else "Birikim eklenemedi.")
                                    if (ok) vm.refreshLedger()
                                    ok
                                },
                                onDeleteGoal = { goalId ->
                                    val ok = DefterdarApi.deleteGoal(goalId)
                                    showFeedback(if (ok) "Hedef silindi." else "Hedef silinemedi.")
                                    if (ok) vm.refreshLedger()
                                    ok
                                },
                                availableUpdate = ui.availableUpdate,
                                onOpenUpdate = { showUpdateSheet = true }
                            )

                        1 -> ExpensesScreen(
                            snapshot = ui.snapshot,
                            privacyMode = ui.privacyMode,
                            initialScopeFilter = ui.initialExpenseScopeFilter,
                            isRefreshing = ui.isRefreshing,
                            onRefresh = { vm.refreshLedger(isPullRefresh = true) },
                            onToggleScope = { id ->
                                scope.launch {
                                    if (DefterdarApi.toggleExpenseScope(id)) {
                                        showFeedback("Ortak / Şahsi kapsamı güncellendi.")
                                        vm.refreshLedger()
                                    } else {
                                        showFeedback("Bu kalem kilitli veya değiştirilemedi.")
                                    }
                                }
                            },
                            onUpdateExpense = { id, date, merchant, name, cat, qty, total, expScope, payment ->
                                val ok = DefterdarApi.updateExpense(id, date, merchant, name, cat, qty, total, expScope, payment)
                                if (ok) {
                                    showFeedback("Harcama güncellendi.")
                                    vm.refreshLedger()
                                } else {
                                    showFeedback("Harcama güncellenemedi.")
                                }
                                ok
                            },
                            onDelete = { id ->
                                scope.launch {
                                    if (DefterdarApi.deleteExpense(id)) {
                                        showFeedback("Harcama silindi.")
                                        vm.refreshLedger()
                                    } else {
                                        showFeedback("Harcama silinemedi.")
                                    }
                                }
                            },
                            onGoEntry = { vm.openEntryWithMode(1) }
                        )

                        2 -> EntryScreen(
                            snapshot = ui.snapshot,
                            initialMode = ui.initialEntryMode,
                            onSaved = { msg ->
                                showFeedback(msg)
                                vm.refreshOutboxCount()
                                vm.refreshLedger()
                            }
                        )

                        3 -> BillsScreen(
                            snapshot = ui.snapshot,
                            privacyMode = ui.privacyMode,
                            isRefreshing = ui.isRefreshing,
                            onRefresh = { vm.refreshLedger(isPullRefresh = true) },
                            onPayAidat = { id ->
                                scope.launch {
                                    if (DefterdarApi.markAidatPaid(id)) {
                                        showFeedback("Aidat ödendi olarak işlendi.")
                                        vm.refreshLedger()
                                    } else {
                                        showFeedback("Aidat ödenemedi.")
                                    }
                                }
                            },
                            onDeleteAidat = { id ->
                                scope.launch {
                                    if (DefterdarApi.deleteAidat(id)) {
                                        showFeedback("Aidat kaydı silindi.")
                                        vm.refreshLedger()
                                    } else {
                                        showFeedback("Aidat kaydı silinemedi.")
                                    }
                                }
                            },
                            onAddBillClick = { vm.openEntryWithMode(2) },
                            onEditRecord = { path, body -> editRecord(path, body) }
                        )

                        4 -> DebtsScreen(
                            snapshot = ui.snapshot,
                            privacyMode = ui.privacyMode,
                            isRefreshing = ui.isRefreshing,
                            onRefresh = { vm.refreshLedger(isPullRefresh = true) },
                            onPayHandDebt = { id, amt, dt ->
                                val ok = DefterdarApi.payHandDebt(id, amt, dt)
                                if (ok) { showFeedback("Borç ödemesi işlendi."); vm.refreshLedger() }
                                ok
                            },
                            onDeleteHandDebt = { id ->
                                scope.launch {
                                    if (DefterdarApi.deleteHandDebt(id)) {
                                        showFeedback("Borç kaydı silindi.")
                                        vm.refreshLedger()
                                    } else {
                                        showFeedback("Borç kaydı silinemedi.")
                                    }
                                }
                            },
                            onPayCreditCard = { id, amt, dt ->
                                val ok = DefterdarApi.payCreditCard(id, amt, dt)
                                if (ok) { showFeedback("Kart ödemesi işlendi."); vm.refreshLedger() }
                                ok
                            },
                            onDeleteCreditCard = { id ->
                                scope.launch {
                                    if (DefterdarApi.deleteCreditCard(id)) {
                                        showFeedback("Kart borcu silindi.")
                                        vm.refreshLedger()
                                    } else {
                                        showFeedback("Kart borcu silinemedi.")
                                    }
                                }
                            },
                            onDeleteIncome = { id ->
                                scope.launch {
                                    if (DefterdarApi.deleteIncome(id)) {
                                        showFeedback("Gelir kaydı silindi.")
                                        vm.refreshLedger()
                                    } else {
                                        showFeedback("Gelir kaydı silinemedi.")
                                    }
                                }
                            },
                            onDeleteDeduction = { id ->
                                scope.launch {
                                    if (DefterdarApi.deleteBankDeduction(id)) {
                                        showFeedback("Banka kesintisi silindi.")
                                        vm.refreshLedger()
                                    } else {
                                        showFeedback("Banka kesintisi silinemedi.")
                                    }
                                }
                            },
                            onUpdateGoldPrices = { g24, g22, cey, yar, tam, cum, usd, eur ->
                                val ok = DefterdarApi.updateGoldPrices(g24, g22, cey, yar, tam, cum, usd, eur)
                                if (ok) { showFeedback("Altın & döviz kurları güncellendi."); vm.refreshLedger() }
                                ok
                            },
                            onAddDebtClick = { vm.openEntryWithMode(4) },
                            onEditRecord = { path, body -> editRecord(path, body) },
                            onAddSettlement = { cycleStart, amount, notes ->
                                val ok = DefterdarApi.addSettlement(cycleStart = cycleStart, amount = amount, notes = notes)
                                if (ok) {
                                    showFeedback("Mahsuplaşma kaydı eklendi.")
                                    vm.refreshLedger()
                                }
                                ok
                            }
                        )

                        5 -> SettingsScreen(
                            initial = ui.snapshot.settings,
                            onSave = { updated ->
                                scope.launch {
                                    if (DefterdarApi.updateSettings(updated)) {
                                        showFeedback("Ayarlar kaydedildi.")
                                        vm.refreshLedger()
                                    } else {
                                        showFeedback("Ayarlar kaydedilemedi.")
                                    }
                                }
                            },
                            onAddCategory = { grp, name ->
                                scope.launch {
                                    if (DefterdarApi.addCategory(grp, name)) {
                                        showFeedback("\"$name\" kategorisi eklendi.")
                                        vm.refreshLedger()
                                    } else {
                                        showFeedback("Kategori eklenemedi.")
                                    }
                                }
                            },
                            onSyncGitHub = {
                                scope.launch {
                                    val res = DefterdarApi.syncGitHub()
                                    res.onSuccess { showFeedback(it) }
                                        .onFailure { showFeedback(it.message ?: "GitHub yedeği başarısız.") }
                                }
                            },
                            onReset = {
                                scope.launch {
                                    if (DefterdarApi.resetSettings()) {
                                        showFeedback("Ayarlar varsayılanlara sıfırlandı.")
                                        vm.refreshLedger()
                                    } else {
                                        showFeedback("Sıfırlama başarısız.")
                                    }
                                }
                            },
                            onExport = {
                                scope.launch {
                                    val res = DefterdarApi.exportSettingsJson()
                                    res.onSuccess { jsonText ->
                                        val share = Intent(Intent.ACTION_SEND).apply {
                                            type = "application/json"
                                            putExtra(Intent.EXTRA_SUBJECT, "defterdar-ayarlar.json")
                                            putExtra(Intent.EXTRA_TEXT, jsonText)
                                        }
                                        context.startActivity(Intent.createChooser(share, "Ayarları Dışa Aktar"))
                                    }.onFailure { err ->
                                        Toast.makeText(context, err.message ?: "Hata", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            onImport = { rawJson ->
                                scope.launch {
                                    if (DefterdarApi.importSettingsJson(rawJson)) {
                                        showFeedback("Ayarlar içe aktarıldı.")
                                        vm.refreshLedger()
                                    } else {
                                        showFeedback("Geçersiz JSON dosyası.")
                                    }
                                }
                            },
                            availableUpdate = ui.availableUpdate,
                            isCheckingUpdate = ui.isCheckingUpdate,
                            updateStatus = ui.updateStatus,
                            onCheckUpdate = {
                                vm.checkForUpdates(
                                    force = true,
                                    onFound = { showUpdateSheet = true },
                                    onMessage = { msg -> showFeedback(msg) }
                                )
                            },
                            onOpenUpdate = { showUpdateSheet = true },
                            onStartOrInstallUpdate = { vm.startOrInstallUpdate(context) { showFeedback(it) } },
                            onCancelUpdate = { vm.cancelUpdateDownload() },
                            snapshot = ui.snapshot,
                            onRefreshLedger = { vm.refreshLedger() },
                            onFeedback = { showFeedback(it) },
                            themeMode = themeMode,
                            onThemeModeChange = onThemeModeChange
                        )
                        }
                    }
                }
                // Bildirim üstte: alttaki Kaydet/Sil düğmelerini kapatıp dokunuşu yutmasın
                SnackbarHost(snackbarHostState, modifier = Modifier.align(Alignment.TopCenter))
            }
        }
    }

    // Dönem Seçici BottomSheet
    if (showCycleSheet) {
        ModalBottomSheet(
            onDismissRequest = { showCycleSheet = false },
            containerColor = DefterdarColors.SurfaceCard,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Hesap Dönemi Seçin", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = DefterdarColors.InkPrimary)
                Spacer(Modifier.height(4.dp))
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(ui.snapshot.availableCycles, key = { it.start }) { cycle ->
                        val isCurrent = cycle.start == ui.snapshot.cycleStart
                        Surface(
                            onClick = {
                                showCycleSheet = false
                                vm.selectCycle(cycle.start)
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = if (isCurrent) DefterdarColors.BrandNavySoft else DefterdarColors.SurfaceSubtle,
                            border = BorderStroke(1.dp, if (isCurrent) DefterdarColors.BrandNavyBorder else Color.Transparent),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = cycle.label,
                                    fontSize = 14.sp,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isCurrent) DefterdarColors.BrandNavy else DefterdarColors.InkPrimary
                                )
                                if (isCurrent) {
                                    Text("Aktif", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = DefterdarColors.BrandNavy)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Güncelleme Detay ve İndirme Çekmecesi (tüm durumları destekler)
    if (showUpdateSheet) {
        UpdateSheet(
            status = ui.updateStatus,
            onDismiss = { if (ui.updateStatus.phase != UpdatePhase.DOWNLOADING && ui.updateStatus.phase != UpdatePhase.VERIFYING) showUpdateSheet = false },
            onCheckAgain = { vm.checkForUpdates(force = true, onMessage = { showFeedback(it) }) },
            onStartOrInstall = { vm.startOrInstallUpdate(context) { showFeedback(it) } },
            onCancelDownload = { vm.cancelUpdateDownload() }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UpdateSheet(
    status: UpdaterStatus,
    onDismiss: () -> Unit,
    onCheckAgain: () -> Unit,
    onStartOrInstall: () -> Unit,
    onCancelDownload: () -> Unit
) {
    val context = LocalContext.current
    val release = status.release
    val isBusy = status.phase == UpdatePhase.DOWNLOADING || status.phase == UpdatePhase.VERIFYING

    ModalBottomSheet(
        onDismissRequest = { if (!isBusy) onDismiss() },
        containerColor = DefterdarColors.SurfaceCard,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_brand_badge),
                    contentDescription = "Defterdar Logo",
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                )
                Column {
                    Text(
                        text = if (release != null) "Defterdar v${release.versionName}" else "Uygulama Güncelleyici",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = DefterdarColors.InkPrimary
                    )
                    val subtitle = when {
                        status.phase == UpdatePhase.CHECKING -> "Sunucudan sürüm bilgisi alınıyor..."
                        release != null -> {
                            val sizeText = UpdateManager.formatFileSize(release.apkSize)
                            val cmp = "v${BuildConfig.VERSION_NAME} → v${release.versionName}"
                            if (sizeText.isNotBlank()) "$cmp • $sizeText" else cmp
                        }
                        status.phase == UpdatePhase.UP_TO_DATE -> "Yüklü sürüm güncel: v${BuildConfig.VERSION_NAME}"
                        status.phase == UpdatePhase.ERROR -> "Güncelleme işlemi tamamlanamadı"
                        else -> "Yüklü sürüm: v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
                    }
                    Text(
                        text = subtitle,
                        fontSize = 12.sp,
                        color = if (status.phase == UpdatePhase.ERROR) DefterdarColors.Coral else DefterdarColors.EmeraldDark,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            if (status.phase == UpdatePhase.CHECKING) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = DefterdarColors.BrandNavy,
                    trackColor = DefterdarColors.SurfaceSubtle
                )
            }

            if (release != null && release.releaseNotes.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = DefterdarColors.SurfaceSubtle,
                    border = BorderStroke(1.dp, DefterdarColors.BorderHairline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 200.dp)
                ) {
                    Text(
                        text = release.releaseNotes,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = DefterdarColors.InkPrimary,
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(14.dp)
                    )
                }
            }

            if (status.phase == UpdatePhase.DOWNLOADING) {
                val dlText = UpdateManager.formatFileSize(status.downloadedBytes)
                val totText = UpdateManager.formatFileSize(status.totalBytes)
                val bytesInfo = if (totText.isNotBlank()) "$dlText / $totText" else dlText
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (bytesInfo.isNotBlank()) "APK indiriliyor ($bytesInfo)..." else "APK indiriliyor...",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = DefterdarColors.InkSecondary
                        )
                        Text("${(status.progress * 100).toInt()}%", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = DefterdarColors.BrandNavy)
                    }
                    LinearProgressIndicator(
                        progress = { status.progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = DefterdarColors.Emerald,
                        trackColor = DefterdarColors.SurfaceSubtle,
                        drawStopIndicator = {}
                    )
                }
            }

            if (status.phase == UpdatePhase.VERIFYING) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "APK bütünlüğü ve imza doğrulanıyor...",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = DefterdarColors.BrandNavy
                    )
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = DefterdarColors.BrandNavy,
                        trackColor = DefterdarColors.SurfaceSubtle
                    )
                }
            }

            if (status.phase == UpdatePhase.READY_TO_INSTALL) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = DefterdarColors.EmeraldSoft,
                    border = BorderStroke(1.dp, DefterdarColors.EmeraldBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = status.message.ifBlank { "APK doğrulandı ve kuruluma hazır." },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = DefterdarColors.EmeraldDark,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            if (status.phase == UpdatePhase.NEEDS_INSTALL_PERMISSION) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = DefterdarColors.GoldSoft,
                    border = BorderStroke(1.dp, DefterdarColors.GoldBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = status.message.ifBlank {
                            "Kurulum için Defterdar uygulamasına 'Bilinmeyen uygulamaları yükle' izni vermeniz gerekir. İzni açıp geri döndüğünüzde kurulum otomatik devam eder."
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = DefterdarColors.GoldDark,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            if (status.phase == UpdatePhase.ERROR && status.message.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = DefterdarColors.CoralSoft,
                    border = BorderStroke(1.dp, DefterdarColors.CoralBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = status.message,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = DefterdarColors.CoralDark,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            when (status.phase) {
                UpdatePhase.DOWNLOADING -> {
                    OutlinedButton(
                        onClick = onCancelDownload,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Text("İndirmeyi İptal Et", fontWeight = FontWeight.Bold, color = DefterdarColors.Coral)
                    }
                }
                UpdatePhase.VERIFYING -> {
                    Button(
                        onClick = {},
                        enabled = false,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Text("Doğrulanıyor...", fontWeight = FontWeight.Bold)
                    }
                }
                UpdatePhase.READY_TO_INSTALL -> {
                    Button(
                        onClick = onStartOrInstall,
                        colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Emerald),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Text("Şimdi Kur", fontWeight = FontWeight.Bold)
                    }
                }
                UpdatePhase.NEEDS_INSTALL_PERMISSION -> {
                    Button(
                        onClick = onStartOrInstall,
                        colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Gold),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Text("Yükleme İznini Aç", fontWeight = FontWeight.Bold)
                    }
                }
                UpdatePhase.AVAILABLE -> {
                    Button(
                        onClick = onStartOrInstall,
                        colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Emerald),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Text("İndir ve Kur", fontWeight = FontWeight.Bold)
                    }
                }
                UpdatePhase.ERROR -> {
                    Button(
                        onClick = { if (release != null) onStartOrInstall() else onCheckAgain() },
                        colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.BrandNavyDark),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Text("Tekrar Dene", fontWeight = FontWeight.Bold)
                    }
                }
                UpdatePhase.CHECKING -> {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                    ) {
                        Text("Arka Planda Bekle", fontWeight = FontWeight.SemiBold)
                    }
                }
                UpdatePhase.UP_TO_DATE, UpdatePhase.IDLE -> {
                    Button(
                        onClick = onCheckAgain,
                        colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.BrandNavyDark),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Text("Tekrar Denetle", fontWeight = FontWeight.Bold)
                    }
                }
            }

            if (status.phase == UpdatePhase.ERROR || status.phase == UpdatePhase.UP_TO_DATE || status.phase == UpdatePhase.IDLE) {
                TextButton(
                    onClick = {
                        runCatching {
                            val intent = Intent(
                                Intent.ACTION_VIEW,
                                android.net.Uri.parse("https://github.com/lyldz/defterdar/releases/latest")
                            )
                            context.startActivity(intent)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("GitHub Releases Sayfasını Aç", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = DefterdarColors.BrandNavy)
                }
            }
        }
    }
}
