package com.example.defterdar.ui.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.defterdar.data.CycleOption
import com.example.defterdar.ui.motion.SheetSpringEnter
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.DefterdarCorners
import com.example.defterdar.ui.theme.DefterdarSpacing
import com.example.defterdar.ui.theme.DefterdarSurface
import com.example.defterdar.ui.theme.DefterdarType

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CyclePickerSheet(
    cycles: List<CycleOption>,
    activeCycleStart: String,
    onSelectCycle: (String) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = DefterdarColors.SurfaceCard,
        shape = DefterdarCorners.TopSheetShape
    ) {
        SheetSpringEnter {
            Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = DefterdarSpacing.Lg)
                .padding(bottom = DefterdarSpacing.Xl),
            verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)
        ) {
            Text(
                text = "Hesap Dönemi Seçin",
                style = DefterdarType.Title,
                color = DefterdarColors.InkPrimary
            )
            Spacer(Modifier.height(DefterdarSpacing.Xs))
            LazyColumn(
                modifier = Modifier.heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)
            ) {
                items(cycles, key = { it.start }) { cycle ->
                    val isCurrent = cycle.start == activeCycleStart
                    Surface(
                        onClick = { onSelectCycle(cycle.start) },
                        shape = DefterdarCorners.CardShape,
                        color = if (isCurrent) DefterdarColors.AccentSoft else DefterdarColors.SurfaceSubtle,
                        border = BorderStroke(
                            DefterdarSurface.DividerThickness,
                            if (isCurrent) DefterdarColors.AccentBorder else Color.Transparent
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
                    ) {
                        Row(
                            modifier = Modifier.padding(
                                horizontal = DefterdarSpacing.Lg,
                                vertical = DefterdarSpacing.Md
                            ),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = cycle.label,
                                style = DefterdarType.Body,
                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                color = if (isCurrent) DefterdarColors.Accent else DefterdarColors.InkPrimary
                            )
                            if (isCurrent) {
                                Text(
                                    text = "Aktif",
                                    style = DefterdarType.Caption,
                                    fontWeight = FontWeight.Bold,
                                    color = DefterdarColors.Accent
                                )
                            }
                        }
                    }
                }
            }
        }
        }
    }
}
