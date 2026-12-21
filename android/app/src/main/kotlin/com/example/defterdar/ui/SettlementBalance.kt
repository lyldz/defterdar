package com.example.defterdar.ui

import com.example.defterdar.data.LedgerSnapshot
import kotlin.math.abs

/**
 * Ortak ev hesaplaşmasının sunucudan gelen net borcu (summary.settlement.net_balance).
 * Pozitif: 2. kullanıcı → 1. kullanıcı öder; negatif: 1. kullanıcı → 2. kullanıcı; 0: denk.
 * Ekran, öneri ve rapor aynı değeri kullanır; "ortak / 2" burada hesaplanmaz.
 */
object SettlementBalance {
    const val FROM_USER_2 = "user_2"
    const val FROM_USER_1 = "user_1"

    fun isSettled(net: Double): Boolean = abs(net) < 0.01

    /** Kalan borç tutarı (her zaman >= 0). */
    fun amount(net: Double): Double = if (isSettled(net)) 0.0 else abs(net)

    /** (ödeyen, alan) kullanıcı kimlikleri; denkse null. */
    fun direction(net: Double): Pair<String, String>? = when {
        isSettled(net) -> null
        net > 0 -> FROM_USER_2 to FROM_USER_1
        else -> FROM_USER_1 to FROM_USER_2
    }

    /** Önerilen mahsuplaşma tutarı (ondalıklı metin); borç yoksa boş. */
    fun suggestedAmountText(net: Double): String =
        if (isSettled(net)) "" else String.format(java.util.Locale.US, "%.2f", abs(net))

    fun directionLabel(net: Double, user1Name: String, user2Name: String): String = when {
        isSettled(net) -> "Denk / borç yok"
        net > 0 -> "$user2Name → $user1Name"
        else -> "$user1Name → $user2Name"
    }

    fun directionLabel(s: LedgerSnapshot): String = directionLabel(s.settlementNet, s.user1Name, s.user2Name)
}
