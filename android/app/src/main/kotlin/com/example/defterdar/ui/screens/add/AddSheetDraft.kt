package com.example.defterdar.ui.screens.add

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.defterdar.data.LedgerSnapshot
import com.example.defterdar.data.ParsedReceiptResult
import com.example.defterdar.ui.currentMonthIso
import com.example.defterdar.ui.todayIso
import org.json.JSONObject

/** Fatura sayfasındaki "Aidat" sekmesinin sırası (`AddSheetDraft.billSub`). */
const val BILL_SUB_AIDAT = 2

enum class AddEntryKind(val label: String) {
    EXPENSE("Harcama"),
    INCOME("Gelir"),
    BILL("Fatura"),
    DEBT("Borç")
}

/**
 * `+` panelindeki tüm taslak verileri burada tutulur.
 * Panel yanlışlıkla aşağı çekilip kapatılsa bile yazılan bilgiler ve taranan fiş korunur;
 * yalnız ilgili kayıt başarıyla kaydedildiğinde kendi alanları temizlenir.
 */
@Stable
class AddSheetDraft {
    var activeKind by mutableStateOf(AddEntryKind.EXPENSE)
    var showReceiptScanner by mutableStateOf(false)
    var defaultsInitialized by mutableStateOf(false)
    var isSaving by mutableStateOf(false)
    private var defaultDay = todayIso()

    // Harcama taslağı
    var expenseDate by mutableStateOf(todayIso())
    var expenseAmount by mutableStateOf("")
    var expenseCategory by mutableStateOf("Market")
    var expenseMerchant by mutableStateOf("")
    var expenseNote by mutableStateOf("")
    var expenseIsSahsi by mutableStateOf(false)
    var expenseIsNakit by mutableStateOf(false)
    var expenseCardId by mutableStateOf("")
    var expenseIsTasOcagi by mutableStateOf(false)
    var expenseRepeat by mutableStateOf(false)

    // Fiş tarama (OCR) taslağı
    var parsedResult by mutableStateOf<ParsedReceiptResult?>(null)
    var parsedItems by mutableStateOf<List<JSONObject>>(emptyList())
    var parsedMerchant by mutableStateOf("")
    var parsedDate by mutableStateOf(todayIso())
    var parsedPayment by mutableStateOf("Kredi Kartı")
    var parseError by mutableStateOf("")
    var previewVersion by mutableIntStateOf(0)

    // Gelir / Kesinti taslağı
    var incomeSub by mutableIntStateOf(0) // 0=Maaş/KMH, 1=Ek Gelir, 2=Kesinti
    var incomeTitle by mutableStateOf("Aylık Maaş")
    var incomeGross by mutableStateOf("")
    var incomeDeduction by mutableStateOf("")
    var incomeNet by mutableStateOf("")
    var incomeKmh by mutableStateOf("0")
    var incomeBank by mutableStateOf("Maaş Bankası")
    var incomeAmount by mutableStateOf("")
    var incomeDate by mutableStateOf(todayIso())
    var incomeCategory by mutableStateOf("")
    var deductionCategory by mutableStateOf("")
    var incomeRepeat by mutableStateOf(false)

    // Fatura / Aidat taslağı
    var billSub by mutableIntStateOf(0) // 0=Ev Faturası, 1=Vodafone, 2=Aidat (BILL_SUB_AIDAT)
    var billDate by mutableStateOf(todayIso())
    var billType by mutableStateOf("Elektrik Faturası")
    var billInstitution by mutableStateOf("")
    var billAmount by mutableStateOf("")
    var billNotes by mutableStateOf("")
    var billRepeat by mutableStateOf(false)
    var aidatMonth by mutableStateOf(currentMonthIso())
    var aidatAmount by mutableStateOf("")
    var aidatPaid by mutableStateOf(false)

    // Borç / Kredi Kartı taslağı
    var debtSub by mutableIntStateOf(0) // 0=Elden/Altın, 1=Kredi Kartı
    var debtCreditor by mutableStateOf("")
    var debtAssetType by mutableStateOf("gram_24")
    var debtAmount by mutableStateOf("")
    var debtNotes by mutableStateOf("")
    var cardBankName by mutableStateOf("")
    var cardName by mutableStateOf("")
    var cardMinAmount by mutableStateOf("")
    var cardDueDate by mutableStateOf(todayIso())

    /** Uygulama gece açık kaldıysa elle değiştirilmemiş tarihleri bugüne taşır. */
    fun rollDefaultDates(today: String = todayIso()) {
        val old = defaultDay
        if (today == old) return
        if (expenseDate == old) expenseDate = today
        if (parsedDate == old && parsedResult == null) parsedDate = today
        if (incomeDate == old) incomeDate = today
        if (billDate == old) billDate = today
        if (cardDueDate == old) cardDueDate = today
        if (aidatMonth == old.take(7)) aidatMonth = today.take(7)
        defaultDay = today
    }

    fun ensureDefaults(snapshot: LedgerSnapshot) {
        rollDefaultDates()
        if (!defaultsInitialized) {
            expenseIsSahsi = snapshot.settings.defaultExpenseScope == "sahsi"
            expenseIsNakit = snapshot.settings.defaultPaymentMethod != "Kredi Kartı"
            parsedPayment = snapshot.settings.defaultPaymentMethod
            if (aidatAmount.isBlank() && snapshot.settings.monthlyAidatAmount > 0.0) {
                aidatAmount = snapshot.settings.monthlyAidatAmount.toString()
            }
            defaultsInitialized = true
        }
        if (incomeCategory.isBlank()) {
            incomeCategory = snapshot.pickableIncomeCategories
                .firstOrNull { !it.startsWith("Maaş") }
                ?: "Diğer Gelir"
        }
        if (deductionCategory.isBlank()) {
            deductionCategory = snapshot.pickableDeductionCategories.firstOrNull() ?: "Banka Kesintisi / Masraf"
        }
    }

    /** Widget kısayolu veya ekran içi "+ Ekle" düğmelerinden gelen modu uygular. */
    fun applyEntryMode(mode: Int) {
        when (mode) {
            0 -> {
                activeKind = AddEntryKind.EXPENSE
                showReceiptScanner = true
            }
            1 -> {
                activeKind = AddEntryKind.EXPENSE
                showReceiptScanner = false
            }
            2 -> {
                activeKind = AddEntryKind.BILL
                showReceiptScanner = false
            }
            3 -> {
                activeKind = AddEntryKind.INCOME
                if (incomeSub == 2) incomeSub = 0 // "Gelir + Ekle" kesinti sekmesinde açılmasın
                showReceiptScanner = false
            }
            4, 6 -> {
                activeKind = AddEntryKind.DEBT
                debtSub = if (mode == 6) 1 else 0
                showReceiptScanner = false
            }
            5 -> {
                // Bina Aidatı bölümündeki "+ Ekle": Fatura sayfası Aidat sekmesi seçili açılır.
                activeKind = AddEntryKind.BILL
                billSub = BILL_SUB_AIDAT
                showReceiptScanner = false
            }
        }
    }

    fun clearExpenseAfterSave() {
        expenseAmount = ""
        expenseNote = ""
        expenseMerchant = ""
        expenseRepeat = false
        expenseIsTasOcagi = false
    }

    fun clearOcrAfterSave() {
        parsedResult = null
        parsedItems = emptyList()
        parsedMerchant = ""
        parseError = ""
        showReceiptScanner = false
    }

    fun clearIncomeAfterSave() {
        incomeNet = ""
        incomeAmount = ""
        if (incomeSub != 0) incomeTitle = ""
        incomeRepeat = false
    }

    fun clearBillAfterSave() {
        billAmount = ""
        billNotes = ""
        billRepeat = false
    }

    fun clearDebtAfterSave() {
        debtCreditor = ""
        debtAmount = ""
        debtNotes = ""
        cardBankName = ""
        cardName = ""
        cardMinAmount = ""
    }

    /** Kilitlenince veya kullanıcı değişince tüm taslak ve taranan fiş verilerini sıfırlar. */
    fun resetAll() {
        activeKind = AddEntryKind.EXPENSE
        showReceiptScanner = false
        defaultsInitialized = false
        isSaving = false
        defaultDay = todayIso()

        expenseDate = todayIso()
        expenseAmount = ""
        expenseCategory = "Market"
        expenseMerchant = ""
        expenseNote = ""
        expenseIsSahsi = false
        expenseIsNakit = false
        expenseCardId = ""
        expenseIsTasOcagi = false
        expenseRepeat = false

        parsedResult = null
        parsedItems = emptyList()
        parsedMerchant = ""
        parsedDate = todayIso()
        parsedPayment = "Kredi Kartı"
        parseError = ""
        previewVersion = 0

        incomeSub = 0
        incomeTitle = "Aylık Maaş"
        incomeGross = ""
        incomeDeduction = ""
        incomeNet = ""
        incomeKmh = "0"
        incomeBank = "Maaş Bankası"
        incomeAmount = ""
        incomeDate = todayIso()
        incomeCategory = ""
        deductionCategory = ""
        incomeRepeat = false

        billSub = 0
        billDate = todayIso()
        billType = "Elektrik Faturası"
        billInstitution = ""
        billAmount = ""
        billNotes = ""
        billRepeat = false
        aidatMonth = currentMonthIso()
        aidatAmount = ""
        aidatPaid = false

        debtSub = 0
        debtCreditor = ""
        debtAssetType = "gram_24"
        debtAmount = ""
        debtNotes = ""
        cardBankName = ""
        cardName = ""
        cardMinAmount = ""
        cardDueDate = todayIso()
    }
}
