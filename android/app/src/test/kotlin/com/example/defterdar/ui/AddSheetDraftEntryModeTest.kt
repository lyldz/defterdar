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

    @Test
    fun incomeAddOpensIncomeTabInsteadOfDeduction() {
        val draft = AddSheetDraft()
        draft.incomeSub = 2
        draft.applyEntryMode(3)
        assertEquals(AddEntryKind.INCOME, draft.activeKind)
        assertEquals(0, draft.incomeSub)
        draft.incomeSub = 1
        draft.applyEntryMode(3)
        assertEquals(1, draft.incomeSub)
    }

    @Test
    fun debtModesOpenMatchingDebtTab() {
        val draft = AddSheetDraft()
        draft.applyEntryMode(6)
        assertEquals(AddEntryKind.DEBT, draft.activeKind)
        assertEquals(1, draft.debtSub)
        draft.applyEntryMode(4)
        assertEquals(0, draft.debtSub)
    }

    @Test
    fun midnight_movesUntouchedDatesButKeepsChosenOnes() {
        val draft = AddSheetDraft()
        draft.billDate = "2026-01-05"
        draft.rollDefaultDates("2099-01-02")
        assertEquals("2099-01-02", draft.expenseDate)
        assertEquals("2099-01-02", draft.incomeDate)
        assertEquals("2099-01", draft.aidatMonth)
        assertEquals("2026-01-05", draft.billDate)
    }
}
