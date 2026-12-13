package com.example.defterdar.ui.shell

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.defterdar.BuildConfig
import com.example.defterdar.R
import com.example.defterdar.ui.motion.SheetSpringEnter
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.DefterdarCorners
import com.example.defterdar.ui.theme.DefterdarSpacing
import com.example.defterdar.ui.theme.DefterdarSurface
import com.example.defterdar.ui.theme.DefterdarType
import com.example.defterdar.update.UpdateManager
import com.example.defterdar.update.UpdatePhase
import com.example.defterdar.update.UpdaterStatus

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdateSheet(
    status: UpdaterStatus,
    onDismiss: () -> Unit,
    onCheckAgain: () -> Unit,
    onStartOrInstall: () -> Unit,
    onCancelDownload: () -> Unit
) {
    val context = LocalContext.current
    val release = status.release
    val isBusy = status.phase == UpdatePhase.DOWNLOADING || status.phase == UpdatePhase.VERIFYING

    ModalBottomSheet(
        onDismissRequest = { if (!isBusy) onDismiss() },
        containerColor = DefterdarColors.SurfaceCard,
        shape = DefterdarCorners.TopSheetShape
    ) {
        SheetSpringEnter {
            Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = DefterdarSpacing.Lg)
                .padding(bottom = DefterdarSpacing.Xl),
            verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Md)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Md)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_brand_badge),
                    contentDescription = "Defterdar Logo",
                    modifier = Modifier
                        .size(44.dp)
                        .clip(DefterdarCorners.CardShape)
                )
                Column {
                    Text(
                        text = if (release != null) "Defterdar v${release.versionName}" else "Uygulama Güncelleyici",
                        style = DefterdarType.Title,
                        color = DefterdarColors.InkPrimary
                    )
                    val subtitle = when {
                        status.phase == UpdatePhase.CHECKING -> "Sunucudan sürüm bilgisi alınıyor..."
                        release != null -> {
                            val sizeText = UpdateManager.formatFileSize(release.apkSize)
                            val cmp = "v${BuildConfig.VERSION_NAME} → v${release.versionName}"
                            if (sizeText.isNotBlank()) "$cmp • $sizeText" else cmp
                        }
                        status.phase == UpdatePhase.UP_TO_DATE -> "Yüklü sürüm güncel: v${BuildConfig.VERSION_NAME}"
                        status.phase == UpdatePhase.ERROR -> "Güncelleme işlemi tamamlanamadı"
                        else -> "Yüklü sürüm: v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
                    }
                    Text(
                        text = subtitle,
                        style = DefterdarType.Caption,
                        color = if (status.phase == UpdatePhase.ERROR) DefterdarColors.Danger else DefterdarColors.IncomeDark,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            if (status.phase == UpdatePhase.CHECKING) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = DefterdarColors.Accent,
                    trackColor = DefterdarColors.SurfaceSubtle
                )
            }

            if (release != null && release.releaseNotes.isNotBlank()) {
                Surface(
                    shape = DefterdarCorners.CardShape,
                    color = DefterdarColors.SurfaceSubtle,
                    border = BorderStroke(DefterdarSurface.DividerThickness, DefterdarColors.Divider),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 200.dp)
                ) {
                    Text(
                        text = release.releaseNotes,
                        style = DefterdarType.Body,
                        color = DefterdarColors.InkPrimary,
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(DefterdarSpacing.Md)
                    )
                }
            }

            if (status.phase == UpdatePhase.DOWNLOADING) {
                val dlText = UpdateManager.formatFileSize(status.downloadedBytes)
                val totText = UpdateManager.formatFileSize(status.totalBytes)
                val bytesInfo = if (totText.isNotBlank()) "$dlText / $totText" else dlText
                Column(verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Xs)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (bytesInfo.isNotBlank()) "APK indiriliyor ($bytesInfo)..." else "APK indiriliyor...",
                            style = DefterdarType.Caption,
                            fontWeight = FontWeight.SemiBold,
                            color = DefterdarColors.InkSecondary
                        )
                        Text(
                            text = "${(status.progress * 100).toInt()}%",
                            style = DefterdarType.AmountCaption,
                            color = DefterdarColors.Accent
                        )
                    }
                    LinearProgressIndicator(
                        progress = { status.progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = DefterdarColors.Income,
                        trackColor = DefterdarColors.SurfaceSubtle,
                        drawStopIndicator = {}
                    )
                }
            }

            if (status.phase == UpdatePhase.VERIFYING) {
                Column(verticalArrangement = Arrangement.spacedBy(DefterdarSpacing.Xs)) {
                    Text(
                        text = "APK bütünlüğü ve imza doğrulanıyor...",
                        style = DefterdarType.Caption,
                        fontWeight = FontWeight.SemiBold,
                        color = DefterdarColors.Accent
                    )
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = DefterdarColors.Accent,
                        trackColor = DefterdarColors.SurfaceSubtle
                    )
                }
            }

            if (status.phase == UpdatePhase.READY_TO_INSTALL) {
                Surface(
                    shape = DefterdarCorners.CardShape,
                    color = DefterdarColors.IncomeSoft,
                    border = BorderStroke(DefterdarSurface.DividerThickness, DefterdarColors.IncomeBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = status.message.ifBlank { "APK doğrulandı ve kuruluma hazır." },
                        style = DefterdarType.Caption,
                        fontWeight = FontWeight.SemiBold,
                        color = DefterdarColors.IncomeDark,
                        modifier = Modifier.padding(DefterdarSpacing.Md)
                    )
                }
            }

            if (status.phase == UpdatePhase.NEEDS_INSTALL_PERMISSION) {
                Surface(
                    shape = DefterdarCorners.CardShape,
                    color = DefterdarColors.DangerSoft,
                    border = BorderStroke(DefterdarSurface.DividerThickness, DefterdarColors.DangerBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = status.message.ifBlank {
                            "Kurulum için Defterdar uygulamasına 'Bilinmeyen uygulamaları yükle' izni vermeniz gerekir. İzni açıp geri döndüğünüzde kurulum otomatik devam eder."
                        },
                        style = DefterdarType.Caption,
                        fontWeight = FontWeight.SemiBold,
                        color = DefterdarColors.DangerDark,
                        modifier = Modifier.padding(DefterdarSpacing.Md)
                    )
                }
            }

            if (status.phase == UpdatePhase.ERROR && status.message.isNotBlank()) {
                Surface(
                    shape = DefterdarCorners.CardShape,
                    color = DefterdarColors.DangerSoft,
                    border = BorderStroke(DefterdarSurface.DividerThickness, DefterdarColors.DangerBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = status.message,
                        style = DefterdarType.Caption,
                        fontWeight = FontWeight.SemiBold,
                        color = DefterdarColors.DangerDark,
                        modifier = Modifier.padding(DefterdarSpacing.Md)
                    )
                }
            }

            when (status.phase) {
                UpdatePhase.DOWNLOADING -> {
                    OutlinedButton(
                        onClick = onCancelDownload,
                        shape = DefterdarCorners.CardShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(DefterdarSurface.MinTouchTarget)
                    ) {
                        Text("İndirmeyi İptal Et", fontWeight = FontWeight.Bold, color = DefterdarColors.Danger)
                    }
                }
                UpdatePhase.VERIFYING -> {
                    Button(
                        onClick = {},
                        enabled = false,
                        shape = DefterdarCorners.CardShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(DefterdarSurface.MinTouchTarget)
                    ) {
                        Text("Doğrulanıyor...", fontWeight = FontWeight.Bold)
                    }
                }
                UpdatePhase.READY_TO_INSTALL -> {
                    Button(
                        onClick = onStartOrInstall,
                        colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Income),
                        shape = DefterdarCorners.CardShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(DefterdarSurface.MinTouchTarget)
                    ) {
                        Text("Şimdi Kur", fontWeight = FontWeight.Bold)
                    }
                }
                UpdatePhase.NEEDS_INSTALL_PERMISSION -> {
                    Button(
                        onClick = onStartOrInstall,
                        colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Danger),
                        shape = DefterdarCorners.CardShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(DefterdarSurface.MinTouchTarget)
                    ) {
                        Text("Yükleme İznini Aç", fontWeight = FontWeight.Bold)
                    }
                }
                UpdatePhase.AVAILABLE -> {
                    Button(
                        onClick = onStartOrInstall,
                        colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Income),
                        shape = DefterdarCorners.CardShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(DefterdarSurface.MinTouchTarget)
                    ) {
                        Text("İndir ve Kur", fontWeight = FontWeight.Bold)
                    }
                }
                UpdatePhase.ERROR -> {
                    Button(
                        onClick = { if (release != null) onStartOrInstall() else onCheckAgain() },
                        colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Accent),
                        shape = DefterdarCorners.CardShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(DefterdarSurface.MinTouchTarget)
                    ) {
                        Text("Tekrar Dene", fontWeight = FontWeight.Bold)
                    }
                }
                UpdatePhase.CHECKING -> {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = DefterdarCorners.CardShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(DefterdarSurface.MinTouchTarget)
                    ) {
                        Text("Arka Planda Bekle", fontWeight = FontWeight.SemiBold)
                    }
                }
                UpdatePhase.UP_TO_DATE, UpdatePhase.IDLE -> {
                    Button(
                        onClick = onCheckAgain,
                        colors = ButtonDefaults.buttonColors(containerColor = DefterdarColors.Accent),
                        shape = DefterdarCorners.CardShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(DefterdarSurface.MinTouchTarget)
                    ) {
                        Text("Tekrar Denetle", fontWeight = FontWeight.Bold)
                    }
                }
            }

            if (status.phase == UpdatePhase.ERROR || status.phase == UpdatePhase.UP_TO_DATE || status.phase == UpdatePhase.IDLE) {
                TextButton(
                    onClick = {
                        runCatching {
                            val intent = Intent(
                                Intent.ACTION_VIEW,
                                android.net.Uri.parse("https://github.com/lyldz/defterdar/releases/latest")
                            )
                            context.startActivity(intent)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "GitHub Releases Sayfasını Aç",
                        style = DefterdarType.Caption,
                        fontWeight = FontWeight.SemiBold,
                        color = DefterdarColors.Accent
                    )
                }
            }
        }
        }
    }
}
