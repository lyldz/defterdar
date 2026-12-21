package com.example.defterdar.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettlementBalanceTest {
    @Test fun equalPaymentsShowSettled() {
        assertTrue(SettlementBalance.isSettled(0.0))
        assertEquals(0.0, SettlementBalance.amount(0.0), 0.0)
        assertEquals("", SettlementBalance.suggestedAmountText(0.0))
        assertNull(SettlementBalance.direction(0.0))
        assertEquals("Denk / borç yok", SettlementBalance.directionLabel(0.0, "Ali", "Ayşe"))
    }

    @Test fun positiveNetMeansUser2PaysUser1() {
        assertEquals("user_2" to "user_1", SettlementBalance.direction(300.0))
        assertEquals("300.00", SettlementBalance.suggestedAmountText(300.0))
        assertEquals("Ayşe → Ali", SettlementBalance.directionLabel(300.0, "Ali", "Ayşe"))
    }

    @Test fun negativeNetMeansUser1PaysUser2() {
        assertEquals("user_1" to "user_2", SettlementBalance.direction(-200.0))
        assertEquals(200.0, SettlementBalance.amount(-200.0), 0.0)
        assertEquals("200.00", SettlementBalance.suggestedAmountText(-200.0))
        assertEquals("Ali → Ayşe", SettlementBalance.directionLabel(-200.0, "Ali", "Ayşe"))
    }

    @Test fun remainingDebtShrinksAfterSettlement() {
        // Sunucu net_balance'ı kayıtlı mahsuplaşmayı düşerek gönderir: 500 -> 350.
        assertEquals(350.0, SettlementBalance.amount(350.0), 0.0)
        assertTrue(SettlementBalance.amount(350.0) < SettlementBalance.amount(500.0))
    }
}
