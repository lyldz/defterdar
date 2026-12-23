package com.example.defterdar.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.DataOutputStream
import java.io.InputStreamReader
import java.net.CookieHandler
import java.net.CookieManager
import java.net.CookiePolicy
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

data class CategoryGroup(
    val id: String,
    val name: String,
    val icon: String,
    val colorHex: String,
    val cycleTotal: Double,
    val subcategories: List<String>,
    /** Dönemlik bütçe limiti; 0 = limit yok. */
    val budget: Double = 0.0
)

data class RecurringItem(
    val id: String,
    val kind: String,          // expense | income | deduction
    val title: String,
    val amount: Double,
    val category: String,
    val doneThisCycle: Boolean
)

data class ExpenseItem(
    val id: String,
    val receiptId: String,
    val date: String,
    val merchant: String,
    val merchantTag: String,
    val itemName: String,
    val category: String,
    val quantity: Double = 1.0,
    val unitPrice: Double = 0.0,
    val totalPrice: Double,
    val paymentMethod: String,
    val expenseScope: String,
    val lockScope: Boolean,
    val isBag: Boolean,
    val isTasOcagi: Boolean,
    val groupId: String,
    val groupColor: String,
    val groupIcon: String,
    val notes: String = "",
    val receiptPhotoFilename: String = ""
)

data class AidatItem(
    val id: String,
    val monthLabel: String,
    val amount: Double,
    val status: String,
    val paidDate: String,
    val notes: String = ""
)

data class HandDebtItem(
    val id: String,
    val subtab: String,
    val creditor: String,
    val assetType: String,
    val originalAmount: Double = 0.0,
    val paidAmount: Double = 0.0,
    val remainingAmount: Double,
    val remainingTlValue: Double,
    /** Altın/döviz kuru girilmemişse true: TL karşılığı hesaplanamaz (0 TL değil, bilinmiyor). */
    val rateMissing: Boolean = false,
    val borrowDate: String,
    val notes: String = ""
)

data class CreditCardItem(
    val id: String,
    val bankName: String,
    val cardName: String,
    val statementDebt: Double = 0.0,
    val minPayment: Double = 0.0,
    val paidAmount: Double = 0.0,
    val remainingDebt: Double,
    val dueDate: String,
    /** Bu karta bağlı harcamaların seçili dönem toplamı. */
    val cycleSpend: Double = 0.0
)

data class IncomeItem(
    val id: String,
    val date: String,
    val category: String,
    val title: String,
    val amount: Double
)

data class BankDeductionItem(
    val id: String,
    val date: String,
    val category: String,
    val bankName: String,
    val title: String,
    val amount: Double
)

data class TasOcagiRecord(
    val id: String,
    val cycleLabel: String,
    val date: String,
    val merchant: String,
    val paymentMethod: String,
    val totalPrice: Double
)

data class MonthlyBillGroup(
    val monthKey: String,
    val monthLabel: String,
    val evTotal: Double,
    val vodafoneTotal: Double,
    val items: List<ExpenseItem>
)

data class AppSettings(
    val appName: String = "Defterdar",
    val currency: String = "TRY",
    val openingBalance: Double = 0.0,
    val monthlyAidatAmount: Double = 500.0,
    val privacyModeDefault: Boolean = false,
    val autoLockMinutes: Int = 3,
    val lockEnabled: Boolean = true,
    val cycleStartDay: Int = 15,
    val autoDailyBackup: Boolean = true,
    val autoClosingSnapshot: Boolean = true,
    val showMorningClosingBanner: Boolean = true,
    val enforceSpecialRules: Boolean = true,
    val defaultExpenseScope: String = "ortak",
    val defaultPaymentMethod: String = "Kredi Kartı",
    val sessionMaxAgeDays: Int = 7,
    val ocrAutoCrop: Boolean = true,
    val ocrAutoRotate: Boolean = true,
    val ocrTargetShortEdge: Int = 950,
    val defaultChartRange: String = "daily",
    val toastDurationMs: Int = 3800,
    val confirmBeforeDelete: Boolean = true
)

data class AuthStatus(
    val authenticated: Boolean = false,
    val lockEnabled: Boolean = true,
    val privacyModeDefault: Boolean = false,
    val autoLockMinutes: Int = 3,
    val currency: String = "TRY"
)

class LedgerParseException(cause: Throwable) : Exception("Sunucu yanıtı okunamadı", cause)

data class CycleOption(
    val start: String,
    val end: String,
    val label: String,
    val isCurrent: Boolean = false
)

data class PreviousClosing(
    val cycleLabel: String = "",
    val cycleEnd: String = "",
    val cycleTotal: Double = 0.0,
    val cycleOrtak: Double = 0.0,
    val cycleSahsi: Double = 0.0,
    val cycleIncome: Double = 0.0,
    /** Önceki dönemin sunucu net hesaplaşma borcu (settlement.net_balance). */
    val settlementNet: Double = 0.0
)

data class LedgerSnapshot(
    val cycleStart: String = "",
    val cycleEnd: String = "",
    val cycleLabel: String = "",
    val availableCycles: List<CycleOption> = emptyList(),
    val showMorningClosingBanner: Boolean = false,
    val previousClosing: PreviousClosing? = null,
    val walletInflow: Double = 0.0,
    val walletOutflow: Double = 0.0,
    val walletBalance: Double = 0.0,
    val carryoverBalance: Double = 0.0,
    val cycleBalance: Double = 0.0,
    val cardCycleSpend: Double = 0.0,
    val cycleOrtak: Double = 0.0,
    val cycleSahsi: Double = 0.0,
    val cycleIncome: Double = 0.0,
    val cycleDeductions: Double = 0.0,
    val cycleTotal: Double = 0.0,
    val tasOcagiCycle: Double = 0.0,
    val tasOcagiDone: Boolean = false,
    val tasOcagiAllTotal: Double = 0.0,
    val handDebtTl: Double = 0.0,
    val totalCcDebt: Double = 0.0,
    val totalDebtTl: Double = 0.0,
    val aidatUnpaidTl: Double = 0.0,
    val aidatUnpaidCount: Int = 0,
    val aidatPaidTl: Double = 0.0,
    val evBillsAll: Double = 0.0,
    val vodafoneAll: Double = 0.0,
    val totalBagCount: Int = 0,
    val totalBagCost: Double = 0.0,
    val gram24: Double = 6050.0,
    val gram22: Double = 5560.0,
    val ceyrek: Double = 10130.0,
    val yarim: Double = 20260.0,
    val tam: Double = 40520.0,
    val cumhuriyet: Double = 41500.0,
    val usd: Double = 50.63,
    val eur: Double = 55.50,
    val goldUpdatedAt: String = "",
    val groups: List<CategoryGroup> = emptyList(),
    val expenses: List<ExpenseItem> = emptyList(),
    val aidatList: List<AidatItem> = emptyList(),
    val handDebts: List<HandDebtItem> = emptyList(),
    val creditCards: List<CreditCardItem> = emptyList(),
    val incomes: List<IncomeItem> = emptyList(),
    val bankDeductions: List<BankDeductionItem> = emptyList(),
    val tasOcagiRecords: List<TasOcagiRecord> = emptyList(),
    val billsByMonth: List<MonthlyBillGroup> = emptyList(),
    val merchantTags: List<Pair<String, Double>> = emptyList(),
    val expenseCategories: List<String> = emptyList(),
    val incomeCategories: List<String> = emptyList(),
    val deductionCategories: List<String> = emptyList(),
    val handDebtSubtabs: List<String> = emptyList(),
    val settings: AppSettings = AppSettings(),
    /** Seçili dönemin gün gün harcama toplamı (artan tarih). */
    val dailyTotals: List<Pair<String, Double>> = emptyList(),
    /** Kategori kullanım sayısı (hızlı giriş sıralaması için). */
    val categoryUsage: Map<String, Int> = emptyMap(),
    val recurring: List<RecurringItem> = emptyList(),
    val hiddenCategories: List<String> = emptyList(),
    val settlements: List<SettlementItem> = emptyList(),
    /** Sunucunun net hesaplaşma borcu (settlement.net_balance): + 2. kullanıcı → 1., − 1. → 2., 0 denk. */
    val settlementNet: Double = 0.0,
    val user1Name: String = "1. Kullanıcı",
    val user2Name: String = "2. Kullanıcı",
    val user2Enabled: Boolean = false,
    val viewerUserId: String = "user_1",
    val goals: List<GoalItem> = emptyList()
) {
    val pickableExpenseCategories: List<String> get() = expenseCategories.filterNot { it in hiddenCategories }
    val pickableIncomeCategories: List<String> get() = incomeCategories.filterNot { it in hiddenCategories }
    val pickableDeductionCategories: List<String> get() = deductionCategories.filterNot { it in hiddenCategories }
}

data class GoalItem(
    val id: String = "",
    val title: String = "",
    val targetAmount: Double = 0.0,
    val currentAmount: Double = 0.0,
    val targetDate: String = ""
)

data class SettlementItem(
    val id: String = "",
    val cycleStart: String = "",
    val amount: Double = 0.0,
    val fromUser: String = "user_2",
    val toUser: String = "user_1",
    val date: String = "",
    val notes: String = ""
)

data class ParsedReceiptResult(
    val date: String,
    val merchant: String,
    val items: List<JSONObject>,
    val totalAmount: Double,
    val declaredTotal: Double = 0.0,
    val imageFilename: String = "",
    val dateUncertain: Boolean = false,
    val merchantUncertain: Boolean = false,
    val warnings: List<String> = emptyList()
)

sealed class ExpenseAddResult {
    object Saved : ExpenseAddResult()
    data class Retryable(val message: String) : ExpenseAddResult()
    data class Rejected(val message: String) : ExpenseAddResult()
}

object DefterdarApi {
    var baseUrl: String = "http://100.110.62.3:8765"
    @Volatile
    var lastRawLedgerJson: String? = null
    @Volatile
    var currentUserId: String = "user_1"

    private val cookieManager = CookieManager(null, CookiePolicy.ACCEPT_ALL).also {
        CookieHandler.setDefault(it)
    }

    private val requestIds = RequestIds()

    /** Son yazma isteğinde sunucunun döndürdüğü açıklama; başarıda ve ağ hatasında boş kalır. */
    @Volatile
    private var lastWriteError: String? = null

    fun errorOr(fallback: String): String = lastWriteError ?: fallback

    private fun request(
        method: String,
        path: String,
        body: JSONObject? = null,
        readTimeoutMs: Int = 25000,
        trackError: Boolean = method != "GET"
    ): Pair<Int, String> {
        if (trackError) lastWriteError = null
        val url = URL("$baseUrl$path")
        val writeKey = if (method == "POST" || method == "PUT") "$currentUserId $method $path $body" else null
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 8000
            readTimeout = readTimeoutMs
            if (writeKey != null) setRequestProperty("X-Request-Id", requestIds.idFor(writeKey))
            setRequestProperty("Accept", "application/json")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        return try {
            if (body != null) {
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val text = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            if (writeKey != null) requestIds.answered(writeKey)
            if (trackError && code !in 200..299) {
                lastWriteError = extractErrorDetail(code, text, "").ifBlank { null }
            }
            code to text
        } finally {
            conn.disconnect()
        }
    }

    suspend fun fetchAuthStatus(): Result<AuthStatus> = withContext(Dispatchers.IO) {
        try {
            val (code, text) = request("GET", "/api/auth/status")
            if (code !in 200..299) return@withContext Result.failure(Exception("Durum alınamadı ($code)"))
            val obj = JSONObject(text)
            val uid = obj.optString("user_id", "")
            if (uid.isNotBlank()) currentUserId = uid
            Result.success(
                AuthStatus(
                    authenticated = obj.optBoolean("authenticated", false),
                    lockEnabled = obj.optBoolean("lock_enabled", true),
                    privacyModeDefault = obj.optBoolean("privacy_mode_default", false),
                    autoLockMinutes = obj.optInt("auto_lock_minutes", 3),
                    currency = obj.optString("currency", "TRY")
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun login(pin: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            val (code, text) = request("POST", "/api/auth/login", JSONObject().put("pin", pin))
            if (code == 200) {
                val obj = JSONObject(text)
                val uid = obj.optString("user_id", "")
                if (uid.isNotBlank()) currentUserId = uid
                Result.success(obj.optString("name", "Kullanıcı"))
            } else {
                Result.failure(Exception(errorOr("Hatalı PIN kodu!")))
            }
        } catch (e: Exception) {
            Result.failure(Exception("Sunucuya bağlanılamadı ($baseUrl). Tailscale açık mı?"))
        }
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        try { request("POST", "/api/auth/logout", JSONObject()) } catch (_: Exception) {}
    }

    suspend fun fetchLedger(cycleStart: String? = null): Result<LedgerSnapshot> = withContext(Dispatchers.IO) {
        try {
            val path = if (!cycleStart.isNullOrBlank()) {
                "/api/ledger?cycle_start=${URLEncoder.encode(cycleStart, "UTF-8")}"
            } else {
                "/api/ledger"
            }
            val (code, text) = request("GET", path)
            if (code == 401) return@withContext Result.failure(Exception("LOCKED"))
            if (code !in 200..299) return@withContext Result.failure(Exception("Sunucu hatası: $code"))

            val snapshot = try {
                parseLedgerSnapshot(text)
            } catch (e: org.json.JSONException) {
                // Sunucuya ulaşıldı ama yanıt okunamadı: bu çevrimdışı değil, ayrı bir hata.
                return@withContext Result.failure(LedgerParseException(e))
            }
            currentUserId = snapshot.viewerUserId
            if (cycleStart.isNullOrBlank()) {
                lastRawLedgerJson = text
            }
            Result.success(snapshot)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun parseLedgerSnapshot(text: String): LedgerSnapshot {
            val root = JSONObject(text)
            val l = root.getJSONObject("ledger")
            val s = root.getJSONObject("summary")
            val w = s.getJSONObject("wallet")
            val stObj = l.optJSONObject("settings") ?: JSONObject()
            val gp = stObj.optJSONObject("gold_prices") ?: JSONObject()
            val parsedSettings = AppSettings(
                appName = stObj.optString("app_name", "Defterdar"),
                currency = stObj.optString("currency", "TRY"),
                openingBalance = stObj.optDouble("opening_balance", 0.0),
                monthlyAidatAmount = stObj.optDouble("monthly_aidat_amount", 500.0),
                privacyModeDefault = stObj.optBoolean("privacy_mode_default", false),
                autoLockMinutes = stObj.optInt("auto_lock_minutes", 3),
                lockEnabled = stObj.optBoolean("lock_enabled", true),
                cycleStartDay = stObj.optInt("cycle_start_day", 15),
                autoDailyBackup = stObj.optBoolean("auto_daily_backup", true),
                autoClosingSnapshot = stObj.optBoolean("auto_closing_snapshot", true),
                showMorningClosingBanner = stObj.optBoolean("show_morning_closing_banner", true),
                enforceSpecialRules = stObj.optBoolean("enforce_special_rules", true),
                defaultExpenseScope = stObj.optString("default_expense_scope", "ortak"),
                defaultPaymentMethod = stObj.optString("default_payment_method", "Kredi Kartı"),
                sessionMaxAgeDays = stObj.optInt("session_max_age_days", 7),
                ocrAutoCrop = stObj.optBoolean("ocr_auto_crop", true),
                ocrAutoRotate = stObj.optBoolean("ocr_auto_rotate", true),
                ocrTargetShortEdge = stObj.optInt("ocr_target_short_edge", 950),
                defaultChartRange = stObj.optString("default_chart_range", "daily"),
                toastDurationMs = stObj.optInt("toast_duration_ms", 3800),
                confirmBeforeDelete = stObj.optBoolean("confirm_before_delete", true)
            )
            val cats = l.getJSONObject("categories")

            // Map receipt_id -> photo filename
            val receiptPhotoMap = mutableMapOf<String, String>()
            val recArr = l.optJSONArray("receipts") ?: JSONArray()
            for (i in 0 until recArr.length()) {
                val r = recArr.getJSONObject(i)
                val rid = r.optString("id", "")
                val fname = r.optString("image_filename", "").ifBlank { r.optString("source_file", "") }
                if (rid.isNotBlank() && fname.isNotBlank()) {
                    receiptPhotoMap[rid] = fname
                }
            }

            val cyclesArr = s.optJSONArray("available_cycles") ?: JSONArray()
            val availableCycles = (0 until cyclesArr.length()).map { i ->
                val c = cyclesArr.getJSONObject(i)
                CycleOption(
                    start = c.optString("start", ""),
                    end = c.optString("end", ""),
                    label = c.optString("label", ""),
                    isCurrent = c.optBoolean("is_current", false)
                )
            }

            val prevObj = s.optJSONObject("previous_closing")
            val prevClosing = prevObj?.let {
                PreviousClosing(
                    cycleLabel = it.optString("cycle_label", ""),
                    cycleEnd = it.optString("cycle_end", ""),
                    cycleTotal = it.optDouble("cycle_total", 0.0),
                    cycleOrtak = it.optDouble("cycle_ortak_total", 0.0),
                    cycleSahsi = it.optDouble("cycle_sahsi_total", 0.0),
                    cycleIncome = it.optDouble("cycle_income", 0.0),
                    settlementNet = it.optJSONObject("settlement")?.optDouble("net_balance", 0.0) ?: 0.0
                )
            }

            val byGroupJson = s.optJSONObject("by_group") ?: JSONObject()
            val groupsArr = cats.optJSONArray("groups") ?: JSONArray()
            val groups = (0 until groupsArr.length()).map { i ->
                val g = groupsArr.getJSONObject(i)
                val gid = g.getString("id")
                val stat = byGroupJson.optJSONObject(gid)
                val subsArr = g.optJSONArray("subcategories") ?: JSONArray()
                val subs = (0 until subsArr.length()).map { subsArr.getString(it) }
                CategoryGroup(
                    id = gid,
                    name = g.getString("name"),
                    icon = g.optString("icon", "•"),
                    colorHex = g.optString("color", "#475569"),
                    cycleTotal = stat?.optDouble("cycle_total", 0.0) ?: 0.0,
                    subcategories = subs,
                    budget = stat?.optDouble("budget", 0.0) ?: 0.0
                )
            }

            fun parseExpenseObj(e: JSONObject): ExpenseItem {
                val rid = e.optString("receipt_id", "")
                val photo = e.optString("image_filename", "")
                    .ifBlank { e.optString("source_image", "") }
                    .ifBlank { receiptPhotoMap[rid].orEmpty() }
                return ExpenseItem(
                    id = e.getString("id"),
                    receiptId = rid,
                    date = e.optString("date", ""),
                    merchant = e.optString("merchant", ""),
                    merchantTag = e.optString("merchant_tag", "#GENEL"),
                    itemName = e.optString("item_name", ""),
                    category = e.optString("category", "Diğer"),
                    quantity = e.optDouble("quantity", 1.0),
                    unitPrice = e.optDouble("unit_price", e.optDouble("total_price", 0.0)),
                    totalPrice = e.optDouble("total_price", 0.0),
                    paymentMethod = e.optString("payment_method", "Kredi Kartı"),
                    expenseScope = e.optString("expense_scope", "ortak"),
                    lockScope = e.optBoolean("lock_scope", false),
                    isBag = e.optBoolean("is_bag", false),
                    isTasOcagi = e.optBoolean("is_tas_ocagi", false),
                    groupId = e.optString("group_id", "grp_other"),
                    groupColor = e.optString("group_color", "#475569"),
                    groupIcon = e.optString("group_icon", "•"),
                    notes = e.optString("notes", ""),
                    receiptPhotoFilename = photo
                )
            }

            val expArr = l.optJSONArray("expenses") ?: JSONArray()
            val expenses = (0 until expArr.length()).map { parseExpenseObj(expArr.getJSONObject(it)) }
                .sortedByDescending { it.date }

            val aidatArr = l.optJSONArray("aidat_ledger") ?: JSONArray()
            val aidatList = (0 until aidatArr.length()).map { idx ->
                val a = aidatArr.getJSONObject(idx)
                AidatItem(
                    id = a.getString("id"),
                    monthLabel = a.optString("month_label", ""),
                    amount = a.optDouble("amount", 500.0),
                    status = a.optString("status", "unpaid"),
                    paidDate = a.optString("paid_date", ""),
                    notes = a.optString("notes", "")
                )
            }

            val hdArr = l.optJSONArray("hand_debts") ?: JSONArray()
            val handDebts = (0 until hdArr.length()).map { idx ->
                val h = hdArr.getJSONObject(idx)
                HandDebtItem(
                    id = h.getString("id"),
                    subtab = h.optString("subtab", "Altın Borcu"),
                    creditor = h.optString("creditor", ""),
                    assetType = h.optString("asset_type", "gram_24"),
                    originalAmount = h.optDouble("borrowed_amount", h.optDouble("original_amount", h.optDouble("remaining_amount", 0.0))),
                    paidAmount = h.optDouble("paid_amount", 0.0),
                    remainingAmount = h.optDouble("remaining_amount", 0.0),
                    remainingTlValue = h.optDouble("remaining_tl_value", 0.0),
                    rateMissing = h.optBoolean("rate_missing", false),
                    borrowDate = h.optString("borrow_date", ""),
                    notes = h.optString("notes", "")
                )
            }

            val ccArr = l.optJSONArray("credit_cards") ?: JSONArray()
            val creditCards = (0 until ccArr.length()).map { idx ->
                val c = ccArr.getJSONObject(idx)
                CreditCardItem(
                    id = c.getString("id"),
                    bankName = c.optString("bank_name", ""),
                    cardName = c.optString("card_name", ""),
                    statementDebt = c.optDouble("statement_debt", c.optDouble("remaining_debt", 0.0)),
                    minPayment = c.optDouble("min_payment", 0.0),
                    paidAmount = c.optDouble("paid_amount", 0.0),
                    remainingDebt = c.optDouble("remaining_debt", 0.0),
                    dueDate = c.optString("due_date", ""),
                    cycleSpend = c.optDouble("cycle_spend", 0.0)
                )
            }

            val incArr = l.optJSONArray("incomes") ?: JSONArray()
            val incomes = (0 until incArr.length()).map { idx ->
                val inc = incArr.getJSONObject(idx)
                IncomeItem(
                    id = inc.getString("id"),
                    date = inc.optString("date", ""),
                    category = inc.optString("category", "Maaş"),
                    title = inc.optString("title", ""),
                    amount = inc.optDouble("amount", 0.0)
                )
            }.sortedByDescending { it.date }

            val dedArr = l.optJSONArray("bank_deductions") ?: JSONArray()
            val deductions = (0 until dedArr.length()).map { idx ->
                val d = dedArr.getJSONObject(idx)
                BankDeductionItem(
                    id = d.getString("id"),
                    date = d.optString("date", ""),
                    category = d.optString("category", "Kesinti"),
                    bankName = d.optString("bank_name", ""),
                    title = d.optString("title", ""),
                    amount = d.optDouble("amount", 0.0)
                )
            }.sortedByDescending { it.date }

            val tasArr = s.optJSONArray("tas_ocagi_records") ?: JSONArray()
            val tasRecords = (0 until tasArr.length()).map { idx ->
                val t = tasArr.getJSONObject(idx)
                TasOcagiRecord(
                    id = t.optString("id", ""),
                    cycleLabel = t.optString("cycle_label", ""),
                    date = t.optString("date", ""),
                    merchant = t.optString("merchant", "Taş Ocağı"),
                    paymentMethod = t.optString("payment_method", "Kredi Kartı"),
                    totalPrice = t.optDouble("amount", 0.0)
                )
            }

            val billsObj = s.optJSONObject("bills_by_month") ?: JSONObject()
            val billsByMonth = mutableListOf<MonthlyBillGroup>()
            val billKeys = billsObj.keys()
            while (billKeys.hasNext()) {
                val ym = billKeys.next()
                val b = billsObj.getJSONObject(ym)
                val itemsArr = b.optJSONArray("items") ?: JSONArray()
                val billItems = (0 until itemsArr.length()).map { parseExpenseObj(itemsArr.getJSONObject(it)) }
                billsByMonth.add(
                    MonthlyBillGroup(
                        monthKey = ym,
                        monthLabel = b.optString("month_label", ym),
                        evTotal = b.optDouble("ev_ortak_total", 0.0),
                        vodafoneTotal = b.optDouble("vodafone_sahsi_total", 0.0),
                        items = billItems
                    )
                )
            }

            val tagObj = s.optJSONObject("by_merchant_tag") ?: JSONObject()
            val mTags = mutableListOf<Pair<String, Double>>()
            val keys = tagObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val obj = tagObj.getJSONObject(k)
                mTags.add(k to obj.optDouble("cycle_total", 0.0))
            }

            val expCats = (cats.optJSONArray("expenses") ?: JSONArray()).let { arr ->
                (0 until arr.length()).map { arr.getString(it) }
            }
            val incCats = (cats.optJSONArray("incomes") ?: JSONArray()).let { arr ->
                (0 until arr.length()).map { arr.getString(it) }
            }
            val dedCats = (cats.optJSONArray("bank_deductions") ?: JSONArray()).let { arr ->
                (0 until arr.length()).map { arr.getString(it) }
            }.ifEmpty { listOf("Ek Hesap (KMH) Kesintisi", "Banka Masrafı", "BES / Sigorta", "Diğer Kesinti") }
            val hdSubtabs = (cats.optJSONArray("hand_debt_subtabs") ?: JSONArray()).let { arr ->
                (0 until arr.length()).map { arr.getString(it) }
            }.ifEmpty { listOf("Altın Borcu", "Elden Nakit / Döviz") }

            val hiddenCats = (cats.optJSONArray("hidden_categories") ?: JSONArray()).let { a ->
                (0 until a.length()).mapNotNull { a.optString(it).takeIf { v -> v.isNotBlank() } }
            }
            val settlementsList = (l.optJSONArray("settlements") ?: JSONArray()).let { a ->
                (0 until a.length()).map { a.getJSONObject(it) }.map { st ->
                    SettlementItem(
                        id = st.optString("id", ""),
                        cycleStart = st.optString("cycle_start", ""),
                        amount = st.optDouble("amount", 0.0),
                        fromUser = st.optString("from_user", "user_2"),
                        toUser = st.optString("to_user", "user_1"),
                        date = st.optString("date", ""),
                        notes = st.optString("notes", "")
                    )
                }
            }
            var u1Name = "1. Kullanıcı"
            var u2Name = "2. Kullanıcı"
            var u2Enabled = false
            val usersArr = stObj.optJSONArray("users") ?: JSONArray()
            for (i in 0 until usersArr.length()) {
                val u = usersArr.getJSONObject(i)
                when (u.optString("id")) {
                    "user_1" -> u1Name = u.optString("name", u1Name).ifBlank { u1Name }
                    "user_2" -> {
                        u2Name = u.optString("name", u2Name).ifBlank { u2Name }
                        u2Enabled = u.optBoolean("enabled", false)
                    }
                }
            }

            val goalsList = (l.optJSONArray("goals") ?: JSONArray()).let { a ->
                (0 until a.length()).map { a.getJSONObject(it) }.map { g ->
                    GoalItem(
                        id = g.optString("id", ""),
                        title = g.optString("title", ""),
                        targetAmount = g.optDouble("target_amount", 0.0),
                        currentAmount = g.optDouble("current_amount", 0.0),
                        targetDate = g.optString("target_date", "")
                    )
                }
            }

            val viewerUid = s.optString("viewer_user_id", "user_1").ifBlank { "user_1" }
            return LedgerSnapshot(
                cycleStart = s.optString("cycle_start", ""),
                cycleEnd = s.optString("cycle_end", ""),
                cycleLabel = s.optString("cycle_label", ""),
                availableCycles = availableCycles,
                showMorningClosingBanner = s.optBoolean("show_morning_closing_banner", false),
                previousClosing = prevClosing,
                walletInflow = w.optDouble("total_inflow", 0.0),
                walletOutflow = w.optDouble("total_cash_outflow", 0.0),
                walletBalance = w.optDouble("wallet_balance", 0.0),
                carryoverBalance = w.optDouble("carryover_balance", 0.0),
                cycleBalance = w.optDouble("cycle_balance", 0.0),
                cardCycleSpend = w.optDouble("credit_card_cycle_spend", 0.0),
                cycleOrtak = s.optDouble("cycle_ortak_total", 0.0),
                cycleSahsi = s.optDouble("cycle_sahsi_total", 0.0),
                cycleIncome = s.optDouble("cycle_income", 0.0),
                cycleDeductions = s.optDouble("cycle_deductions", 0.0),
                cycleTotal = s.optDouble("cycle_total", 0.0),
                tasOcagiCycle = s.optDouble("tas_ocagi_cycle_total", 0.0),
                tasOcagiDone = s.optBoolean("tas_ocagi_done_this_cycle", false),
                tasOcagiAllTotal = s.optDouble("tas_ocagi_all_total", 0.0),
                handDebtTl = s.optDouble("hand_debt_total_tl", 0.0),
                totalCcDebt = s.optDouble("total_cc_debt", 0.0),
                totalDebtTl = s.optDouble("total_all_debts_tl", 0.0),
                aidatUnpaidTl = s.optDouble("aidat_unpaid_total", 0.0),
                aidatUnpaidCount = s.optInt("aidat_unpaid_count", 0),
                aidatPaidTl = s.optDouble("aidat_paid_total", 0.0),
                evBillsAll = s.optDouble("ev_bills_all_total", 0.0),
                vodafoneAll = s.optDouble("vodafone_all_total", 0.0),
                totalBagCount = s.optInt("total_bag_count", 0),
                totalBagCost = s.optDouble("total_bag_cost", 0.0),
                gram24 = gp.optDouble("gram_24", 6050.0),
                gram22 = gp.optDouble("gram_22", 5560.0),
                ceyrek = gp.optDouble("ceyrek", 10130.0),
                yarim = gp.optDouble("yarim", 20260.0),
                tam = gp.optDouble("tam", 40520.0),
                cumhuriyet = gp.optDouble("cumhuriyet", 41500.0),
                usd = gp.optDouble("usd", 50.63),
                eur = gp.optDouble("eur", 55.50),
                goldUpdatedAt = gp.optString("last_updated", "").take(16).replace('T', ' '),
                groups = groups,
                expenses = expenses,
                aidatList = aidatList,
                handDebts = handDebts,
                creditCards = creditCards,
                incomes = incomes,
                bankDeductions = deductions,
                tasOcagiRecords = tasRecords,
                billsByMonth = billsByMonth.sortedByDescending { it.monthKey },
                merchantTags = mTags.sortedByDescending { it.second },
                expenseCategories = expCats,
                incomeCategories = incCats,
                deductionCategories = dedCats,
                handDebtSubtabs = hdSubtabs,
                settings = parsedSettings,
                dailyTotals = (s.optJSONObject("by_date") ?: JSONObject()).let { o ->
                    val cs = s.optString("cycle_start", ""); val ce = s.optString("cycle_end", "")
                    o.keys().asSequence().filter { it.length == 10 && it >= cs && it <= ce }
                        .map { it to o.optDouble(it, 0.0) }.sortedBy { it.first }.toList()
                },
                categoryUsage = (s.optJSONObject("category_usage_counts") ?: JSONObject()).let { o ->
                    o.keys().asSequence().associateWith { o.optInt(it, 0) }
                },
                recurring = (l.optJSONArray("recurring") ?: JSONArray()).let { a ->
                    (0 until a.length()).map { a.getJSONObject(it) }.map { r ->
                        RecurringItem(
                            id = r.getString("id"),
                            kind = r.optString("kind", "expense"),
                            title = r.optString("title", ""),
                            amount = r.optDouble("amount", 0.0),
                            category = r.optString("category", ""),
                            doneThisCycle = r.optBoolean("done_this_cycle", false)
                        )
                    }
                },
                hiddenCategories = hiddenCats,
                settlements = settlementsList,
                settlementNet = s.optJSONObject("settlement")?.optDouble("net_balance", 0.0) ?: 0.0,
                user1Name = u1Name,
                user2Name = u2Name,
                user2Enabled = u2Enabled,
                viewerUserId = viewerUid,
                goals = goalsList
            )
    }

    suspend fun fetchReceiptPhotoBytes(filename: String): Result<ByteArray> = withContext(Dispatchers.IO) {
        try {
            val encoded = URLEncoder.encode(filename, "UTF-8").replace("+", "%20")
            val url = URL("$baseUrl/api/uploads/$encoded")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 20000
            }
            val code = conn.responseCode
            if (code !in 200..299) return@withContext Result.failure(Exception("Fotoğraf alınamadı ($code)"))
            val bytes = conn.inputStream.use { it.readBytes() }
            Result.success(bytes)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun toggleExpenseScope(id: String): Boolean = withContext(Dispatchers.IO) {
        try {
            request("POST", "/api/expenses/$id/toggle-scope", JSONObject()).first in 200..299
        } catch (_: Exception) { false }
    }

    suspend fun updateExpense(
        id: String,
        date: String,
        merchant: String,
        itemName: String,
        category: String,
        quantity: Double,
        totalPrice: Double,
        scope: String,
        paymentMethod: String
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val safeQty = if (quantity <= 0.0) 1.0 else quantity
            val body = JSONObject()
                .put("date", date)
                .put("merchant", merchant)
                .put("item_name", itemName)
                .put("category", category)
                .put("quantity", safeQty)
                .put("unit_price", totalPrice / safeQty)
                .put("total_price", totalPrice)
                .put("expense_scope", scope)
                .put("payment_method", paymentMethod)
            request("PUT", "/api/expenses/$id", body).first in 200..299
        } catch (_: Exception) { false }
    }

    suspend fun deleteExpense(id: String): Boolean = withContext(Dispatchers.IO) {
        try {
            request("DELETE", "/api/expenses/$id").first in 200..299
        } catch (_: Exception) { false }
    }

    suspend fun addAidatMonth(month: String, amount: Double, status: String, notes: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject()
                .put("month_key", month)
                .put("amount", amount)
                .put("status", status)
                .put("notes", notes)
            request("POST", "/api/aidat", body).first in 200..299
        } catch (_: Exception) { false }
    }

    suspend fun markAidatPaid(id: String): Boolean = withContext(Dispatchers.IO) {
        try {
            request("POST", "/api/aidat/$id/pay", JSONObject()).first in 200..299
        } catch (_: Exception) { false }
    }

    suspend fun deleteAidat(id: String): Boolean = withContext(Dispatchers.IO) {
        try {
            request("DELETE", "/api/aidat/$id").first in 200..299
        } catch (_: Exception) { false }
    }

    /** İstek kimliği göndermez: yanıtı kaybolan kaydı X-Request-Id tanır, gövde her denemede aynı kalır. */
    suspend fun addExpense(
        date: String,
        merchant: String,
        itemName: String,
        category: String,
        amount: Double,
        scope: String,
        paymentMethod: String,
        isTasOcagi: Boolean,
        notes: String = "",
        cardId: String = "",
        paidBy: String? = null
    ): Boolean = addExpenseWithResult(
        date, merchant, itemName, category, amount, scope,
        paymentMethod, isTasOcagi, notes, cardId, clientRequestId = "", paidBy = paidBy
    ) is ExpenseAddResult.Saved

    suspend fun addExpenseWithResult(
        date: String,
        merchant: String,
        itemName: String,
        category: String,
        amount: Double,
        scope: String,
        paymentMethod: String,
        isTasOcagi: Boolean,
        notes: String = "",
        cardId: String = "",
        clientRequestId: String = UUID.randomUUID().toString(),
        paidBy: String? = null,
        trackError: Boolean = true
    ): ExpenseAddResult = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject()
                .put("date", date)
                .put("merchant", merchant)
                .put("item_name", itemName)
                .put("category", category)
                .put("quantity", 1.0)
                .put("unit_price", amount)
                .put("total_price", amount)
                .put("expense_scope", scope)
                .put("payment_method", paymentMethod)
                .put("is_tas_ocagi", isTasOcagi)
                .put("notes", notes)
                .put("card_id", cardId)
            if (clientRequestId.isNotBlank()) body.put("client_request_id", clientRequestId)
            if (!paidBy.isNullOrBlank()) {
                body.put("paid_by", paidBy)
            }
            val (code, response) = request("POST", "/api/expenses", body, trackError = trackError)
            val message = extractErrorDetail(code, response, "Harcama kaydedilemedi (HTTP $code).")
            when {
                code in 200..299 -> ExpenseAddResult.Saved
                // 401: oturum düşmüş; harcama reddedilmedi, PIN girilince yeniden gönderilir.
                code == 401 || code == 408 || code == 425 || code == 429 || code in 500..599 ->
                    ExpenseAddResult.Retryable(message)
                else -> ExpenseAddResult.Rejected(message)
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            val message = e.message ?: "Bağlantı hatası."
            if (e is java.io.IOException && e !is java.net.MalformedURLException) {
                ExpenseAddResult.Retryable(message)
            } else {
                ExpenseAddResult.Rejected(message)
            }
        }
    }

    suspend fun addPayroll(
        date: String,
        title: String,
        gross: Double,
        deduction: Double,
        net: Double,
        kmh: Double,
        bankName: String
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject()
                .put("date", date)
                .put("title", title)
                .put("gross_earned", gross)
                .put("payroll_deduction", deduction)
                .put("net_received", net)
                .put("kmh_bank_deduction", kmh)
                .put("bank_name", bankName)
            request("POST", "/api/payroll", body).first in 200..299
        } catch (_: Exception) { false }
    }

    suspend fun addIncome(date: String, category: String, title: String, amount: Double): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject()
                .put("date", date)
                .put("category", category)
                .put("title", title)
                .put("amount", amount)
            request("POST", "/api/incomes", body).first in 200..299
        } catch (_: Exception) { false }
    }

    /** Gelir, kesinti, kart, borç ve aidat düzenleme: yalnızca gönderilen alanlar değişir. */
    suspend fun updateRecord(path: String, body: JSONObject): Boolean = withContext(Dispatchers.IO) {
        try {
            request("PUT", path, body).first in 200..299
        } catch (_: Exception) { false }
    }

    /** Tekrarlayan işlem tanımı; markAppliedDate verilirse bu dönem "eklendi" sayılır (formdan kaydedildiyse). */
    suspend fun createRecurring(
        kind: String, title: String, amount: Double, category: String,
        merchant: String = "", paymentMethod: String = "Kredi Kartı", scope: String = "ortak",
        cardId: String = "", bankName: String = "", markAppliedDate: String? = null
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject().put("kind", kind).put("title", title).put("amount", amount).put("category", category)
                .put("merchant", merchant).put("payment_method", paymentMethod).put("expense_scope", scope)
                .put("card_id", cardId).put("bank_name", bankName)
            if (markAppliedDate != null) body.put("mark_applied_date", markAppliedDate)
            request("POST", "/api/recurring", body).first in 200..299
        } catch (_: Exception) { false }
    }

    suspend fun applyRecurring(id: String, amount: Double, date: String): Boolean = withContext(Dispatchers.IO) {
        try {
            request("POST", "/api/recurring/$id/apply", JSONObject().put("amount", amount).put("date", date)).first in 200..299
        } catch (_: Exception) { false }
    }

    suspend fun deleteRecurring(id: String): Boolean = withContext(Dispatchers.IO) {
        try { request("DELETE", "/api/recurring/$id").first in 200..299 } catch (_: Exception) { false }
    }

    suspend fun updateBudgets(budgets: Map<String, Double>): Boolean = withContext(Dispatchers.IO) {
        try {
            request("PUT", "/api/budgets", JSONObject().put("budgets", JSONObject(budgets))).first in 200..299
        } catch (_: Exception) { false }
    }

    suspend fun deleteIncome(id: String): Boolean = withContext(Dispatchers.IO) {
        try {
            request("DELETE", "/api/incomes/$id").first in 200..299
        } catch (_: Exception) { false }
    }

    suspend fun addBankDeduction(date: String, category: String, bankName: String, title: String, amount: Double): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject()
                .put("date", date)
                .put("category", category)
                .put("bank_name", bankName)
                .put("title", title)
                .put("amount", amount)
            request("POST", "/api/bank-deductions", body).first in 200..299
        } catch (_: Exception) { false }
    }

    suspend fun deleteBankDeduction(id: String): Boolean = withContext(Dispatchers.IO) {
        try {
            request("DELETE", "/api/bank-deductions/$id").first in 200..299
        } catch (_: Exception) { false }
    }

    suspend fun addHandDebt(
        subtab: String,
        creditor: String,
        assetType: String,
        amount: Double,
        borrowDate: String,
        notes: String
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject()
                .put("subtab", subtab)
                .put("creditor", creditor)
                .put("asset_type", assetType)
                .put("asset_label", assetType)
                .put("borrowed_amount", amount)
                .put("borrow_date", borrowDate)
                .put("notes", notes)
            request("POST", "/api/hand-debts", body).first in 200..299
        } catch (_: Exception) { false }
    }

    suspend fun payHandDebt(id: String, amount: Double, date: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject().put("amount", amount).put("date", date)
            request("POST", "/api/hand-debts/$id/pay", body).first in 200..299
        } catch (_: Exception) { false }
    }

    suspend fun deleteHandDebt(id: String): Boolean = withContext(Dispatchers.IO) {
        try {
            request("DELETE", "/api/hand-debts/$id").first in 200..299
        } catch (_: Exception) { false }
    }

    suspend fun addCreditCard(
        bankName: String,
        cardName: String,
        statementDebt: Double,
        minPayment: Double,
        dueDate: String
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject()
                .put("bank_name", bankName)
                .put("card_name", cardName)
                .put("statement_debt", statementDebt)
                .put("min_payment", minPayment)
                .put("due_date", dueDate)
            request("POST", "/api/credit-cards", body).first in 200..299
        } catch (_: Exception) { false }
    }

    suspend fun payCreditCard(id: String, amount: Double, date: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject().put("amount", amount).put("date", date)
            request("POST", "/api/credit-cards/$id/pay", body).first in 200..299
        } catch (_: Exception) { false }
    }

    suspend fun deleteCreditCard(id: String): Boolean = withContext(Dispatchers.IO) {
        try {
            request("DELETE", "/api/credit-cards/$id").first in 200..299
        } catch (_: Exception) { false }
    }

    suspend fun updateGoldPrices(
        gram24: Double,
        gram22: Double,
        ceyrek: Double,
        yarim: Double,
        tam: Double,
        cumhuriyet: Double,
        usd: Double,
        eur: Double
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject()
                .put("gram_24", gram24)
                .put("gram_22", gram22)
                .put("ceyrek", ceyrek)
                .put("yarim", yarim)
                .put("tam", tam)
                .put("cumhuriyet", cumhuriyet)
                .put("usd", usd)
                .put("eur", eur)
            request("PUT", "/api/gold-prices", body).first in 200..299
        } catch (_: Exception) { false }
    }

    private fun extractErrorDetail(code: Int, text: String, fallback: String): String {
        return try {
            val obj = JSONObject(text)
            when (val detail = obj.opt("detail")) {
                is String -> detail.trim().ifBlank { fallback }
                is JSONArray -> {
                    val first = detail.optJSONObject(0)
                    if (first != null) {
                        val locArr = first.optJSONArray("loc")
                        val locParts = if (locArr != null) {
                            (0 until locArr.length()).mapNotNull { idx ->
                                val v = locArr.optString(idx, "")
                                if (v == "body" || v.isBlank()) null else v
                            }
                        } else emptyList()
                        val msg = first.optString("msg", "").trim()
                        val locText = locParts.joinToString(".")
                        when {
                            locText.isNotBlank() && msg.isNotBlank() -> "Eksik veya geçersiz alan ($locText): $msg"
                            msg.isNotBlank() -> msg
                            else -> fallback
                        }
                    } else fallback
                }
                else -> fallback
            }
        } catch (_: Exception) {
            fallback
        }
    }

    suspend fun uploadReceiptFile(bytes: ByteArray, filename: String): Result<ParsedReceiptResult> = withContext(Dispatchers.IO) {
        try {
            val boundary = "----DefterdarBoundary${UUID.randomUUID()}"
            val url = URL("$baseUrl/api/parse-pdf")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 10000
                readTimeout = 30000
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            }
            DataOutputStream(conn.outputStream).use { out ->
                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"$filename\"\r\n")
                out.writeBytes("Content-Type: application/octet-stream\r\n\r\n")
                out.write(bytes)
                out.writeBytes("\r\n--$boundary--\r\n")
                out.flush()
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val text = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            if (code !in 200..299) {
                return@withContext Result.failure(Exception(extractErrorDetail(code, text, "Fiş okunamadı ($code)")))
            }
            val obj = JSONObject(text)
            val itemsArr = obj.optJSONArray("items") ?: JSONArray()
            val list = (0 until itemsArr.length()).map { itemsArr.getJSONObject(it) }
            val warningsArr = obj.optJSONArray("warnings")
            val warningsList = if (warningsArr != null) {
                (0 until warningsArr.length()).mapNotNull { idx ->
                    warningsArr.optString(idx, "").trim().takeIf { it.isNotEmpty() }
                }
            } else emptyList()
            Result.success(
                ParsedReceiptResult(
                    date = obj.optString("date", ""),
                    merchant = obj.optString("merchant", "Market"),
                    items = list,
                    totalAmount = obj.optDouble("total_amount", 0.0),
                    declaredTotal = obj.optDouble("declared_total", 0.0),
                    imageFilename = obj.optString("image_filename", ""),
                    dateUncertain = obj.optBoolean("date_uncertain", false),
                    merchantUncertain = obj.optBoolean("merchant_uncertain", false),
                    warnings = warningsList
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun saveBulkReceipt(
        date: String,
        merchant: String,
        items: List<JSONObject>,
        paymentMethod: String = "Kredi Kartı",
        imageFilename: String = ""
    ): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val arr = JSONArray()
            items.forEach { rawItem ->
                val itemCopy = JSONObject(rawItem.toString())
                itemCopy.put("date", date)
                itemCopy.put("merchant", merchant)
                if (itemCopy.optString("category", "").isBlank()) {
                    itemCopy.put("category", "Diğer")
                }
                if (itemCopy.optDouble("quantity", 1.0) <= 0.0) {
                    itemCopy.put("quantity", 1.0)
                }
                arr.put(itemCopy)
            }
            val body = JSONObject()
                .put("date", date)
                .put("merchant", merchant)
                .put("payment_method", paymentMethod)
                .put("image_filename", imageFilename)
                .put("items", arr)
            val (code, text) = request("POST", "/api/receipts/bulk", body)
            if (code in 200..299) {
                Result.success(items.size)
            } else {
                Result.failure(Exception(extractErrorDetail(code, text, "Fiş kaydedilemedi (HTTP $code)")))
            }
        } catch (e: Exception) {
            Result.failure(Exception("Fiş kaydedilemedi: ${e.message ?: "Ağ hatası"}"))
        }
    }

    suspend fun addCategory(group: String, name: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject().put("group", group).put("name", name)
            request("POST", "/api/categories", body).first in 200..299
        } catch (_: Exception) { false }
    }

    suspend fun updateSettings(s: AppSettings): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject()
                .put("app_name", s.appName)
                .put("currency", s.currency)
                .put("opening_balance", s.openingBalance)
                .put("monthly_aidat_amount", s.monthlyAidatAmount)
                .put("privacy_mode_default", s.privacyModeDefault)
                .put("auto_lock_minutes", s.autoLockMinutes.coerceIn(1, 60))
                .put("lock_enabled", s.lockEnabled)
                .put("cycle_start_day", s.cycleStartDay.coerceIn(1, 31))
                .put("auto_daily_backup", s.autoDailyBackup)
                .put("auto_closing_snapshot", s.autoClosingSnapshot)
                .put("show_morning_closing_banner", s.showMorningClosingBanner)
                .put("enforce_special_rules", s.enforceSpecialRules)
                .put("default_expense_scope", s.defaultExpenseScope)
                .put("default_payment_method", s.defaultPaymentMethod)
                .put("session_max_age_days", s.sessionMaxAgeDays.coerceIn(1, 30))
                .put("ocr_auto_crop", s.ocrAutoCrop)
                .put("ocr_auto_rotate", s.ocrAutoRotate)
                .put("ocr_target_short_edge", s.ocrTargetShortEdge.coerceIn(600, 1600))
                .put("default_chart_range", s.defaultChartRange)
                .put("toast_duration_ms", s.toastDurationMs.coerceIn(1500, 8000))
                .put("confirm_before_delete", s.confirmBeforeDelete)
            request("PUT", "/api/auth/settings", body).first in 200..299
        } catch (_: Exception) { false }
    }

    suspend fun resetSettings(): Boolean = withContext(Dispatchers.IO) {
        try {
            request("POST", "/api/settings/reset", JSONObject()).first in 200..299
        } catch (_: Exception) { false }
    }

    suspend fun exportSettingsJson(): Result<String> = withContext(Dispatchers.IO) {
        try {
            val (code, text) = request("GET", "/api/settings/export")
            if (code in 200..299) Result.success(text) else Result.failure(Exception("Dışa aktarma hatası ($code)"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun importSettingsJson(rawJson: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject().put("raw_json", rawJson)
            request("POST", "/api/settings/import", body).first in 200..299
        } catch (_: Exception) { false }
    }

    /** Sunucu bağlantısını /api/auth/status üzerinden test eder ve yanıt süresini (ms) döner. */
    suspend fun testConnection(targetUrl: String): Result<Long> = withContext(Dispatchers.IO) {
        try {
            val clean = targetUrl.trim().trimEnd('/')
            val started = System.currentTimeMillis()
            val conn = (URL("$clean/api/auth/status").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5000
                readTimeout = 5000
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            conn.disconnect()
            val elapsed = (System.currentTimeMillis() - started).coerceAtLeast(1L)
            if (code in 200..299) Result.success(elapsed)
            else Result.failure(Exception("Sunucu HTTP $code yanıtı verdi"))
        } catch (e: Exception) {
            Result.failure(Exception("Sunucuya ulaşılamadı: ${e.message ?: "Bağlantı hatası"}"))
        }
    }

    /** 1. ve 2. kullanıcı adları, aktiflik ve yeni PIN kodlarını günceller (PUT /api/auth/settings). */
    suspend fun updateSecurityUsers(
        user1Name: String? = null,
        user1NewPin: String? = null,
        user2Enabled: Boolean? = null,
        user2Name: String? = null,
        user2NewPin: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject()
            if (!user1Name.isNullOrBlank()) body.put("user_1_name", user1Name.trim())
            if (!user1NewPin.isNullOrBlank()) body.put("user_1_new_pin", user1NewPin.trim())
            if (user2Enabled != null) body.put("user_2_enabled", user2Enabled)
            if (!user2Name.isNullOrBlank()) body.put("user_2_name", user2Name.trim())
            if (!user2NewPin.isNullOrBlank()) body.put("user_2_new_pin", user2NewPin.trim())
            val (code, text) = request("PUT", "/api/auth/settings", body)
            if (code in 200..299) {
                Result.success("Kullanıcı & PIN ayarları güncellendi.")
            } else {
                val detail = try { JSONObject(text).optString("detail", "") } catch (_: Exception) { "" }
                Result.failure(Exception(detail.ifBlank { "Güncelleme başarısız (HTTP $code)" }))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** 2. kullanıcı mahsuplaşma kaydı ekler (POST /api/settlements). */
    suspend fun addSettlement(
        cycleStart: String,
        amount: Double,
        fromUser: String = "user_2",
        toUser: String = "user_1",
        date: String? = null,
        notes: String = ""
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject()
                .put("cycle_start", cycleStart)
                .put("amount", amount)
                .put("from_user", fromUser)
                .put("to_user", toUser)
                .put("notes", notes)
            if (!date.isNullOrBlank()) body.put("date", date)
            request("POST", "/api/settlements", body).first in 200..299
        } catch (_: Exception) { false }
    }

    /** Kategori listesini yeniden sıralar (PUT /api/categories/reorder). */
    suspend fun reorderCategories(group: String, categories: List<String>): Boolean = withContext(Dispatchers.IO) {
        try {
            val arr = JSONArray()
            categories.forEach { arr.put(it) }
            val body = JSONObject()
                .put("group", group)
                .put("categories", arr)
            request("PUT", "/api/categories/reorder", body).first in 200..299
        } catch (_: Exception) { false }
    }

    /** Kategori gizleme durumunu açar/kapatır (POST /api/categories/toggle-hide). */
    suspend fun toggleHideCategory(group: String, name: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject()
                .put("group", group)
                .put("name", name)
            request("POST", "/api/categories/toggle-hide", body).first in 200..299
        } catch (_: Exception) { false }
    }

    /** Sunucudan güncel piyasa altın & döviz kurlarını çeker (GET /api/gold-prices/live). */
    suspend fun fetchLiveGoldPrices(): Result<Map<String, Double>> = withContext(Dispatchers.IO) {
        try {
            val (code, text) = request("GET", "/api/gold-prices/live")
            if (code !in 200..299) {
                val detail = try { JSONObject(text).optString("detail", "") } catch (_: Exception) { "" }
                return@withContext Result.failure(Exception(detail.ifBlank { "Canlı kurlar alınamadı (HTTP $code)" }))
            }
            val o = JSONObject(text)
            Result.success(
                mapOf(
                    "gram_24" to o.optDouble("gram_24", 0.0),
                    "gram_22" to o.optDouble("gram_22", 0.0),
                    "ceyrek" to o.optDouble("ceyrek", 0.0),
                    "yarim" to o.optDouble("yarim", 0.0),
                    "tam" to o.optDouble("tam", 0.0),
                    "cumhuriyet" to o.optDouble("cumhuriyet", 0.0),
                    "usd" to o.optDouble("usd", 0.0),
                    "eur" to o.optDouble("eur", 0.0)
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Yeni tasarruf / hedef kartı ekler (POST /api/goals). */
    suspend fun createGoal(
        title: String,
        targetAmount: Double,
        currentAmount: Double = 0.0,
        targetDate: String = ""
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject()
                .put("title", title)
                .put("target_amount", targetAmount)
                .put("current_amount", currentAmount)
                .put("target_date", targetDate)
            request("POST", "/api/goals", body).first in 200..299
        } catch (_: Exception) { false }
    }

    /** Hedefin biriken tutarına ekleme yapar (PUT /api/goals/{id}). */
    suspend fun addGoalProgress(goalId: String, addAmount: Double): Boolean = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject().put("add_amount", addAmount)
            request("PUT", "/api/goals/$goalId", body).first in 200..299
        } catch (_: Exception) { false }
    }

    /** Hedefi siler (DELETE /api/goals/{id}). */
    suspend fun deleteGoal(goalId: String): Boolean = withContext(Dispatchers.IO) {
        try {
            request("DELETE", "/api/goals/$goalId").first in 200..299
        } catch (_: Exception) { false }
    }
}
