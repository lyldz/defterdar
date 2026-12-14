package com.example.defterdar.ui

import androidx.compose.ui.graphics.Color
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val trLocale: Locale = Locale.forLanguageTag("tr-TR")
private val isoDateRegex = Regex("""^\d{4}-(0[1-9]|1[0-2])-(0[1-9]|[12]\d|3[01])$""")
private val yearMonthRegex = Regex("""^\d{4}-(0[1-9]|1[0-2])$""")

fun currencySymbol(currency: String): String = when (currency.uppercase(Locale.US)) {
    "USD" -> "$"
    "EUR" -> "€"
    else -> "₺"
}

fun formatMoney(amount: Double, privacyMode: Boolean, currency: String = "TRY"): String {
    val sym = currencySymbol(currency)
    if (privacyMode) return "XXXXXX $sym"
    val nf = NumberFormat.getNumberInstance(trLocale).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }
    return "${nf.format(amount)} $sym"
}

fun isValidIsoDate(raw: String): Boolean {
    val clean = raw.trim()
    if (!isoDateRegex.matches(clean)) return false
    val year = clean.substring(0, 4).toIntOrNull() ?: return false
    if (year !in 2000..2100) return false
    return try {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
        fmt.parse(clean) != null
    } catch (_: Exception) {
        false
    }
}

fun isReasonableReceiptDate(raw: String, refDateIso: String = todayIso()): Boolean {
    val clean = raw.trim()
    if (!isValidIsoDate(clean)) return false
    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
    val parsed = try { fmt.parse(clean) } catch (_: Exception) { null } ?: return false
    val refDate = try { fmt.parse(refDateIso.trim()) } catch (_: Exception) { null } ?: Date()
    val maxCal = Calendar.getInstance().apply {
        time = refDate
        add(Calendar.DAY_OF_YEAR, 1)
    }
    if (parsed.after(maxCal.time)) return false
    val minYear = Calendar.getInstance().apply { time = refDate }.get(Calendar.YEAR) - 5
    val parsedYear = clean.substring(0, 4).toIntOrNull() ?: return false
    return parsedYear >= minYear
}

fun sanitizeReceiptDate(raw: String, fallback: String = todayIso()): String {
    val clean = raw.trim()
    return if (isReasonableReceiptDate(clean, refDateIso = fallback)) clean else fallback
}

fun isValidYearMonth(raw: String): Boolean = yearMonthRegex.matches(raw.trim())

/** Sunucu URL'sini doğrular; http:// veya https:// şeması zorunludur. */
fun normalizeServerUrl(raw: String): String? {
    val clean = raw.trim().trimEnd('/')
    if (clean.isEmpty()) return null
    val lower = clean.lowercase(Locale.US)
    if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
    val hostPart = clean.substringAfter("://")
    if (hostPart.isBlank() || hostPart.contains(' ')) return null
    return clean
}

fun parseHexColor(hex: String, fallback: Color = Color(0xFF475569)): Color {
    return try {
        Color(android.graphics.Color.parseColor(hex))
    } catch (_: Exception) {
        fallback
    }
}

fun todayIso(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

fun currentMonthIso(): String = SimpleDateFormat("yyyy-MM", Locale.US).format(Date())

fun assetDisplayName(assetType: String): String = when (assetType) {
    "gram_24" -> "24A Gram"
    "gram_22" -> "22A Bilezik"
    "ceyrek" -> "Çeyrek Altın"
    "yarim" -> "Yarım Altın"
    "tam" -> "Tam Altın"
    "cumhuriyet" -> "Cumhuriyet"
    "usd" -> "USD"
    "eur" -> "EUR"
    "TRY" -> "TL"
    else -> assetType
}
