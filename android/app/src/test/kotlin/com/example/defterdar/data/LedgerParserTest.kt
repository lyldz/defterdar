package com.example.defterdar.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** Alan adları sunucunun `compute_summary` çıktısıyla aynı olmalı; yanlış ad sessizce 0,00 gösterir. */
class LedgerParserTest {

    @Test
    fun billMealAndRateFields_useServerNames() {
        val snapshot = DefterdarApi.parseLedgerSnapshot(
            """
            {"ledger": {"categories": {}, "settings": {"gold_prices": {"last_updated": "2026-12-20T09:15:30.123"}}},
             "summary": {"wallet": {}, "viewer_user_id": "user_2",
              "tas_ocagi_records": [{"id": "e1", "date": "2026-12-20", "amount": 250.5}],
              "bills_by_month": {"2026-12": {"month_label": "Aralık 2026", "ev_ortak_total": 900.0,
                "vodafone_sahsi_total": 350.0, "items": []}}}}
            """.trimIndent()
        )

        assertEquals(250.5, snapshot.tasOcagiRecords.single().totalPrice, 0.0)
        val bills = snapshot.billsByMonth.single()
        assertEquals("Aralık 2026", bills.monthLabel)
        assertEquals(1250.0, bills.evTotal + bills.vodafoneTotal, 0.0)
        assertEquals("2026-12-20 09:15", snapshot.goldUpdatedAt)
    }
}
