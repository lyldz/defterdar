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

private const val MAX_AMOUNT = 1_000_000_000_000.0
private val plainNumberRegex = Regex("""^-?(\d+\.?\d*|\.\d+)$""")
private val dotGroupedRegex = Regex("""^-?[1-9]\d{0,2}(\.\d{3})+$""")
private val commaGroupedRegex = Regex("""^-?[1-9]\d{0,2}(,\d{3})+$""")

/**
 * Elle yazılan para tutarını okur; okunamayan metin için null döner (sessizce 0 sayılmaz).
 *
 * Virgül ve nokta birlikteyse sondaki kuruş ayracıdır: "1.250,50" ve "1,250.50" = 1250,50.
 * Yalnız nokta varsa ve üçlü gruplanmışsa binlik ayraçtır: "1.250" = 1250; "12.50" = 12,50.
 */
fun parseMoney(raw: String): Double? = parseNumber(raw, dotGroupsAreThousands = true)

/** Gram, adet, kilo gibi miktarlar: "1.250" = 1,25 (üç ondalık basamak burada olağandır). */
fun parseQuantity(raw: String): Double? = parseNumber(raw, dotGroupsAreThousands = false)

/** İsteğe bağlı tutar kutusu: boş = 0, okunamayan = null. */
fun parseOptionalMoney(raw: String): Double? = if (raw.isBlank()) 0.0 else parseMoney(raw)

private fun parseNumber(raw: String, dotGroupsAreThousands: Boolean): Double? {
    val s = raw.filterNot { it.isWhitespace() || it == '\u00A0' || it == '\u202F' }
    val comma = s.lastIndexOf(',')
    val dot = s.lastIndexOf('.')
    val plain = when {
        comma >= 0 && dot >= 0 -> {
            val decimalAt = maxOf(comma, dot)
            val whole = s.substring(0, decimalAt)
            val grouped = if (comma > dot) dotGroupedRegex else commaGroupedRegex
            if (!grouped.matches(whole)) return null
            whole.replace(".", "").replace(",", "") + "." + s.substring(decimalAt + 1)
        }
        dot >= 0 && dotGroupsAreThousands && dotGroupedRegex.matches(s) -> s.replace(".", "")
        else -> s.replace(',', '.')
    }
    if (!plainNumberRegex.matches(plain)) return null
    return plain.toDoubleOrNull()?.takeIf { kotlin.math.abs(it) <= MAX_AMOUNT }
}

/** Düzenleme kutusuna yazılacak sade sayı: 1250.0 -> "1250", 12500000.0 -> "12500000". */
fun plainNumber(x: Double): String = java.math.BigDecimal.valueOf(x).stripTrailingZeros().toPlainString()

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

/** TL ve döviz tutarı para gibi okunur ("1.250" = 1250); altın miktarı ondalıklıdır. */
fun isMoneyAsset(assetType: String): Boolean = assetType.uppercase() in setOf("TRY", "USD", "EUR")
