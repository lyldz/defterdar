package com.example.defterdar.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
    val scope = rememberCoroutineScope()
    LaunchedEffect(initialMode) {
        draft.applyEntryMode(initialMode)
    }
    AddPanelSheet(
        snapshot = snapshot,
        draft = draft,
        saveScope = scope,
        onSaved = onSaved
    )
}
