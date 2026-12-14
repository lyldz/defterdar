package com.example.defterdar.ui.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.defterdar.BuildConfig
import com.example.defterdar.R
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.DefterdarCorners
import com.example.defterdar.ui.theme.DefterdarSpacing
import com.example.defterdar.ui.theme.DefterdarSurface
import com.example.defterdar.ui.theme.DefterdarType

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DefterdarTopBar(
    cycleLabel: String,
    hasMultipleCycles: Boolean,
    privacyMode: Boolean,
    onCycleClick: () -> Unit,
    onTogglePrivacy: () -> Unit,
    onLockClick: () -> Unit
) {
    Column {
        TopAppBar(
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = DefterdarColors.SurfaceCard,
                titleContentColor = DefterdarColors.InkPrimary,
                actionIconContentColor = DefterdarColors.InkSecondary
            ),
            title = {
                val density = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.25f)),
                    LocalMinimumInteractiveComponentSize provides 0.dp
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_brand_badge),
                            contentDescription = "Defterdar",
                            modifier = Modifier
                                .size(32.dp)
                                .clip(RoundedCornerShape(9.dp))
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Xs)) {
                                Text(
                                    text = "Defterdar",
                                    style = DefterdarType.BodyStrong,
                                    color = DefterdarColors.InkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f, fill = false)
                                        .alignByBaseline()
                                )
                                Text(
                                    text = "v${BuildConfig.VERSION_NAME}",
                                    style = DefterdarType.Caption,
                                    color = DefterdarColors.InkMuted,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.alignByBaseline()
                                )
                            }
                            if (cycleLabel.isNotBlank()) {
                                Surface(
                                    onClick = { if (hasMultipleCycles) onCycleClick() },
                                    shape = DefterdarCorners.CardShape,
                                    color = DefterdarColors.SurfaceSubtle,
                                    border = BorderStroke(
                                        DefterdarSurface.DividerThickness,
                                        DefterdarColors.Divider
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier.padding(
                                            horizontal = DefterdarSpacing.Sm,
                                            vertical = 2.dp
                                        ),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Xs)
                                    ) {
                                        Text(
                                            text = cycleLabel,
                                            style = DefterdarType.Caption,
                                            fontWeight = FontWeight.SemiBold,
                                            color = DefterdarColors.InkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (hasMultipleCycles) {
                                            Icon(
                                                painter = painterResource(id = R.drawable.ic_chevron_down),
                                                contentDescription = "Dönem Seç",
                                                tint = DefterdarColors.InkSecondary,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            actions = {
                IconButton(onClick = onTogglePrivacy) {
                    Icon(
                        painter = painterResource(
                            id = if (privacyMode) R.drawable.ic_eye_off else R.drawable.ic_eye_open
                        ),
                        contentDescription = if (privacyMode) "Tutarları Göster" else "Tutarları Gizle",
                        tint = if (privacyMode) DefterdarColors.Accent else DefterdarColors.InkSecondary,
                        modifier = Modifier.size(21.dp)
                    )
                }
                IconButton(onClick = onLockClick) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_lock_closed),
                        contentDescription = "Kilitle",
                        tint = DefterdarColors.InkSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        )
        HorizontalDivider(
            thickness = DefterdarSurface.DividerThickness,
            color = DefterdarColors.Divider
        )
    }
}
