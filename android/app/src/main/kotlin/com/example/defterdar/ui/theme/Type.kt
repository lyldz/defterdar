package com.example.defterdar.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Defterdar tipografi ölçeği:
 * - Telefonun kendi sistem yazı tipi ([FontFamily.Default])
 * - 4 sabit boy: Tutar 34sp, Başlık 18sp, Metin 15sp, Küçük 12sp
 * - Tüm tutarlar eşit genişlikli rakamlarla (`tnum`)
 */
object DefterdarType {
    const val AmountSp = 34
    const val TitleSp = 18
    const val BodySp = 15
    const val CaptionSp = 12

    val Amount = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = AmountSp.sp,
        lineHeight = 40.sp,
        letterSpacing = (-0.5).sp,
        fontFeatureSettings = "tnum"
    )

    val Title = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.SemiBold,
        fontSize = TitleSp.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.2).sp
    )

    val Body = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = BodySp.sp,
        lineHeight = 22.sp
    )

    val BodyMedium = Body.copy(fontWeight = FontWeight.Medium)

    val BodyStrong = Body.copy(fontWeight = FontWeight.SemiBold)

    val Caption = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = CaptionSp.sp,
        lineHeight = 16.sp
    )

    /** Eşit genişlikli rakamlı tutar stilleri. */
    val AmountTitle = Title.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum")
    val AmountBody = Body.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
    val AmountCaption = Caption.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
}

val Typography = Typography(
    displayLarge = DefterdarType.Amount,
    displayMedium = DefterdarType.Amount,
    displaySmall = DefterdarType.Amount,
    headlineLarge = DefterdarType.Title,
    headlineMedium = DefterdarType.Title,
    headlineSmall = DefterdarType.Title,
    titleLarge = DefterdarType.Title,
    titleMedium = DefterdarType.Title,
    titleSmall = DefterdarType.BodyStrong,
    bodyLarge = DefterdarType.Body,
    bodyMedium = DefterdarType.Body,
    bodySmall = DefterdarType.Caption,
    labelLarge = DefterdarType.BodyStrong,
    labelMedium = DefterdarType.Caption,
    labelSmall = DefterdarType.Caption
)

/** Tüm parasal tutarlarda hizalı rakam (tabular-nums) görünümü için yardımcı stil. */
fun moneyStyle(
    sizeSp: Int = DefterdarType.BodySp,
    weight: FontWeight = FontWeight.Bold
): TextStyle = TextStyle(
    fontFamily = FontFamily.Default,
    fontWeight = weight,
    fontSize = sizeSp.sp,
    letterSpacing = if (sizeSp >= DefterdarType.AmountSp) (-0.5).sp else (-0.2).sp,
    fontFeatureSettings = "tnum"
)
