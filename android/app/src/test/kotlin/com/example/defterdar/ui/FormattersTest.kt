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
        assertEquals("2026-12-06", sanitizeReceiptDate("", fallback = "2026-12-06"))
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
}
