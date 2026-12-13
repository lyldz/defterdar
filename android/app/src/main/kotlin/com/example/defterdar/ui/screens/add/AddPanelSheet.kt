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
import kotlinx.coroutines.CoroutineScope

/**
 * + Hızlı Ekleme Paneli:
 * Harcama | Gelir | Fatura | Borç
 * Taslak durumu [draft] içinde tutulduğundan panel aşağı çekilip kapatılsa da kaybolmaz.
 * Kayıt işlemleri panel ömründen bağımsız [saveScope] üzerinde yürütülür.
 */
@Composable
fun AddPanelSheet(
    snapshot: LedgerSnapshot,
    draft: AddSheetDraft,
    saveScope: CoroutineScope,
    onSaved: (String) -> Unit
) {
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
                            if (!draft.isSaving) {
                                draft.activeKind = kind
                                if (kind != AddEntryKind.EXPENSE) draft.showReceiptScanner = false
                            }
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
                            saveScope = saveScope,
                            onCloseScanner = { if (!draft.isSaving) draft.showReceiptScanner = false },
                            onSaved = onSaved
                        )
                    } else {
                        ExpenseAddForm(
                            snapshot = snapshot,
                            draft = draft,
                            saveScope = saveScope,
                            onOpenScanner = { if (!draft.isSaving) draft.showReceiptScanner = true },
                            onSaved = onSaved
                        )
                    }
                }

                AddEntryKind.INCOME -> IncomeAddForm(
                    snapshot = snapshot,
                    draft = draft,
                    saveScope = saveScope,
                    onSaved = onSaved
                )

                AddEntryKind.BILL -> BillAddForm(
                    draft = draft,
                    saveScope = saveScope,
                    onSaved = onSaved
                )

                AddEntryKind.DEBT -> DebtAddForm(
                    draft = draft,
                    saveScope = saveScope,
                    onSaved = onSaved
                )
            }
        }
    }
}
