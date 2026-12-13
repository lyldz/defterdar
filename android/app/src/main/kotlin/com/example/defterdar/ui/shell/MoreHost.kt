package com.example.defterdar.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.defterdar.R
import com.example.defterdar.ui.screens.SettingsSection
import com.example.defterdar.ui.theme.DefterdarColors
import com.example.defterdar.ui.theme.DefterdarSpacing
import com.example.defterdar.ui.theme.DefterdarSurface
import com.example.defterdar.ui.theme.DefterdarType

private enum class MorePage(val title: String) {
    MENU("Diğer"),
    PLANNING("Planlama"),
    REPORTS("Raporlar"),
    RATES("Altın & Döviz Kurları"),
    MEALS("Taş Ocağı Yemek Sicili"),
    SETTINGS_SECURITY(SettingsSection.SECURITY_SERVER.title),
    SETTINGS_ACCOUNTING(SettingsSection.ACCOUNTING.title),
    SETTINGS_OCR_UI(SettingsSection.OCR_UI.title),
    SETTINGS_CATEGORIES(SettingsSection.CATEGORIES_BACKUP.title)
}

/**
 * Diğer sekmesi:
 * Planlama, Raporlar, Altın/Döviz Kurları, Taş Ocağı Yemek Sicili ve 4 ayrı sayfalık Ayarlar.
 */
@Composable
fun MoreHost(
    planningContent: @Composable () -> Unit,
    reportsContent: @Composable () -> Unit,
    ratesContent: @Composable () -> Unit,
    mealsContent: @Composable () -> Unit,
    settingsSectionContent: @Composable (SettingsSection) -> Unit
) {
    var currentPage by rememberSaveable { mutableStateOf(MorePage.MENU) }

    BackHandler(enabled = currentPage != MorePage.MENU) {
        currentPage = MorePage.MENU
    }

    if (currentPage == MorePage.MENU) {
        LazyColumn(
            contentPadding = PaddingValues(DefterdarSpacing.Lg),
            modifier = Modifier.fillMaxSize()
        ) {
            item {
                MoreSectionLabel("Araçlar")
                MoreMenuRow("Planlama", "Hedefler, bütçe limitleri, tekrarlayan işlemler") { currentPage = MorePage.PLANNING }
                HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
                MoreMenuRow("Raporlar", "PDF dönem karnesi ve Excel (CSV) paylaşımı") { currentPage = MorePage.REPORTS }
                HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
                MoreMenuRow("Altın & Döviz Kurları", "Canlı piyasa kurları ve manuel güncelleme") { currentPage = MorePage.RATES }
                HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
                MoreMenuRow("Taş Ocağı Yemek Sicili", "Dönemlik ve toplam yemek kayıtları") { currentPage = MorePage.MEALS }
            }

            item {
                Spacer(Modifier.height(DefterdarSpacing.Xl))
                MoreSectionLabel("Ayarlar")
                MoreMenuRow("Güvenlik & Sunucu", "PIN, 2. kullanıcı, sunucu bağlantısı ve güncellemeler") {
                    currentPage = MorePage.SETTINGS_SECURITY
                }
                HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
                MoreMenuRow("Muhasebe & Dönem", "Açılış bakiyesi, aidat, dönem başlangıcı ve kurallar") {
                    currentPage = MorePage.SETTINGS_ACCOUNTING
                }
                HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
                MoreMenuRow("Fiş OCR & Arayüz", "Tema (açık/koyu/sistem), OCR ayarları ve silme onayı") {
                    currentPage = MorePage.SETTINGS_OCR_UI
                }
                HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
                MoreMenuRow("Kategoriler & Yedekleme", "Kategori yönetimi, GitHub yedeği ve JSON aktarımı") {
                    currentPage = MorePage.SETTINGS_CATEGORIES
                }
            }
        }
    } else {
        Column(modifier = Modifier.fillMaxSize()) {
            Surface(
                color = DefterdarColors.SurfaceCard,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
                        .padding(horizontal = DefterdarSpacing.Sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DefterdarSpacing.Sm)
                ) {
                    TextButton(
                        onClick = { currentPage = MorePage.MENU },
                        modifier = Modifier.defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
                    ) {
                        Text(
                            text = "‹ Diğer",
                            style = DefterdarType.Body,
                            fontWeight = FontWeight.SemiBold,
                            color = DefterdarColors.Accent
                        )
                    }
                    Text(
                        text = currentPage.title,
                        style = DefterdarType.Title,
                        color = DefterdarColors.InkPrimary
                    )
                }
            }
            HorizontalDivider(thickness = DefterdarSurface.DividerThickness, color = DefterdarColors.Divider)
            Box(modifier = Modifier.fillMaxSize()) {
                when (currentPage) {
                    MorePage.PLANNING -> planningContent()
                    MorePage.REPORTS -> reportsContent()
                    MorePage.RATES -> ratesContent()
                    MorePage.MEALS -> mealsContent()
                    MorePage.SETTINGS_SECURITY -> settingsSectionContent(SettingsSection.SECURITY_SERVER)
                    MorePage.SETTINGS_ACCOUNTING -> settingsSectionContent(SettingsSection.ACCOUNTING)
                    MorePage.SETTINGS_OCR_UI -> settingsSectionContent(SettingsSection.OCR_UI)
                    MorePage.SETTINGS_CATEGORIES -> settingsSectionContent(SettingsSection.CATEGORIES_BACKUP)
                    MorePage.MENU -> {}
                }
            }
        }
    }
}

@Composable
private fun MoreSectionLabel(title: String) {
    Text(
        text = title,
        style = DefterdarType.Caption,
        fontWeight = FontWeight.Bold,
        color = DefterdarColors.InkMuted,
        modifier = Modifier.padding(bottom = DefterdarSpacing.Sm)
    )
}

@Composable
private fun MoreMenuRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = DefterdarSurface.MinTouchTarget)
            .clickable(onClick = onClick)
            .padding(vertical = DefterdarSpacing.Md),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = title, style = DefterdarType.BodyStrong, color = DefterdarColors.InkPrimary)
            Text(text = subtitle, style = DefterdarType.Caption, color = DefterdarColors.InkSecondary)
        }
        Icon(
            painter = painterResource(id = R.drawable.ic_chevron_right),
            contentDescription = title,
            tint = DefterdarColors.InkMuted,
            modifier = Modifier.size(18.dp)
        )
    }
}
