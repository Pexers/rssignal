package com.pexers.rssignal.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Ink, paper and one signal orange. The web app uses the same values (web/styles.css). */
val LightColors = lightColorScheme(
    primary = Color(0xFFD9480F),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFBE9E0),
    onPrimaryContainer = Color(0xFF5A1D04),
    secondary = Color(0xFF68645E),
    secondaryContainer = Color(0xFFFBE9E0),
    onSecondaryContainer = Color(0xFF5A1D04),
    background = Color(0xFFF6F4F1),
    onBackground = Color(0xFF14161C),
    surface = Color(0xFFF6F4F1),
    onSurface = Color(0xFF14161C),
    surfaceVariant = Color(0xFFFFFFFF),
    onSurfaceVariant = Color(0xFF68645E),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFEEEBE6),
    outline = Color(0xFFD9D3CC),
    outlineVariant = Color(0xFFE3DED6),
    error = Color(0xFFB42318),
)

val DarkColors = darkColorScheme(
    primary = Color(0xFFFF6A33),
    onPrimary = Color(0xFF1A0A03),
    primaryContainer = Color(0xFF3A1A0C),
    onPrimaryContainer = Color(0xFFFFD9C7),
    secondary = Color(0xFF9B988F),
    secondaryContainer = Color(0xFF3A1A0C),
    onSecondaryContainer = Color(0xFFFFD9C7),
    background = Color(0xFF0E0F13),
    onBackground = Color(0xFFECEBE8),
    surface = Color(0xFF0E0F13),
    onSurface = Color(0xFFECEBE8),
    surfaceVariant = Color(0xFF16181E),
    onSurfaceVariant = Color(0xFF9B988F),
    surfaceContainer = Color(0xFF16181E),
    surfaceContainerHigh = Color(0xFF1F222A),
    surfaceContainerHighest = Color(0xFF262A33),
    outline = Color(0xFF3A3E48),
    outlineVariant = Color(0xFF2A2D36),
    error = Color(0xFFF07A70),
)

private val Base = Typography()
private val AppTypography = Base.copy(
    headlineSmall = Base.headlineSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp),
    titleMedium = Base.titleMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
)

@Composable
fun RSSignalTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        typography = AppTypography,
        content = content,
    )
}
