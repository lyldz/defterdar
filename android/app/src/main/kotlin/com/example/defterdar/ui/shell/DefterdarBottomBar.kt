package com.example.defterdar.ui.shell

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.defterdar.R
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.DefterdarSpacing
import com.example.defterdar.ui.theme.DefterdarSurface
import com.example.defterdar.ui.theme.DefterdarType
import com.example.defterdar.ui.viewmodel.DefterdarTab

@Composable
fun DefterdarBottomBar(
    activeTab: DefterdarTab,
    isAddSheetOpen: Boolean,
    onSelectTab: (DefterdarTab) -> Unit,
    onAddClick: () -> Unit
) {
    Surface(
        color = DefterdarColors.SurfaceCard,
        tonalElevation = DefterdarSurface.FlatElevation
    ) {
        Column(modifier = Modifier.navigationBarsPadding()) {
            HorizontalDivider(
                thickness = DefterdarSurface.DividerThickness,
                color = DefterdarColors.Divider
            )
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.2f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = DefterdarSpacing.Xs, vertical = DefterdarSpacing.Sm),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BottomTabItem(
                        label = "Özet",
                        iconRes = R.drawable.ic_nav_wallet,
                        selected = activeTab == DefterdarTab.OVERVIEW,
                        onClick = { onSelectTab(DefterdarTab.OVERVIEW) },
                        modifier = Modifier.weight(1f)
                    )
                    BottomTabItem(
                        label = "İşlemler",
                        iconRes = R.drawable.ic_nav_receipt,
                        selected = activeTab == DefterdarTab.TRANSACTIONS,
                        onClick = { onSelectTab(DefterdarTab.TRANSACTIONS) },
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            onClick = onAddClick,
                            shape = CircleShape,
                            color = if (isAddSheetOpen) DefterdarColors.AccentDark else DefterdarColors.Accent,
                            shadowElevation = DefterdarSurface.FabElevation,
                            modifier = Modifier.size(DefterdarSurface.MinTouchTarget)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_nav_add),
                                    contentDescription = "Hızlı Ekle",
                                    tint = Color.White,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }
                    }
                    BottomTabItem(
                        label = "Ödemeler",
                        iconRes = R.drawable.ic_nav_bills,
                        selected = activeTab == DefterdarTab.PAYMENTS,
                        onClick = { onSelectTab(DefterdarTab.PAYMENTS) },
                        modifier = Modifier.weight(1f)
                    )
                    BottomTabItem(
                        label = "Diğer",
                        iconRes = R.drawable.ic_settings_gear,
                        selected = activeTab == DefterdarTab.MORE,
                        onClick = { onSelectTab(DefterdarTab.MORE) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun BottomTabItem(
    label: String,
    @DrawableRes iconRes: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val contentColor = if (selected) DefterdarColors.Accent else DefterdarColors.InkMuted
    Column(
        modifier = modifier
            .defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
            .clip(RoundedCornerShape(12.dp))
            .semantics { this.selected = selected }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Tab,
                onClick = onClick
            )
            .padding(vertical = DefterdarSpacing.Xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)
    ) {
        Box(
            modifier = Modifier
                .width(24.dp)
                .height(3.dp)
                .clip(CircleShape)
                .background(if (selected) DefterdarColors.Accent else Color.Transparent)
        )
        Icon(
            painter = painterResource(id = iconRes),
            contentDescription = label,
            tint = contentColor,
            modifier = Modifier.size(22.dp)
        )
        Text(
            text = label,
            style = DefterdarType.Caption,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
