package com.example.defterdar.ui.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.defterdar.BuildConfig
import com.example.defterdar.data.DefterdarApi
import com.example.defterdar.data.LedgerParseException
import com.example.defterdar.data.LedgerCache
import com.example.defterdar.data.LedgerSnapshot
import com.example.defterdar.data.OfflineOutbox
import com.example.defterdar.ui.currentCycleWindow
import com.example.defterdar.ui.ClosingBannerStore
import com.example.defterdar.ui.SettlementBalance
import com.example.defterdar.ui.formatMoney
import com.example.defterdar.ui.shouldRefreshCycle
import com.example.defterdar.ui.shouldResetCycleSelection
import com.example.defterdar.ui.todayIso
import com.example.defterdar.ui.selectedCycleOrAutomatic
import com.example.defterdar.update.AppReleaseInfo
import com.example.defterdar.update.NotificationHelper
import com.example.defterdar.update.UpdateManager
import com.example.defterdar.update.UpdatePhase
import com.example.defterdar.update.UpdaterStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class DefterdarTab {
    OVERVIEW,
    TRANSACTIONS,
    PAYMENTS,
    MORE
}

internal fun isCycleRequestForDifferentSnapshot(
    requestedCycleStart: String?,
    displayedCycleStart: String,
    automaticCycleStart: String?
): Boolean {
    val targetCycleStart = requestedCycleStart?.takeIf { it.isNotBlank() }
        ?: automaticCycleStart?.takeIf { it.isNotBlank() }
    return targetCycleStart != null && targetCycleStart != displayedCycleStart
}

data class DefterdarUiState(
    val isCheckingAuth: Boolean = true,
    val isUnlocked: Boolean = false,
    val privacyMode: Boolean = false,
    val privacyInitialized: Boolean = false,
    val activeTab: DefterdarTab = DefterdarTab.OVERVIEW,
    val transactionsSubTab: Int = 0, // 0=Giderler, 1=Analiz
    val paymentsSubTab: Int = 0, // 0=Faturalar, 1=Borçlar
    val isAddSheetOpen: Boolean = false,
    val selectedCycleStart: String? = null,
    val initialExpenseScopeFilter: String = "",
    val initialEntryMode: Int = 0,
    val entryModeVersion: Int = 0,
    val snapshot: LedgerSnapshot = LedgerSnapshot(),
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null,
    val isOfflinePreview: Boolean = false,
    val offlineCachedAtMs: Long = 0L,
    val pendingOutboxCount: Int = 0,
    val rejectedOutboxCount: Int = 0,
    val rejectedOutboxMessage: String? = null,
    val outboxWarning: String? = null,
    val dismissedClosingCycleEnd: String? = null,
    val updateStatus: UpdaterStatus = UpdaterStatus()
) {
    val availableUpdate: AppReleaseInfo?
        get() = updateStatus.release?.takeIf { UpdateManager.isUpdateAvailable(it) }

    val isCheckingUpdate: Boolean
        get() = updateStatus.phase == UpdatePhase.CHECKING
}

/** Başka kullanıcı giriş yaptıysa önceki kullanıcının ekrandaki verisini bırakmaz. */
internal fun stateForUser(state: DefterdarUiState, userId: String): DefterdarUiState =
    if (state.snapshot.viewerUserId == userId) state
    else state.copy(
        snapshot = LedgerSnapshot(viewerUserId = userId),
        selectedCycleStart = null,
        privacyInitialized = false,
        isOfflinePreview = false,
        offlineCachedAtMs = 0L,
        initialExpenseScopeFilter = "",
        pendingOutboxCount = 0,
        rejectedOutboxCount = 0,
        rejectedOutboxMessage = null
    )

/** Önbellek yalnız aynı kullanıcıya ve güncel döneme aittir; başka dönem seçiliyken gösterilmez. */
internal fun isCacheUsable(cached: LedgerSnapshot, userId: String, requestedCycleStart: String?): Boolean =
    cached.viewerUserId == userId && (requestedCycleStart.isNullOrBlank() || cached.cycleStart == requestedCycleStart)

class DefterdarViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(DefterdarUiState())
    val uiState: StateFlow<DefterdarUiState> = _uiState.asStateFlow()

    private var backgroundTimestampMs: Long = 0L
    private var appContext: Context? = null
    private var updateDownloadJob: Job? = null
    private var ledgerRequestId = 0L
    private var selectionMadeInCycle: String? = null

    fun initCacheContext(context: Context) {
        if (appContext == null) {
            appContext = context.applicationContext
            _uiState.update { it.copy(dismissedClosingCycleEnd = ClosingBannerStore.dismissedCycleEnd(context)) }
            refreshOutboxCount()
        }
    }

    /** Dönem başı uyarısını bu dönem için kapatır; yeni dönemde yeniden çıkar. */
    fun dismissClosingBanner() {
        val ctx = appContext ?: return
        val cycleEnd = _uiState.value.snapshot.previousClosing?.cycleEnd?.takeIf { it.isNotBlank() } ?: return
        ClosingBannerStore.dismiss(ctx, cycleEnd)
        _uiState.update { it.copy(dismissedClosingCycleEnd = cycleEnd) }
    }

    fun dismissOutboxWarning() {
        _uiState.update { it.copy(outboxWarning = null) }
    }

    fun refreshOutboxCount() {
        val ctx = appContext ?: return
        viewModelScope.launch { guardOutbox {
            val cnt = OfflineOutbox.count(ctx)
            val rejected = OfflineOutbox.rejectedCount(ctx)
            val rejectionMessage = OfflineOutbox.rejectedMessage(ctx)
            val warning = OfflineOutbox.consumeCorruptWarning(ctx)
            _uiState.update {
                it.copy(
                    pendingOutboxCount = cnt,
                    rejectedOutboxCount = rejected,
                    rejectedOutboxMessage = rejectionMessage,
                    outboxWarning = warning ?: it.outboxWarning
                )
            }
        } }
    }

    fun flushOutboxNow(onMessage: (String) -> Unit) {
        val ctx = appContext ?: return
        viewModelScope.launch { guardOutbox {
            val result = OfflineOutbox.flush(ctx)
            val warning = OfflineOutbox.consumeCorruptWarning(ctx)
            val rejectionMessage = result.rejectionMessage ?: OfflineOutbox.rejectedMessage(ctx)
            _uiState.update {
                it.copy(
                    pendingOutboxCount = result.retryableCount,
                    rejectedOutboxCount = result.rejectedCount,
                    rejectedOutboxMessage = rejectionMessage,
                    outboxWarning = warning ?: it.outboxWarning
                )
            }
            if (result.sent > 0) refreshLedger()
            val messages = mutableListOf<String>()
            if (result.sent > 0) {
                messages.add("${result.sent} çevrimdışı harcama sunucuya aktarıldı.")
            }
            if (warning != null) {
                messages.add(warning)
            }
            if (result.rejectionMessage != null) {
                messages.add("Harcama kalıcı olarak reddedildi: ${result.rejectionMessage}. Kayıt cihazda korundu.")
            } else if (result.sent == 0 && result.retryableCount > 0) {
                messages.add("Sunucuya ulaşılamadı; ${result.retryableCount} kayıt yeniden denenecek.")
            } else if (result.sent == 0 && result.rejectedCount > 0) {
                messages.add("${result.rejectedCount} harcama kalıcı olarak reddedildi; uygulama bunları yeniden denemeyecek.")
            }
            if (messages.isNotEmpty()) onMessage(messages.joinToString(" "))
        } }
    }

    /** Kuyruk dosyası okunamaz/yazılamazsa uygulama kapanmaz, uyarı gösterilir. */
    private suspend fun guardOutbox(action: suspend () -> Unit) {
        try {
            action()
        } catch (e: java.io.IOException) {
            _uiState.update { it.copy(outboxWarning = "Çevrimdışı kuyruk okunamadı veya yazılamadı.") }
        }
    }

    fun checkInitialAuth() {
        viewModelScope.launch {
            _uiState.update { it.copy(isCheckingAuth = true) }
            val res = DefterdarApi.fetchAuthStatus()
            res.onSuccess { status ->
                val canEnter = !status.lockEnabled || status.authenticated
                _uiState.update {
                    it.copy(
                        isCheckingAuth = false,
                        isUnlocked = canEnter,
                        privacyMode = if (!it.privacyInitialized) status.privacyModeDefault else it.privacyMode,
                        privacyInitialized = true
                    )
                }
                if (canEnter) {
                    refreshLedger()
                    checkForUpdates(force = false)
                }
            }.onFailure {
                _uiState.update { it.copy(isCheckingAuth = false, isUnlocked = false) }
            }
        }
    }

    fun onUnlockSuccess() {
        val userId = DefterdarApi.currentUserId
        if (_uiState.value.snapshot.viewerUserId != userId) selectionMadeInCycle = null
        _uiState.update { stateForUser(it, userId).copy(isUnlocked = true, errorMessage = null) }
        refreshLedger()
        checkForUpdates(force = false)
    }

    fun checkForUpdates(
        force: Boolean = false,
        onFound: (() -> Unit)? = null,
        onMessage: ((String) -> Unit)? = null
    ) {
        val currentPhase = _uiState.value.updateStatus.phase
        if (currentPhase == UpdatePhase.DOWNLOADING || currentPhase == UpdatePhase.VERIFYING) {
            onFound?.invoke()
            return
        }
        viewModelScope.launch {
            _uiState.update { st ->
                st.copy(
                    updateStatus = st.updateStatus.copy(
                        phase = UpdatePhase.CHECKING,
                        message = ""
                    )
                )
            }
            val res = UpdateManager.fetchLatestRelease(DefterdarApi.baseUrl, force = force)
            val nowMs = System.currentTimeMillis()
            res.onSuccess { info ->
                val hasNew = UpdateManager.isUpdateAvailable(info)
                if (hasNew) {
                    val cachedApk = appContext?.let { UpdateManager.getCachedVerifiedApk(it, info) }
                    _uiState.update { st ->
                        st.copy(
                            updateStatus = UpdaterStatus(
                                phase = if (cachedApk != null) UpdatePhase.READY_TO_INSTALL else UpdatePhase.AVAILABLE,
                                release = info,
                                progress = if (cachedApk != null) 1f else 0f,
                                downloadedBytes = cachedApk?.length() ?: 0L,
                                totalBytes = info.apkSize.takeIf { it > 0L } ?: (cachedApk?.length() ?: 0L),
                                apkFile = cachedApk,
                                message = if (cachedApk != null) "APK indirildi ve kuruluma hazır." else "",
                                lastCheckedAtMs = nowMs
                            )
                        )
                    }
                    onFound?.invoke()
                    onMessage?.invoke("Yeni sürüm bulundu: v${info.versionName}")
                } else {
                    val msg = "Defterdar güncel (v${BuildConfig.VERSION_NAME})."
                    _uiState.update { st ->
                        st.copy(
                            updateStatus = UpdaterStatus(
                                phase = UpdatePhase.UP_TO_DATE,
                                release = null,
                                message = msg,
                                lastCheckedAtMs = nowMs
                            )
                        )
                    }
                    onMessage?.invoke(msg)
                }
            }.onFailure { err ->
                val msg = err.message ?: "Güncelleme kontrolü başarısız."
                _uiState.update { st ->
                    st.copy(
                        updateStatus = st.updateStatus.copy(
                            phase = UpdatePhase.ERROR,
                            message = msg,
                            lastCheckedAtMs = nowMs
                        )
                    )
                }
                onMessage?.invoke(msg)
            }
        }
    }

    fun startOrInstallUpdate(context: Context, onFeedback: (String) -> Unit) {
        val st = _uiState.value.updateStatus
        val rel = st.release
        if (rel == null || !UpdateManager.isUpdateAvailable(rel)) {
            checkForUpdates(force = true, onMessage = onFeedback)
            return
        }
        if (st.phase == UpdatePhase.DOWNLOADING || st.phase == UpdatePhase.VERIFYING) {
            return
        }

        if (!UpdateManager.canRequestPackageInstalls(context)) {
            val msg = "Kurulum için önce Defterdar'a 'Bilinmeyen uygulamaları yükle' iznini açın."
            _uiState.update { cur ->
                cur.copy(
                    updateStatus = cur.updateStatus.copy(
                        phase = UpdatePhase.NEEDS_INSTALL_PERMISSION,
                        message = msg
                    )
                )
            }
            onFeedback(msg)
            UpdateManager.openInstallPermissionSettings(context)
            return
        }

        val readyFile = st.apkFile?.takeIf { it.isFile }
            ?: UpdateManager.getCachedVerifiedApk(context, rel)
        if (readyFile != null) {
            _uiState.update { cur ->
                cur.copy(
                    updateStatus = cur.updateStatus.copy(
                        phase = UpdatePhase.READY_TO_INSTALL,
                        apkFile = readyFile,
                        progress = 1f,
                        message = "APK doğrulandı ve kuruluma hazır."
                    )
                )
            }
            UpdateManager.launchApkInstaller(context, readyFile).onFailure { err ->
                val errMsg = err.message ?: "Kurulum başlatılamadı."
                _uiState.update { cur ->
                    cur.copy(updateStatus = cur.updateStatus.copy(phase = UpdatePhase.ERROR, message = errMsg))
                }
                onFeedback(errMsg)
            }
            return
        }

        updateDownloadJob?.cancel()
        updateDownloadJob = viewModelScope.launch {
            _uiState.update { cur ->
                cur.copy(
                    updateStatus = cur.updateStatus.copy(
                        phase = UpdatePhase.DOWNLOADING,
                        progress = 0f,
                        downloadedBytes = 0L,
                        totalBytes = rel.apkSize,
                        apkFile = null,
                        message = ""
                    )
                )
            }
            val res = UpdateManager.downloadApk(
                context = context,
                baseUrl = DefterdarApi.baseUrl,
                release = rel,
                onProgress = { p, dl, tot ->
                    _uiState.update { cur ->
                        cur.copy(
                            updateStatus = cur.updateStatus.copy(
                                phase = UpdatePhase.DOWNLOADING,
                                progress = p,
                                downloadedBytes = dl,
                                totalBytes = tot
                            )
                        )
                    }
                },
                onVerifying = {
                    _uiState.update { cur ->
                        cur.copy(
                            updateStatus = cur.updateStatus.copy(
                                phase = UpdatePhase.VERIFYING,
                                progress = 1f,
                                message = "APK bütünlüğü ve imza doğrulanıyor..."
                            )
                        )
                    }
                }
            )

            res.onSuccess { file ->
                _uiState.update { cur ->
                    cur.copy(
                        updateStatus = cur.updateStatus.copy(
                            phase = UpdatePhase.READY_TO_INSTALL,
                            progress = 1f,
                            downloadedBytes = file.length(),
                            totalBytes = file.length(),
                            apkFile = file,
                            message = "APK doğrulandı ve kuruluma hazır."
                        )
                    )
                }
                if (UpdateManager.canRequestPackageInstalls(context)) {
                    UpdateManager.launchApkInstaller(context, file).onFailure { err ->
                        val errMsg = err.message ?: "Kurulum başlatılamadı."
                        _uiState.update { cur ->
                            cur.copy(updateStatus = cur.updateStatus.copy(phase = UpdatePhase.ERROR, message = errMsg))
                        }
                        onFeedback(errMsg)
                    }
                }
            }.onFailure { err ->
                if (err is CancellationException) return@onFailure
                val errMsg = err.message ?: "APK indirilemedi."
                _uiState.update { cur ->
                    cur.copy(
                        updateStatus = cur.updateStatus.copy(
                            phase = UpdatePhase.ERROR,
                            progress = 0f,
                            downloadedBytes = 0L,
                            apkFile = null,
                            message = errMsg
                        )
                    )
                }
                onFeedback(errMsg)
            }
        }
    }

    fun cancelUpdateDownload() {
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        _uiState.update { cur ->
            val rel = cur.updateStatus.release
            val hasRel = rel != null && UpdateManager.isUpdateAvailable(rel)
            cur.copy(
                updateStatus = cur.updateStatus.copy(
                    phase = if (hasRel) UpdatePhase.AVAILABLE else UpdatePhase.IDLE,
                    progress = 0f,
                    downloadedBytes = 0L,
                    apkFile = null,
                    message = ""
                )
            )
        }
    }

    fun onResumeCheckInstallPermission(context: Context, onFeedback: (String) -> Unit) {
        if (_uiState.value.updateStatus.phase == UpdatePhase.NEEDS_INSTALL_PERMISSION &&
            UpdateManager.canRequestPackageInstalls(context)
        ) {
            startOrInstallUpdate(context, onFeedback)
        }
    }

    fun lockNow() {
        viewModelScope.launch {
            DefterdarApi.logout()
            _uiState.update { it.copy(isUnlocked = false) }
        }
    }

    fun onAppBackgrounded() {
        backgroundTimestampMs = System.currentTimeMillis()
    }

    fun onAppForegrounded() {
        val state = _uiState.value
        if (!state.isUnlocked || backgroundTimestampMs == 0L) return
        val elapsedMs = System.currentTimeMillis() - backgroundTimestampMs
        val timeoutMs = state.snapshot.settings.autoLockMinutes.coerceIn(1, 60) * 60_000L
        backgroundTimestampMs = 0L
        if (state.snapshot.settings.lockEnabled && elapsedMs >= timeoutMs) {
            lockNow()
        } else if (state.selectedCycleStart != null) {
            // Uygulama yeniden açılınca eski dönem seçimi takılı kalmasın
            resetToCurrentCycle()
        } else {
            refreshLedger()
        }
    }

    fun togglePrivacy() {
        val nextPrivacy = !_uiState.value.privacyMode
        _uiState.update { it.copy(privacyMode = nextPrivacy) }
        appContext?.let { com.example.defterdar.widget.DefterdarWidgetProvider.setPrivacy(it, nextPrivacy) }
    }

    fun selectTab(tab: DefterdarTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun selectTransactionsSubTab(subTab: Int) {
        _uiState.update { it.copy(activeTab = DefterdarTab.TRANSACTIONS, transactionsSubTab = subTab.coerceIn(0, 2)) }
    }

    fun selectPaymentsSubTab(subTab: Int) {
        _uiState.update { it.copy(activeTab = DefterdarTab.PAYMENTS, paymentsSubTab = subTab.coerceIn(0, 1)) }
    }

    fun openExpensesWithScope(scope: String) {
        _uiState.update {
            it.copy(
                activeTab = DefterdarTab.TRANSACTIONS,
                transactionsSubTab = 0,
                initialExpenseScopeFilter = scope
            )
        }
    }

    fun consumeExpenseScopeFilter() {
        _uiState.update { it.copy(initialExpenseScopeFilter = "") }
    }

    fun consumeEntryMode() {
        _uiState.update { it.copy(entryModeVersion = 0) }
    }

    fun openAddSheet() {
        _uiState.update { it.copy(isAddSheetOpen = true) }
    }

    fun openEntryWithMode(mode: Int) {
        _uiState.update {
            it.copy(
                isAddSheetOpen = true,
                initialEntryMode = mode.coerceIn(0, 7),
                entryModeVersion = it.entryModeVersion + 1
            )
        }
    }

    fun closeAddSheet() {
        _uiState.update { it.copy(isAddSheetOpen = false) }
    }

    fun selectCycle(cycleStart: String?) {
        val selected = selectedCycleOrAutomatic(cycleStart, _uiState.value.snapshot.availableCycles)
        selectionMadeInCycle = selected?.let {
            currentCycleWindow(todayIso(), _uiState.value.snapshot.settings.cycleStartDay)?.start
        }
        _uiState.update { it.copy(selectedCycleStart = selected) }
        refreshLedger(cycleStart = selected)
    }

    /** Eski dönem seçimini bırakıp bugünün dönemine (otomatik mod) döner. */
    fun resetToCurrentCycle() {
        selectionMadeInCycle = null
        _uiState.update { it.copy(selectedCycleStart = null) }
        refreshLedger(cycleStart = null)
    }

    /** Dakikalık dönem kontrolü: yeni dönem başladıysa seçimi sıfırlar veya veriyi yeniler. */
    fun onCycleTick(today: String = todayIso()) {
        val state = _uiState.value
        if (!state.isUnlocked) return
        val startDay = state.snapshot.settings.cycleStartDay
        if (state.selectedCycleStart != null) {
            val todayStart = currentCycleWindow(today, startDay)?.start
            if (shouldResetCycleSelection(state.selectedCycleStart, selectionMadeInCycle, todayStart)) {
                resetToCurrentCycle()
            }
        } else if (shouldRefreshCycle(today, null, state.snapshot.cycleStart, state.snapshot.cycleEnd)) {
            refreshLedger()
        }
    }

    fun refreshLedger(isPullRefresh: Boolean = false, cycleStart: String? = _uiState.value.selectedCycleStart) {
        val requestId = ++ledgerRequestId
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = !isPullRefresh && it.snapshot.expenses.isEmpty(),
                    isRefreshing = isPullRefresh,
                    errorMessage = null
                )
            }
            val ctxBefore = appContext
            if (ctxBefore != null) try {
                val result = OfflineOutbox.flush(ctxBefore)
                val warning = OfflineOutbox.consumeCorruptWarning(ctxBefore)
                val rejectionMessage = result.rejectionMessage ?: OfflineOutbox.rejectedMessage(ctxBefore)
                _uiState.update {
                    it.copy(
                        pendingOutboxCount = result.retryableCount,
                        rejectedOutboxCount = result.rejectedCount,
                        rejectedOutboxMessage = rejectionMessage,
                        outboxWarning = warning ?: it.outboxWarning
                    )
                }
            } catch (e: java.io.IOException) {
                _uiState.update { it.copy(outboxWarning = "Çevrimdışı kuyruk okunamadı veya yazılamadı.") }
            }
            if (requestId != ledgerRequestId) return@launch
            val res = DefterdarApi.fetchLedger(cycleStart)
            if (requestId != ledgerRequestId) return@launch
            res.onSuccess { snap ->
                val raw = DefterdarApi.lastRawLedgerJson
                val ctx = appContext
                ctx?.getSharedPreferences("defterdar_prefs", android.content.Context.MODE_PRIVATE)
                    ?.edit()?.putBoolean(com.example.defterdar.ui.KEY_USER2_ENABLED, snap.user2Enabled)?.apply()
                if (cycleStart.isNullOrBlank() && ctx != null && !raw.isNullOrBlank()) {
                    LedgerCache.save(ctx, raw)
                }
                if (ctx != null && snap.showMorningClosingBanner && snap.previousClosing != null) {
                    val prev = snap.previousClosing
                    val cur = snap.settings.currency
                    val hide = _uiState.value.let { if (it.privacyInitialized) it.privacyMode else snap.settings.privacyModeDefault }
                    NotificationHelper.maybeShowCycleClosingNotification(
                        context = ctx,
                        cycleLabel = prev.cycleLabel,
                        totalText = formatMoney(prev.cycleTotal, hide, cur),
                        ortakHalfText = "${formatMoney(SettlementBalance.amount(prev.settlementNet), hide, cur)} (${SettlementBalance.directionLabel(prev.settlementNet, snap.user1Name, snap.user2Name)})"
                    )
                }
                var effectivePrivacy = _uiState.value.privacyMode
                _uiState.update { st ->
                    effectivePrivacy = if (!st.privacyInitialized) snap.settings.privacyModeDefault else st.privacyMode
                    st.copy(
                        snapshot = snap,
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = null,
                        isOfflinePreview = false,
                        privacyMode = effectivePrivacy,
                        privacyInitialized = true
                    )
                }
                if (cycleStart.isNullOrBlank() && ctx != null) {
                    com.example.defterdar.widget.DefterdarWidgetProvider.saveAndRefresh(
                        context = ctx,
                        balance = snap.walletBalance,
                        currency = snap.settings.currency,
                        cycleLabel = snap.cycleLabel,
                        privacyMode = effectivePrivacy
                    )
                }
            }.onFailure { err ->
                if (err.message == "LOCKED") {
                    _uiState.update { it.copy(isUnlocked = false, isLoading = false, isRefreshing = false) }
                } else {
                    val state = _uiState.value
                    val automaticCycleStart = state.snapshot.availableCycles.firstOrNull { it.isCurrent }?.start
                    if (err is LedgerParseException) {
                        // Sunucuya ulaşıldı ama yanıt bozuk: çevrimdışı önizleme gibi gösterme
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                isRefreshing = false,
                                isOfflinePreview = false,
                                errorMessage = "Sunucu yanıtı okunamadı; ekrandaki veri güncel olmayabilir. Yeniden deneyin."
                            )
                        }
                    } else if (isCycleRequestForDifferentSnapshot(cycleStart, state.snapshot.cycleStart, automaticCycleStart)) {
                        _uiState.update {
                            it.copy(
                                selectedCycleStart = selectedCycleOrAutomatic(
                                    state.snapshot.cycleStart,
                                    state.snapshot.availableCycles
                                ),
                                isLoading = false,
                                isRefreshing = false,
                                isOfflinePreview = false,
                                errorMessage = "Seçilen dönem yüklenemedi; önceki dönem ekranda korunuyor. Yeniden deneyin."
                            )
                        }
                    } else {
                        val cached = appContext?.let { LedgerCache.load(it) }
                            ?.takeIf { isCacheUsable(it.snapshot, DefterdarApi.currentUserId, cycleStart) }
                        if (cached != null) {
                            _uiState.update { st ->
                                st.copy(
                                    snapshot = if (st.snapshot.expenses.isEmpty()) cached.snapshot else st.snapshot,
                                    isLoading = false,
                                    isRefreshing = false,
                                    isOfflinePreview = true,
                                    offlineCachedAtMs = cached.savedAtMs,
                                    errorMessage = null
                                )
                            }
                        } else {
                            _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    isRefreshing = false,
                                    isOfflinePreview = false,
                                    errorMessage = err.message ?: "Veriler alınamadı"
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
