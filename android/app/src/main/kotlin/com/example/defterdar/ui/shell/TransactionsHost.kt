package com.example.defterdar.ui.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.DefterdarCorners
import com.example.defterdar.ui.theme.DefterdarSpacing
import com.example.defterdar.ui.theme.DefterdarSurface
import com.example.defterdar.ui.theme.DefterdarType

/**
 * İşlemler sekmesi kabuğu: Giderler, Gelirler (maaş/ek gelir/kesintiler) ve Analiz.
 */
@Composable
fun TransactionsHost(
    selectedSubTab: Int,
    onSelectSubTab: (Int) -> Unit,
    expensesContent: @Composable () -> Unit,
    incomesContent: @Composable () -> Unit,
    analysisContent: @Composable () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Surface(
            color = DefterdarColors.SurfaceCard,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DefterdarSpacing.Lg, vertical = DefterdarSpacing.Sm),
                horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)
            ) {
                TransactionsPill(
                    label = "Giderler",
                    selected = selectedSubTab == 0,
                    onClick = { onSelectSubTab(0) },
                    modifier = Modifier.weight(1f)
                )
                TransactionsPill(
                    label = "Gelirler",
                    selected = selectedSubTab == 1,
                    onClick = { onSelectSubTab(1) },
                    modifier = Modifier.weight(1f)
                )
                TransactionsPill(
                    label = "Analiz",
                    selected = selectedSubTab == 2,
                    onClick = { onSelectSubTab(2) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
        HorizontalDivider(
            thickness = DefterdarSurface.DividerThickness,
            color = DefterdarColors.Divider
        )
        Box(modifier = Modifier.fillMaxSize()) {
            when (selectedSubTab) {
                0 -> expensesContent()
                1 -> incomesContent()
                else -> analysisContent()
            }
        }
    }
}

@Composable
private fun TransactionsPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = DefterdarCorners.CardShape,
        color = if (selected) DefterdarColors.AccentSoft else DefterdarColors.SurfaceSubtle,
        border = BorderStroke(
            DefterdarSurface.DividerThickness,
            if (selected) DefterdarColors.AccentBorder else Color.Transparent
        ),
        modifier = modifier.defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = DefterdarSpacing.Xs)
        ) {
            Text(
                text = label,
                style = DefterdarType.Body,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) DefterdarColors.Accent else DefterdarColors.InkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
