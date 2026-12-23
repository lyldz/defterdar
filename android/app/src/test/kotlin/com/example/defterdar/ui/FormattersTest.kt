package com.example.defterdar.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormattersTest {

    @Test
    fun currencySymbol_returnsExpectedSymbols() {
        assertEquals("₺", currencySymbol("TRY"))
        assertEquals("$", currencySymbol("USD"))
        assertEquals("€", currencySymbol("EUR"))
        assertEquals("₺", currencySymbol("unknown"))
    }

    @Test
    fun formatMoney_masksAmountWhenPrivacyModeEnabled() {
        assertEquals("XXXXXX ₺", formatMoney(12500.50, privacyMode = true, currency = "TRY"))
        assertEquals("XXXXXX $", formatMoney(12500.50, privacyMode = true, currency = "USD"))
        assertEquals("XXXXXX €", formatMoney(12500.50, privacyMode = true, currency = "EUR"))
    }

    @Test
    fun formatMoney_formatsTurkishNumberWithSymbol() {
        val formatted = formatMoney(1234.5, privacyMode = false, currency = "TRY")
        assertTrue(formatted.endsWith(" ₺"))
        assertTrue(formatted.contains("1.234,50"))
    }

    @Test
    fun parseMoney_readsTurkishAndPlainAmounts() {
        val expected = mapOf(
            "12,50" to 12.5, "12.50" to 12.5, "12.5" to 12.5, "1250" to 1250.0, " 1 250,50 " to 1250.5,
            "1.250" to 1250.0, "1.250,50" to 1250.5, "1,250.50" to 1250.5, "1.250.000" to 1250000.0,
            "1.250.000,75" to 1250000.75, "0.250" to 0.25, "1250.125" to 1250.125, "0" to 0.0, ",50" to 0.5, "12," to 12.0, "-5" to -5.0, "-1.250,5" to -1250.5
        )
        expected.forEach { (raw, value) -> assertEquals(raw, value, parseMoney(raw)!!, 0.0) }
    }

    @Test
    fun parseMoney_rejectsUnreadableTextInsteadOfZero() {
        listOf("", "abc", "1e9", "NaN", "Infinity", ",", "-", "1.25.0", "12.50,5", "1,2,3", "--5", "1.250.00", "99999999999999")
            .forEach { assertNull(it, parseMoney(it)) }
        assertEquals(0.0, parseOptionalMoney(" ")!!, 0.0)
        assertNull(parseOptionalMoney("abc"))
    }

    @Test
    fun parseQuantity_keepsThreeDecimals() {
        assertEquals(1.25, parseQuantity("1.250")!!, 0.0)
        assertEquals(1.25, parseQuantity("1,250")!!, 0.0)
        assertEquals(1250.5, parseQuantity("1.250,5")!!, 0.0)
    }

    @Test
    fun plainNumber_roundTripsThroughParseMoney() {
        listOf(0.0, 1250.0, 12500000.0, 99.9, -45.25).forEach { assertEquals(it, parseMoney(plainNumber(it))!!, 0.0) }
        assertEquals("12500000", plainNumber(12500000.0))
    }

    @Test
    fun assetDisplayName_mapsGoldAndFxProperly() {
        assertEquals("24A Gram", assetDisplayName("gram_24"))
        assertEquals("Çeyrek Altın", assetDisplayName("ceyrek"))
        assertEquals("TL", assetDisplayName("TRY"))
    }

    @Test
    fun isValidIsoDate_validatesStrictFormat() {
        assertTrue(isValidIsoDate("2026-11-28"))
        assertTrue(isValidIsoDate("2026-12-03"))
        assertTrue(isValidIsoDate(" 2026-01-01 "))
        assertFalse(isValidIsoDate("2026-13-01"))
        assertFalse(isValidIsoDate("0096-17-03"))
        assertFalse(isValidIsoDate("0096-12-03"))
        assertFalse(isValidIsoDate("2026-02-30"))
        assertFalse(isValidIsoDate("28.11.2026"))
        assertFalse(isValidIsoDate("abc"))
        assertFalse(isValidIsoDate(""))
    }

    @Test
    fun sanitizeReceiptDate_fallsBackWhenBogusOrOutOfRange() {
        assertEquals("2026-12-03", sanitizeReceiptDate("2026-12-03", fallback = "2026-12-06"))
        assertEquals("2026-12-06", sanitizeReceiptDate("0096-17-03", fallback = "2026-12-06"))
        assertEquals("2026-12-06", sanitizeReceiptDate("2096-12-03", fallback = "2026-12-06"))
        assertEquals("2026-12-06", sanitizeReceiptDate("2036-12-02", fallback = "2026-12-06"))
        assertEquals("2026-12-06", sanitizeReceiptDate("2027-01-15", fallback = "2026-12-06"))
        assertEquals("2026-12-06", sanitizeReceiptDate("2026-12-25", fallback = "2026-12-06"))
        assertEquals("2026-12-06", sanitizeReceiptDate("", fallback = "2026-12-06"))
    }

    @Test
    fun isReasonableReceiptDate_rejectsFutureAndTooOldDates() {
        assertTrue(isReasonableReceiptDate("2026-12-03", refDateIso = "2026-12-13"))
        assertTrue(isReasonableReceiptDate("2026-12-13", refDateIso = "2026-12-13"))
        assertTrue(isReasonableReceiptDate("2026-12-14", refDateIso = "2026-12-13"))
        assertFalse(isReasonableReceiptDate("2026-12-15", refDateIso = "2026-12-13"))
        assertFalse(isReasonableReceiptDate("2027-01-01", refDateIso = "2026-12-13"))
        assertFalse(isReasonableReceiptDate("2036-12-02", refDateIso = "2026-12-13"))
        assertFalse(isReasonableReceiptDate("2019-05-01", refDateIso = "2026-12-13"))
    }

    @Test
    fun isValidYearMonth_validatesStrictFormat() {
        assertTrue(isValidYearMonth("2026-12"))
        assertFalse(isValidYearMonth("2026-00"))
        assertFalse(isValidYearMonth("2026-13"))
        assertFalse(isValidYearMonth("2026"))
    }

    @Test
    fun normalizeServerUrl_requiresHttpSchemeAndValidHost() {
        assertEquals("http://100.110.62.3:8765", normalizeServerUrl("  http://100.110.62.3:8765/  "))
        assertEquals("https://defterdar.example.com", normalizeServerUrl("https://defterdar.example.com///"))
        assertNull(normalizeServerUrl("100.110.62.3:8765"))
        assertNull(normalizeServerUrl("http://"))
        assertNull(normalizeServerUrl("http://bad host"))
        assertNull(normalizeServerUrl(""))
    }

    @Test
    fun isMoneyAsset_treatsCurrenciesAsMoneyAndGoldAsQuantity() {
        listOf("TRY", "usd", "eur").forEach { assertTrue(it, isMoneyAsset(it)) }
        listOf("gram_24", "gram_22", "ceyrek", "cumhuriyet").forEach { assertFalse(it, isMoneyAsset(it)) }
    }
}
