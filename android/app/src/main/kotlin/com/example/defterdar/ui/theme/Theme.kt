package com.example.defterdar.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
    primary = DarkDefterdarPalette.brandNavy,
    onPrimary = Color(0xFF0B1220),
    primaryContainer = DarkDefterdarPalette.brandNavySoft,
    onPrimaryContainer = DarkDefterdarPalette.brandNavy,
    secondary = DarkDefterdarPalette.emerald,
    onSecondary = Color(0xFF0B1220),
    secondaryContainer = DarkDefterdarPalette.emeraldSoft,
    onSecondaryContainer = DarkDefterdarPalette.emeraldDark,
    tertiary = DarkDefterdarPalette.brandNavy,
    onTertiary = Color(0xFF0B1220),
    tertiaryContainer = DarkDefterdarPalette.surfaceSubtle,
    onTertiaryContainer = DarkDefterdarPalette.inkSecondary,
    error = DarkDefterdarPalette.coral,
    onError = Color.White,
    errorContainer = DarkDefterdarPalette.coralSoft,
    onErrorContainer = DarkDefterdarPalette.coralDark,
    background = DarkDefterdarPalette.canvasBg,
    onBackground = DarkDefterdarPalette.inkPrimary,
    surface = DarkDefterdarPalette.surfaceCard,
    onSurface = DarkDefterdarPalette.inkPrimary,
    surfaceVariant = DarkDefterdarPalette.surfaceSubtle,
    onSurfaceVariant = DarkDefterdarPalette.inkSecondary,
    outline = DarkDefterdarPalette.borderStrong,
    outlineVariant = DarkDefterdarPalette.borderHairline
)

private val LightColorScheme = lightColorScheme(
    primary = LightDefterdarPalette.brandNavy,
    onPrimary = Color.White,
    primaryContainer = LightDefterdarPalette.brandNavySoft,
    onPrimaryContainer = LightDefterdarPalette.brandNavy,
    secondary = LightDefterdarPalette.emerald,
    onSecondary = Color.White,
    secondaryContainer = LightDefterdarPalette.emeraldSoft,
    onSecondaryContainer = LightDefterdarPalette.emeraldDark,
    tertiary = LightDefterdarPalette.brandNavy,
    onTertiary = Color.White,
    tertiaryContainer = LightDefterdarPalette.surfaceSubtle,
    onTertiaryContainer = LightDefterdarPalette.inkSecondary,
    error = LightDefterdarPalette.coral,
    onError = Color.White,
    errorContainer = LightDefterdarPalette.coralSoft,
    onErrorContainer = LightDefterdarPalette.coralDark,
    background = LightDefterdarPalette.canvasBg,
    onBackground = LightDefterdarPalette.inkPrimary,
    surface = LightDefterdarPalette.surfaceCard,
    onSurface = LightDefterdarPalette.inkPrimary,
    surfaceVariant = LightDefterdarPalette.surfaceSubtle,
    onSurfaceVariant = LightDefterdarPalette.inkSecondary,
    outline = LightDefterdarPalette.borderStrong,
    outlineVariant = LightDefterdarPalette.borderHairline
)

@Composable
fun DefterdarTheme(
    darkTheme: Boolean = false,
    dynamicColor: Boolean = false,
    reducedMotion: Boolean = rememberReducedMotion(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val palette = if (darkTheme) DarkDefterdarPalette else LightDefterdarPalette

    CompositionLocalProvider(
        LocalDefterdarPalette provides palette,
        LocalReducedMotion provides reducedMotion
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = DefterdarMaterialShapes,
            content = content
        )
    }
}
