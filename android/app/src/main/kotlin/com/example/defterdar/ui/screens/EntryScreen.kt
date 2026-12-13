package com.example.defterdar.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import com.example.defterdar.data.LedgerSnapshot
import com.example.defterdar.ui.screens.add.AddPanelSheet
import com.example.defterdar.ui.screens.add.AddSheetDraft

@Composable
fun EntryScreen(
    snapshot: LedgerSnapshot,
    initialMode: Int = 0,
    onSaved: (String) -> Unit
) {
    val draft = remember { AddSheetDraft() }
    LaunchedEffect(initialMode) {
        draft.applyEntryMode(initialMode)
    }
    AddPanelSheet(
        snapshot = snapshot,
        draft = draft,
        onSaved = onSaved
    )
}
