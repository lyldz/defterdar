package com.example.defterdar.ui

import com.example.defterdar.ui.screens.add.AddEntryKind
import com.example.defterdar.ui.screens.add.AddSheetDraft
import com.example.defterdar.ui.screens.add.BILL_SUB_AIDAT
import org.junit.Assert.assertEquals
import org.junit.Test

class AddSheetDraftEntryModeTest {
    @Test
    fun aidatModeOpensBillSheetOnAidatTab() {
        val draft = AddSheetDraft()
        draft.applyEntryMode(5)
        assertEquals(AddEntryKind.BILL, draft.activeKind)
        assertEquals(BILL_SUB_AIDAT, draft.billSub)
    }

    @Test
    fun aidatModeOverridesEarlierBillTab() {
        val draft = AddSheetDraft()
        draft.billSub = 1
        draft.applyEntryMode(5)
        assertEquals(BILL_SUB_AIDAT, draft.billSub)
    }

    @Test
    fun plainBillModeKeepsBillSubAsIs() {
        val draft = AddSheetDraft()
        draft.billSub = 1
        draft.applyEntryMode(2)
        assertEquals(AddEntryKind.BILL, draft.activeKind)
        assertEquals(1, draft.billSub)
    }
}
