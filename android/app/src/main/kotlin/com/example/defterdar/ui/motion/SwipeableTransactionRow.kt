package com.example.defterdar.ui.motion

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.defterdar.R
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.DefterdarSpacing
import com.example.defterdar.ui.theme.DefterdarType

/**
 * İşlem satırı kaydırma sarmalayıcısı:
 * - Sağa kaydır → Düzenle ([onEdit])
 * - Sola kaydır → Sil ([onDelete])
 *
 * Satır kaydırma tek başına silmez: `confirmValueChange` false döndürerek satırı yerine getirir
 * ve mevcut silme onayı / düzenleme akışını güvenle tetikler.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwipeableTransactionRow(
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val latestEdit by rememberUpdatedState(onEdit)
    val latestDelete by rememberUpdatedState(onDelete)

    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            when (value) {
                SwipeToDismissBoxValue.StartToEnd -> {
                    latestEdit()
                    false
                }
                SwipeToDismissBoxValue.EndToStart -> {
                    latestDelete()
                    false
                }
                SwipeToDismissBoxValue.Settled -> false
            }
        }
    )

    SwipeToDismissBox(
        state = dismissState,
        modifier = modifier,
        backgroundContent = {
            val dir = dismissState.dismissDirection
            val bgColor = when (dir) {
                SwipeToDismissBoxValue.StartToEnd -> DefterdarColors.AccentSoft
                SwipeToDismissBoxValue.EndToStart -> DefterdarColors.DangerSoft
                SwipeToDismissBoxValue.Settled -> Color.Transparent
            }
            val alignment = when (dir) {
                SwipeToDismissBoxValue.StartToEnd -> Alignment.CenterStart
                else -> Alignment.CenterEnd
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(bgColor)
                    .padding(horizontal = DefterdarSpacing.Lg),
                contentAlignment = alignment
            ) {
                if (dir == SwipeToDismissBoxValue.StartToEnd) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_edit),
                            contentDescription = "Düzenle",
                            tint = DefterdarColors.Accent,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Düzenle",
                            style = DefterdarType.Caption,
                            fontWeight = FontWeight.Bold,
                            color = DefterdarColors.Accent
                        )
                    }
                } else if (dir == SwipeToDismissBoxValue.EndToStart) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)
                    ) {
                        Text(
                            text = "Sil",
                            style = DefterdarType.Caption,
                            fontWeight = FontWeight.Bold,
                            color = DefterdarColors.DangerDark
                        )
                        Icon(
                            painter = painterResource(id = R.drawable.ic_trash),
                            contentDescription = "Sil",
                            tint = DefterdarColors.DangerDark,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        },
        content = {
            Box(modifier = Modifier.background(DefterdarColors.CanvasBg)) {
                content()
            }
        }
    )
}
