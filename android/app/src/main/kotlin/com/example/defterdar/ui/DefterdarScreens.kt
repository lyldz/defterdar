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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.defterdar.data.DefterdarApi
import com.example.defterdar.ui.components.DefterdarLoadingSkeleton
import com.example.defterdar.ui.motion.SheetSpringEnter
import com.example.defterdar.ui.screens.AnalysisSection
import com.example.defterdar.ui.screens.BillsScreen
import com.example.defterdar.ui.screens.DebtsScreen
import com.example.defterdar.ui.screens.ExpensesScreen
import com.example.defterdar.ui.screens.IncomesAndDeductionsSection
import com.example.defterdar.ui.screens.MealsSection
import com.example.defterdar.ui.screens.OverviewScreen
import com.example.defterdar.ui.screens.PlanningSection
import com.example.defterdar.ui.screens.RatesSection
import com.example.defterdar.ui.screens.ReportsSection
import com.example.defterdar.ui.screens.SettingsScreen
import com.example.defterdar.ui.screens.add.AddPanelSheet
import com.example.defterdar.ui.screens.add.AddSheetDraft
import com.example.defterdar.ui.shell.CyclePickerSheet
import com.example.defterdar.ui.shell.DefterdarBottomBar
import com.example.defterdar.ui.shell.DefterdarTopBar
import com.example.defterdar.ui.shell.MoreHost
import com.example.defterdar.ui.shell.PaymentsHost
import com.example.defterdar.ui.shell.StatusBanner
import com.example.defterdar.ui.shell.TransactionsHost
import com.example.defterdar.ui.shell.UpdateSheet
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.DefterdarCorners
import com.example.defterdar.ui.theme.DefterdarMotion
import com.example.defterdar.ui.theme.LocalReducedMotion
import com.example.defterdar.ui.viewmodel.DefterdarTab
import com.example.defterdar.ui.viewmodel.DefterdarViewModel
import com.example.defterdar.update.NotificationHelper
import com.example.defterdar.update.UpdatePhase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal suspend fun repeatCycleCheckWhileStarted(lifecycle: Lifecycle, check: () -> Unit) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
        while (true) {
            delay(60_000)
            check()
        }
    }
}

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
    val reducedMotion = LocalReducedMotion.current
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

    // Ana ekran widget kısayolundan (+ Fiş Tara / + Harcama) açıldıysa + panelini doğru türde aç
    LaunchedEffect(quickEntrySignal) {
        if (quickEntrySignal > 0 && quickEntryMode >= 0) {
            vm.openEntryWithMode(quickEntryMode)
        }
    }

    fun showFeedback(msg: String) {
        scope.launch(Dispatchers.Main) {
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

    LaunchedEffect(lifecycleOwner, ui.isUnlocked) {
        if (ui.isUnlocked) {
            repeatCycleCheckWhileStarted(lifecycleOwner.lifecycle) {
                vm.onCycleTick()
            }
        }
    }

    suspend fun editRecord(path: String, body: Map<String, Any>): Boolean {
        val ok = DefterdarApi.updateRecord(path, org.json.JSONObject(body))
        if (ok) {
            showFeedback("Kayıt güncellendi.")
            vm.refreshLedger()
        }
        return ok
    }

    if (ui.isCheckingAuth) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(DefterdarColors.CanvasBg),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(color = DefterdarColors.Accent)
        }
        return
    }

    if (!ui.isUnlocked) {
        PinLockScreen(onUnlockSuccess = { vm.onUnlockSuccess() })
        return
    }

    // Taslak yalnız kilit açık oturumun ömrüne bağlıdır; kilitlenince/kullanıcı değişince tamamen sıfırlanır.
    val addDraft = remember { AddSheetDraft() }
    DisposableEffect(Unit) {
        onDispose {
            addDraft.resetAll()
            vm.closeAddSheet()
        }
    }

    LaunchedEffect(ui.entryModeVersion) {
        if (ui.entryModeVersion > 0) {
            addDraft.applyEntryMode(ui.initialEntryMode)
            vm.consumeEntryMode()
        }
    }

    // Sistem geri tuşu: açık + panelini kapat (kayıt sürerken engelle), değilse Özet sekmesine dön
    BackHandler(enabled = ui.isAddSheetOpen || ui.activeTab != DefterdarTab.OVERVIEW) {
        if (ui.isAddSheetOpen) {
            if (!addDraft.isSaving) vm.closeAddSheet()
        } else {
            vm.selectTab(DefterdarTab.OVERVIEW)
        }
    }

    Scaffold(
        containerColor = DefterdarColors.CanvasBg,
        topBar = {
            DefterdarTopBar(
                cycleLabel = ui.snapshot.cycleLabel,
                hasMultipleCycles = ui.snapshot.availableCycles.size > 1,
                privacyMode = ui.privacyMode,
                onCycleClick = { showCycleSheet = true },
                onTogglePrivacy = { vm.togglePrivacy() },
                onLockClick = {
                    addDraft.resetAll()
                    vm.closeAddSheet()
                    vm.lockNow()
                }
            )
        },
        bottomBar = {
            DefterdarBottomBar(
                activeTab = ui.activeTab,
                isAddSheetOpen = ui.isAddSheetOpen,
                onSelectTab = { vm.selectTab(it) },
                onAddClick = { vm.openAddSheet() }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            StatusBanner(
                errorMessage = ui.errorMessage,
                pendingOutboxCount = ui.pendingOutboxCount,
                isOfflinePreview = ui.isOfflinePreview,
                offlineCachedAtMs = ui.offlineCachedAtMs,
                staleCycleLabel = staleCycleWarning(
                    todayIso(),
                    ui.selectedCycleStart,
                    ui.snapshot.cycleStart,
                    ui.snapshot.cycleEnd,
                    ui.snapshot.settings.cycleStartDay
                )?.let { "Ekrandaki veri ${ui.snapshot.cycleLabel} dönemine ait; bugünün dönemi ${it.label}" },
                availableUpdate = ui.availableUpdate,
                updateStatus = ui.updateStatus,
                onRetry = { vm.refreshLedger() },
                onFlushOutbox = { vm.flushOutboxNow { showFeedback(it) } },
                onOpenUpdate = { showUpdateSheet = true },
                outboxWarning = ui.outboxWarning,
                onDismissOutboxWarning = { vm.dismissOutboxWarning() },
                rejectedOutboxCount = ui.rejectedOutboxCount,
                rejectedOutboxMessage = ui.rejectedOutboxMessage
            )

            Box(modifier = Modifier.fillMaxSize()) {
                if (ui.isLoading && ui.snapshot.expenses.isEmpty()) {
                    DefterdarLoadingSkeleton()
                } else {
                    Crossfade(
                        targetState = ui.activeTab,
                        animationSpec = DefterdarMotion.tabSpec(reducedMotion),
                        label = "tabCrossfade"
                    ) { tab ->
                        when (tab) {
                            DefterdarTab.OVERVIEW -> OverviewScreen(
                                snapshot = ui.snapshot,
                                privacyMode = ui.privacyMode,
                                isRefreshing = ui.isRefreshing,
                                onRefresh = { vm.refreshLedger(isPullRefresh = true) },
                                onOpenExpensesWithScope = { vm.openExpensesWithScope(it) },
                                onOpenAnalysis = { vm.selectTransactionsSubTab(2) },
                                onOpenBills = { vm.selectPaymentsSubTab(0) },
                                onOpenDebts = { vm.selectPaymentsSubTab(1) },
                                onAddTasOcagi = { vm.openEntryWithMode(1) },
                                dismissedClosingCycleEnd = ui.dismissedClosingCycleEnd,
                                onDismissClosing = { vm.dismissClosingBanner() }
                            )

                            DefterdarTab.TRANSACTIONS -> TransactionsHost(
                                selectedSubTab = ui.transactionsSubTab,
                                onSelectSubTab = { vm.selectTransactionsSubTab(it) },
                                expensesContent = {
                                    ExpensesScreen(
                                        snapshot = ui.snapshot,
                                        privacyMode = ui.privacyMode,
                                        initialScopeFilter = ui.initialExpenseScopeFilter,
                                        onScopeFilterConsumed = vm::consumeExpenseScopeFilter,
                                        isRefreshing = ui.isRefreshing,
                                        onRefresh = { vm.refreshLedger(isPullRefresh = true) },
                                        onToggleScope = { id ->
                                            scope.launch {
                                                if (DefterdarApi.toggleExpenseScope(id)) {
                                                    showFeedback("Ortak / Şahsi kapsamı güncellendi.")
                                                    vm.refreshLedger()
                                                } else {
                                                    showFeedback(DefterdarApi.errorOr("Bu kalem kilitli veya değiştirilemedi."))
                                                }
                                            }
                                        },
                                        onUpdateExpense = { id, date, merchant, name, cat, qty, total, expScope, payment ->
                                            val ok = DefterdarApi.updateExpense(id, date, merchant, name, cat, qty, total, expScope, payment)
                                            if (ok) {
                                                showFeedback("Harcama güncellendi.")
                                                vm.refreshLedger()
                                            } else {
                                                showFeedback(DefterdarApi.errorOr("Harcama güncellenemedi."))
                                            }
                                            ok
                                        },
                                        onDelete = { id ->
                                            scope.launch {
                                                if (DefterdarApi.deleteExpense(id)) {
                                                    showFeedback("Harcama silindi.")
                                                    vm.refreshLedger()
                                                } else {
                                                    showFeedback(DefterdarApi.errorOr("Harcama silinemedi."))
                                                }
                                            }
                                        },
                                        onGoEntry = { vm.openEntryWithMode(1) }
                                    )
                                },
                                incomesContent = {
                                    IncomesAndDeductionsSection(
                                        snapshot = ui.snapshot,
                                        privacyMode = ui.privacyMode,
                                        isRefreshing = ui.isRefreshing,
                                        onRefresh = { vm.refreshLedger(isPullRefresh = true) },
                                        onAddIncomeClick = { vm.openEntryWithMode(3) },
                                        onEditRecord = { path, body -> editRecord(path, body) },
                                        onDeleteIncome = { id ->
                                            scope.launch {
                                                if (DefterdarApi.deleteIncome(id)) {
                                                    showFeedback("Gelir kaydı silindi.")
                                                    vm.refreshLedger()
                                                } else {
                                                    showFeedback(DefterdarApi.errorOr("Gelir kaydı silinemedi."))
                                                }
                                            }
                                        },
                                        onDeleteDeduction = { id ->
                                            scope.launch {
                                                if (DefterdarApi.deleteBankDeduction(id)) {
                                                    showFeedback("Banka kesintisi silindi.")
                                                    vm.refreshLedger()
                                                } else {
                                                    showFeedback(DefterdarApi.errorOr("Banka kesintisi silinemedi."))
                                                }
                                            }
                                        }
                                    )
                                },
                                analysisContent = {
                                    AnalysisSection(
                                        snapshot = ui.snapshot,
                                        privacyMode = ui.privacyMode
                                    )
                                }
                            )

                            DefterdarTab.PAYMENTS -> PaymentsHost(
                                selectedSubTab = ui.paymentsSubTab,
                                onSelectSubTab = { vm.selectPaymentsSubTab(it) },
                                billsContent = {
                                    BillsScreen(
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
                                                    showFeedback(DefterdarApi.errorOr("Aidat ödenemedi."))
                                                }
                                            }
                                        },
                                        onDeleteAidat = { id ->
                                            scope.launch {
                                                if (DefterdarApi.deleteAidat(id)) {
                                                    showFeedback("Aidat kaydı silindi.")
                                                    vm.refreshLedger()
                                                } else {
                                                    showFeedback(DefterdarApi.errorOr("Aidat kaydı silinemedi."))
                                                }
                                            }
                                        },
                                        onAddAidatClick = { vm.openEntryWithMode(5) },
                                        onEditRecord = { path, body -> editRecord(path, body) }
                                    )
                                },
                                debtsContent = {
                                    DebtsScreen(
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
                                                    showFeedback(DefterdarApi.errorOr("Borç kaydı silinemedi."))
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
                                                    showFeedback(DefterdarApi.errorOr("Kart borcu silinemedi."))
                                                }
                                            }
                                        },
                                        onAddDebtClick = { vm.openEntryWithMode(4) },
                                        onAddCardClick = { vm.openEntryWithMode(6) },
                                        onEditRecord = { path, body -> editRecord(path, body) },
                                        onAddSettlement = { cycleStart, amount, notes, fromUser, toUser ->
                                            val ok = DefterdarApi.addSettlement(cycleStart = cycleStart, amount = amount, fromUser = fromUser, toUser = toUser, notes = notes)
                                            if (ok) {
                                                showFeedback("Mahsuplaşma kaydı eklendi.")
                                                vm.refreshLedger()
                                            }
                                            ok
                                        }
                                    )
                                }
                            )

                            DefterdarTab.MORE -> MoreHost(
                                planningContent = {
                                    PlanningSection(
                                        snapshot = ui.snapshot,
                                        privacyMode = ui.privacyMode,
                                        onCreateGoal = { title, target, current, targetDate ->
                                            val ok = DefterdarApi.createGoal(title, target, current, targetDate)
                                            showFeedback(if (ok) "Hedef oluşturuldu." else DefterdarApi.errorOr("Hedef oluşturulamadı."))
                                            if (ok) vm.refreshLedger()
                                            ok
                                        },
                                        onAddGoalProgress = { goalId, addAmt ->
                                            val ok = DefterdarApi.addGoalProgress(goalId, addAmt)
                                            showFeedback(if (ok) "Birikim eklendi." else DefterdarApi.errorOr("Birikim eklenemedi."))
                                            if (ok) vm.refreshLedger()
                                            ok
                                        },
                                        onDeleteGoal = { goalId ->
                                            val ok = DefterdarApi.deleteGoal(goalId)
                                            showFeedback(if (ok) "Hedef silindi." else DefterdarApi.errorOr("Hedef silinemedi."))
                                            if (ok) vm.refreshLedger()
                                            ok
                                        },
                                        onSaveBudgets = { b ->
                                            val ok = DefterdarApi.updateBudgets(b)
                                            if (ok) { showFeedback("Bütçe limitleri kaydedildi."); vm.refreshLedger() }
                                            ok
                                        },
                                        onApplyRecurring = { id, amount, date ->
                                            val ok = DefterdarApi.applyRecurring(id, amount, date)
                                            if (ok) { showFeedback("Tekrarlayan işlem eklendi."); vm.refreshLedger() }
                                            ok
                                        },
                                        onDeleteRecurring = { id ->
                                            val ok = DefterdarApi.deleteRecurring(id)
                                            showFeedback(if (ok) "Tekrarlayan işlem silindi." else DefterdarApi.errorOr("Silinemedi."))
                                            if (ok) vm.refreshLedger()
                                            ok
                                        }
                                    )
                                },
                                reportsContent = {
                                    ReportsSection(snapshot = ui.snapshot)
                                },
                                ratesContent = {
                                    RatesSection(
                                        snapshot = ui.snapshot,
                                        privacyMode = ui.privacyMode,
                                        onUpdateGoldPrices = { g24, g22, cey, yar, tam, cum, usd, eur ->
                                            val ok = DefterdarApi.updateGoldPrices(g24, g22, cey, yar, tam, cum, usd, eur)
                                            if (ok) { showFeedback("Altın & döviz kurları güncellendi."); vm.refreshLedger() }
                                            ok
                                        }
                                    )
                                },
                                mealsContent = {
                                    MealsSection(
                                        snapshot = ui.snapshot,
                                        privacyMode = ui.privacyMode
                                    )
                                },
                                settingsSectionContent = { settingsSection ->
                                    SettingsScreen(
                                        initial = ui.snapshot.settings,
                                        section = settingsSection,
                                        onSave = { updated ->
                                            scope.launch {
                                                if (DefterdarApi.updateSettings(updated)) {
                                                    showFeedback("Ayarlar kaydedildi.")
                                                    vm.refreshLedger()
                                                } else {
                                                    showFeedback(DefterdarApi.errorOr("Ayarlar kaydedilemedi."))
                                                }
                                            }
                                        },
                                        onAddCategory = { grp, name ->
                                            scope.launch {
                                                if (DefterdarApi.addCategory(grp, name)) {
                                                    showFeedback("\"$name\" kategorisi eklendi.")
                                                    vm.refreshLedger()
                                                } else {
                                                    showFeedback(DefterdarApi.errorOr("Kategori eklenemedi."))
                                                }
                                            }
                                        },
                                        onReset = {
                                            scope.launch {
                                                if (DefterdarApi.resetSettings()) {
                                                    showFeedback("Ayarlar varsayılanlara sıfırlandı.")
                                                    vm.refreshLedger()
                                                } else {
                                                    showFeedback(DefterdarApi.errorOr("Sıfırlama başarısız."))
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
                                                    showFeedback(DefterdarApi.errorOr("Geçersiz JSON dosyası."))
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
                            )
                        }
                    }
                }
                // Bildirim üstte: alttaki Kaydet/Sil düğmelerini kapatıp dokunuşu yutmasın
                SnackbarHost(snackbarHostState, modifier = Modifier.align(Alignment.TopCenter))
            }
        }
    }

    // + Hızlı Ekleme Paneli (taslak addDraft içinde saklanır; kayıt sürerken kapanmaz ve kayıt panel ömründen bağımsız tamamlanır)
    if (ui.isAddSheetOpen) {
        val addSheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
            confirmValueChange = { next -> !(addDraft.isSaving && next == SheetValue.Hidden) }
        )
        ModalBottomSheet(
            onDismissRequest = { if (!addDraft.isSaving) vm.closeAddSheet() },
            sheetState = addSheetState,
            containerColor = DefterdarColors.SurfaceCard,
            shape = DefterdarCorners.TopSheetShape
        ) {
            SheetSpringEnter(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.90f)
                    .imePadding()
            ) {
                AddPanelSheet(
                    snapshot = ui.snapshot,
                    draft = addDraft,
                    saveScope = scope,
                    onSaved = { msg ->
                        vm.closeAddSheet()
                        showFeedback(msg)
                        vm.refreshOutboxCount()
                        vm.refreshLedger()
                    }
                )
            }
        }
    }

    if (showCycleSheet) {
        CyclePickerSheet(
            cycles = ui.snapshot.availableCycles,
            activeCycleStart = ui.snapshot.cycleStart,
            onSelectCycle = { start ->
                showCycleSheet = false
                vm.selectCycle(start)
            },
            onDismiss = { showCycleSheet = false }
        )
    }

    if (showUpdateSheet) {
        UpdateSheet(
            status = ui.updateStatus,
            onDismiss = {
                if (ui.updateStatus.phase != UpdatePhase.DOWNLOADING && ui.updateStatus.phase != UpdatePhase.VERIFYING) {
                    showUpdateSheet = false
                }
            },
            onCheckAgain = { vm.checkForUpdates(force = true, onMessage = { showFeedback(it) }) },
            onStartOrInstall = { vm.startOrInstallUpdate(context) { showFeedback(it) } },
            onCancelDownload = { vm.cancelUpdateDownload() }
        )
    }
}
