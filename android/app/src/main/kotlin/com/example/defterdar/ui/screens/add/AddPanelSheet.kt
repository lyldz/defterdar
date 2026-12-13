package com.example.defterdar.ui.screens.add

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.example.defterdar.data.LedgerSnapshot
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.DefterdarCorners
import com.example.defterdar.ui.theme.DefterdarSpacing
import com.example.defterdar.ui.theme.DefterdarSurface
import com.example.defterdar.ui.theme.DefterdarType

/**
 * + Hızlı Ekleme Paneli:
 * Harcama | Gelir | Fatura | Borç
 * Taslak durumu [draft] içinde tutulduğundan panel aşağı çekilip kapatılsa da kaybolmaz.
 */
@Composable
fun AddPanelSheet(
    snapshot: LedgerSnapshot,
    draft: AddSheetDraft,
    onSaved: (String) -> Unit
) {
    var isSaving by remember { mutableStateOf(false) }

    LaunchedEffect(snapshot.settings, snapshot.incomeCategories, snapshot.deductionCategories) {
        draft.ensureDefaults(snapshot)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = DefterdarSpacing.Lg,
            end = DefterdarSpacing.Lg,
            top = DefterdarSpacing.Xs,
            bottom = DefterdarSpacing.Xl
        ),
        verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Lg)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Xs)
            ) {
                AddEntryKind.entries.forEach { kind ->
                    val selected = draft.activeKind == kind
                    Surface(
                        onClick = {
                            draft.activeKind = kind
                            if (kind != AddEntryKind.EXPENSE) draft.showReceiptScanner = false
                        },
                        shape = DefterdarCorners.CardShape,
                        color = if (selected) DefterdarColors.AccentSoft else DefterdarColors.SurfaceSubtle,
                        border = BorderStroke(
                            DefterdarSurface.DividerThickness,
                            if (selected) DefterdarColors.AccentBorder else Color.Transparent
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = DefterdarSpacing.Xs)
                        ) {
                            Text(
                                text = kind.label,
                                style = DefterdarType.Caption,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) DefterdarColors.Accent else DefterdarColors.InkSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        item {
            when (draft.activeKind) {
                AddEntryKind.EXPENSE -> {
                    if (draft.showReceiptScanner) {
                        ReceiptScannerSection(
                            snapshot = snapshot,
                            draft = draft,
                            isSaving = isSaving,
                            setSaving = { isSaving = it },
                            onCloseScanner = { draft.showReceiptScanner = false },
                            onSaved = onSaved
                        )
                    } else {
                        ExpenseAddForm(
                            snapshot = snapshot,
                            draft = draft,
                            isSaving = isSaving,
                            setSaving = { isSaving = it },
                            onOpenScanner = { draft.showReceiptScanner = true },
                            onSaved = onSaved
                        )
                    }
                }

                AddEntryKind.INCOME -> IncomeAddForm(
                    snapshot = snapshot,
                    draft = draft,
                    isSaving = isSaving,
                    setSaving = { isSaving = it },
                    onSaved = onSaved
                )

                AddEntryKind.BILL -> BillAddForm(
                    draft = draft,
                    isSaving = isSaving,
                    setSaving = { isSaving = it },
                    onSaved = onSaved
                )

                AddEntryKind.DEBT -> DebtAddForm(
                    draft = draft,
                    isSaving = isSaving,
                    setSaving = { isSaving = it },
                    onSaved = onSaved
                )
            }
        }
    }
}
