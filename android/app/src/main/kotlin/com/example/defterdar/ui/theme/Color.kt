package com.example.defterdar.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Immutable
data class DefterdarPalette(
    val canvasBg: Color,
    val surfaceCard: Color,
    val surfaceSubtle: Color,
    val surfaceElevated: Color,
    val borderHairline: Color,
    val borderStrong: Color,
    val inkPrimary: Color,
    val inkSecondary: Color,
    val inkMuted: Color,
    val brandNavy: Color,
    val brandNavyDark: Color,
    val brandNavySoft: Color,
    val brandNavyBorder: Color,
    val emerald: Color,
    val emeraldDark: Color,
    val emeraldSoft: Color,
    val emeraldBorder: Color,
    // Geriye dönük uyumluluk alanları: yeni tasarım dilinde altın ve mor kaldırıldı, lacivert vurguya eşlenir.
    val gold: Color,
    val goldDark: Color,
    val goldSoft: Color,
    val goldBorder: Color,
    val coral: Color,
    val coralDark: Color,
    val coralSoft: Color,
    val coralBorder: Color,
    val indigo: Color,
    val indigoDark: Color,
    val indigoSoft: Color,
    val indigoBorder: Color,
    // İşlem kategori rozetleri için yumuşak anlamsal tonlar (açık/koyu tema uyumlu)
    val amberSoft: Color,
    val amberFg: Color,
    val orangeSoft: Color,
    val orangeFg: Color,
    val skySoft: Color,
    val skyFg: Color,
    val violetSoft: Color,
    val violetFg: Color
)

val LightDefterdarPalette = DefterdarPalette(
    canvasBg = Color(0xFFF6F8FB),
    surfaceCard = Color(0xFFFFFFFF),
    surfaceSubtle = Color(0xFFF1F5F9),
    surfaceElevated = Color(0xFFFFFFFF),
    borderHairline = Color(0xFFE2E8F0),
    borderStrong = Color(0xFFCBD5E1),
    inkPrimary = Color(0xFF0F172A),
    inkSecondary = Color(0xFF475569),
    inkMuted = Color(0xFF94A3B8),
    brandNavy = Color(0xFF1E3A8A),
    brandNavyDark = Color(0xFF0F172A),
    brandNavySoft = Color(0xFFEFF6FF),
    brandNavyBorder = Color(0xFFBFDBFE),
    emerald = Color(0xFF059669),
    emeraldDark = Color(0xFF047857),
    emeraldSoft = Color(0xFFECFDF5),
    emeraldBorder = Color(0xFFA7F3D0),
    gold = Color(0xFF1E3A8A),
    goldDark = Color(0xFF1E3A8A),
    goldSoft = Color(0xFFEFF6FF),
    goldBorder = Color(0xFFBFDBFE),
    coral = Color(0xFFDC2626),
    coralDark = Color(0xFFB91C1C),
    coralSoft = Color(0xFFFEF2F2),
    coralBorder = Color(0xFFFECACA),
    indigo = Color(0xFF1E3A8A),
    indigoDark = Color(0xFF1E3A8A),
    indigoSoft = Color(0xFFEFF6FF),
    indigoBorder = Color(0xFFBFDBFE),
    amberSoft = Color(0xFFFEF3C7),
    amberFg = Color(0xFFB45309),
    orangeSoft = Color(0xFFFFEDD5),
    orangeFg = Color(0xFFC2410C),
    skySoft = Color(0xFFE0F2FE),
    skyFg = Color(0xFF0369A1),
    violetSoft = Color(0xFFF3E8FF),
    violetFg = Color(0xFF7E22CE)
)

val DarkDefterdarPalette = DefterdarPalette(
    canvasBg = Color(0xFF0B1220),
    surfaceCard = Color(0xFF131D33),
    surfaceSubtle = Color(0xFF1C2944),
    surfaceElevated = Color(0xFF18243D),
    borderHairline = Color(0xFF253554),
    borderStrong = Color(0xFF364B73),
    inkPrimary = Color(0xFFF1F5F9),
    inkSecondary = Color(0xFF94A3B8),
    inkMuted = Color(0xFF64748B),
    brandNavy = Color(0xFF60A5FA),
    brandNavyDark = Color(0xFF1E3A8A),
    brandNavySoft = Color(0xFF172544),
    brandNavyBorder = Color(0xFF2B467C),
    emerald = Color(0xFF10B981),
    emeraldDark = Color(0xFF34D399),
    emeraldSoft = Color(0xFF0D2B24),
    emeraldBorder = Color(0xFF155E4B),
    gold = Color(0xFF60A5FA),
    goldDark = Color(0xFF93C5FD),
    goldSoft = Color(0xFF172544),
    goldBorder = Color(0xFF2B467C),
    coral = Color(0xFFEF4444),
    coralDark = Color(0xFFF87171),
    coralSoft = Color(0xFF31161C),
    coralBorder = Color(0xFF742A34),
    indigo = Color(0xFF60A5FA),
    indigoDark = Color(0xFF93C5FD),
    indigoSoft = Color(0xFF172544),
    indigoBorder = Color(0xFF2B467C),
    amberSoft = Color(0xFF332510),
    amberFg = Color(0xFFFBBF24),
    orangeSoft = Color(0xFF341D12),
    orangeFg = Color(0xFFFB923C),
    skySoft = Color(0xFF0E293B),
    skyFg = Color(0xFF38BDF8),
    violetSoft = Color(0xFF271A3A),
    violetFg = Color(0xFFC084FC)
)

val LocalDefterdarPalette = staticCompositionLocalOf { LightDefterdarPalette }

/**
 * Defterdar — Aydınlık ve Koyu tema uyumlu renk token'ları.
 *
 * Yeni tasarım dili:
 * - Zemin ve lacivert vurgu korunur.
 * - Gider yazısı nötr ([Expense]), gelir yeşil ([Income]), gecikme ve uyarı kırmızı ([Danger]).
 * - Altın ve mor kullanımı kaldırılmıştır; eski [Gold] ve [Indigo] adları mevcut ekranları
 *   kırmamak için lacivert vurguya yönlendirilir.
 */
object DefterdarColors {
    val CanvasBg: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.canvasBg
    val SurfaceCard: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.surfaceCard
    val SurfaceSubtle: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.surfaceSubtle
    val SurfaceElevated: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.surfaceElevated
    val BorderHairline: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.borderHairline
    val BorderStrong: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.borderStrong
    val Divider: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.borderHairline

    val InkPrimary: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.inkPrimary
    val InkSecondary: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.inkSecondary
    val InkMuted: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.inkMuted

    // Anlamsal (semantic) renk token'ları
    val Accent: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.brandNavy
    val AccentDark: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.brandNavyDark
    val AccentSoft: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.brandNavySoft
    val AccentBorder: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.brandNavyBorder

    /** Gider tutarı yazısı — nötr. */
    val Expense: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.inkPrimary

    /** Gelir tutarı — yeşil. */
    val Income: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.emerald
    val IncomeDark: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.emeraldDark
    val IncomeSoft: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.emeraldSoft
    val IncomeBorder: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.emeraldBorder

    /** Gecikme, uyarı ve hata — kırmızı. */
    val Danger: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.coral
    val DangerDark: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.coralDark
    val DangerSoft: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.coralSoft
    val DangerBorder: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.coralBorder

    // Mevcut ekranlarla geriye dönük uyumlu token adları
    val BrandNavy: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.brandNavy
    val BrandNavyDark: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.brandNavyDark
    val BrandNavySoft: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.brandNavySoft
    val BrandNavyBorder: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.brandNavyBorder

    val Emerald: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.emerald
    val EmeraldDark: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.emeraldDark
    val EmeraldSoft: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.emeraldSoft
    val EmeraldBorder: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.emeraldBorder

    val Gold: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.gold
    val GoldDark: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.goldDark
    val GoldSoft: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.goldSoft
    val GoldBorder: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.goldBorder

    val Coral: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.coral
    val CoralDark: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.coralDark
    val CoralSoft: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.coralSoft
    val CoralBorder: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.coralBorder

    val Indigo: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.indigo
    val IndigoDark: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.indigoDark
    val IndigoSoft: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.indigoSoft
    val IndigoBorder: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.indigoBorder

    // Kategori rozet tonları
    val BadgeAmberSoft: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.amberSoft
    val BadgeAmberFg: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.amberFg
    val BadgeOrangeSoft: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.orangeSoft
    val BadgeOrangeFg: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.orangeFg
    val BadgeSkySoft: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.skySoft
    val BadgeSkyFg: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.skyFg
    val BadgeVioletSoft: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.violetSoft
    val BadgeVioletFg: Color @Composable @ReadOnlyComposable get() = LocalDefterdarPalette.current.violetFg
}
