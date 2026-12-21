package com.example.defterdar.ui.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.example.defterdar.data.LedgerCache
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.DefterdarSpacing
import com.example.defterdar.ui.theme.DefterdarSurface
import com.example.defterdar.ui.theme.DefterdarType
import com.example.defterdar.update.AppReleaseInfo
import com.example.defterdar.update.UpdatePhase
import com.example.defterdar.update.UpdaterStatus

/**
 * Tek seferde yalnız bir bant gösterir.
 * Öncelik sırası: Ağ hatası > Çevrimdışı kuyruk > Eski dönem uyarısı > Çevrimdışı önizleme > Uygulama güncellemesi.
 */
@Composable
fun StatusBanner(
    errorMessage: String?,
    pendingOutboxCount: Int,
    isOfflinePreview: Boolean,
    offlineCachedAtMs: Long,
    staleCycleLabel: String?,
    availableUpdate: AppReleaseInfo?,
    updateStatus: UpdaterStatus,
    onRetry: () -> Unit,
    onFlushOutbox: () -> Unit,
    onOpenUpdate: () -> Unit,
    outboxWarning: String? = null,
    onDismissOutboxWarning: () -> Unit = {},
    rejectedOutboxCount: Int = 0,
    rejectedOutboxMessage: String? = null
) {
    val updatePhase = updateStatus.phase
    val showUpdateBanner = availableUpdate != null && updatePhase in listOf(
        UpdatePhase.AVAILABLE,
        UpdatePhase.DOWNLOADING,
        UpdatePhase.VERIFYING,
        UpdatePhase.READY_TO_INSTALL,
        UpdatePhase.NEEDS_INSTALL_PERMISSION
    )

    when {
        errorMessage != null -> {
            BannerRow(
                text = errorMessage,
                actionLabel = "Tekrar Dene",
                bgColor = DefterdarColors.DangerSoft,
                fgColor = DefterdarColors.DangerDark,
                onAction = onRetry
            )
        }

        outboxWarning != null -> {
            BannerRow(
                text = outboxWarning,
                actionLabel = "Tamam",
                bgColor = DefterdarColors.DangerSoft,
                fgColor = DefterdarColors.DangerDark,
                onAction = onDismissOutboxWarning
            )
        }

        pendingOutboxCount > 0 -> {
            val prefix = if (isOfflinePreview) "Çevrimdışı • " else ""
            BannerRow(
                text = "${prefix}$pendingOutboxCount harcama kuyrukta bekliyor",
                actionLabel = "Gönder",
                bgColor = DefterdarColors.AccentSoft,
                fgColor = DefterdarColors.Accent,
                onAction = onFlushOutbox
            )
        }

        staleCycleLabel != null -> {
            BannerRow(
                text = "Eski dönem verisi • $staleCycleLabel",
                actionLabel = "Yenile",
                bgColor = DefterdarColors.DangerSoft,
                fgColor = DefterdarColors.DangerDark,
                onAction = onRetry
            )
        }

        isOfflinePreview -> {
            val savedStr = LedgerCache.formatSavedTime(offlineCachedAtMs)
            BannerRow(
                text = if (savedStr.isNotBlank()) "Çevrimdışı önizleme • Son veri: $savedStr" else "Çevrimdışı önizleme",
                actionLabel = "Yenile",
                bgColor = DefterdarColors.DangerSoft,
                fgColor = DefterdarColors.DangerDark,
                onAction = onRetry
            )
        }

        showUpdateBanner && availableUpdate != null -> {
            val bannerText = when (updatePhase) {
                UpdatePhase.DOWNLOADING -> "Defterdar v${availableUpdate.versionName} indiriliyor (%${(updateStatus.progress * 100).toInt()})"
                UpdatePhase.VERIFYING -> "APK doğrulanıyor..."
                UpdatePhase.READY_TO_INSTALL -> "Defterdar v${availableUpdate.versionName} kuruluma hazır"
                UpdatePhase.NEEDS_INSTALL_PERMISSION -> "v${availableUpdate.versionName} için yükleme izni bekleniyor"
                else -> "Yeni sürüm hazır: Defterdar v${availableUpdate.versionName}"
            }
            BannerRow(
                text = bannerText,
                actionLabel = if (updatePhase == UpdatePhase.READY_TO_INSTALL) "Kur" else "Aç",
                bgColor = DefterdarColors.IncomeSoft,
                fgColor = DefterdarColors.IncomeDark,
                onAction = onOpenUpdate
            )
        }
    }

    if (rejectedOutboxCount > 0) {
        Surface(
            color = DefterdarColors.BadgeAmberSoft,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DefterdarSpacing.Lg, vertical = DefterdarSpacing.Sm)
            ) {
                Text(
                    text = "$rejectedOutboxCount çevrimdışı harcama kalıcı olarak reddedildi; yeniden denenmeyecek ve cihazda korunuyor.",
                    style = DefterdarType.Caption,
                    fontWeight = FontWeight.SemiBold,
                    color = DefterdarColors.BadgeAmberFg
                )
                if (!rejectedOutboxMessage.isNullOrBlank()) {
                    Text(
                        text = "Son hata: $rejectedOutboxMessage",
                        style = DefterdarType.Caption,
                        color = DefterdarColors.InkSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun BannerRow(
    text: String,
    actionLabel: String,
    bgColor: Color,
    fgColor: Color,
    onAction: () -> Unit
) {
    Surface(
        color = bgColor,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
                .padding(horizontal = DefterdarSpacing.Lg, vertical = DefterdarSpacing.Xs),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = text,
                style = DefterdarType.Caption,
                fontWeight = FontWeight.SemiBold,
                color = fgColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onAction) {
                Text(
                    text = actionLabel,
                    style = DefterdarType.Caption,
                    fontWeight = FontWeight.Bold,
                    color = fgColor
                )
            }
        }
    }
}
