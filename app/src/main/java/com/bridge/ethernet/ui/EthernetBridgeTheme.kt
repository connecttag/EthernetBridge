package com.bridge.ethernet.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.bridge.ethernet.model.BridgeThemeMode

object EthernetBrandColors {
    val DeepSlate = Color(0xFF061016)
    val CardSlate = Color(0xFF0E1D27)
    val CardElevated = Color(0xFF142836)
    val CardBorder = Color(0xFF1E3C52)
    val TealPrimary = Color(0xFF14B8A6)
    val CyanAccent = Color(0xFF06B6D4)
    val EmeraldActive = Color(0xFF10B981)
    val AmberWarning = Color(0xFFF59E0B)
    val CrimsonError = Color(0xFFEF4444)
    val TerminalBg = Color(0xFF040A0E)
}

private val EthernetDarkColorScheme = darkColorScheme(
    primary = Color(0xFF14B8A6),
    onPrimary = Color(0xFF022C22),
    primaryContainer = Color(0xFF115E59),
    onPrimaryContainer = Color(0xFFCCFBF1),
    secondary = Color(0xFF06B6D4),
    onSecondary = Color(0xFF042F2E),
    secondaryContainer = Color(0xFF155E75),
    onSecondaryContainer = Color(0xFFCFFAFE),
    tertiary = Color(0xFFF59E0B),
    onTertiary = Color(0xFF2D1600),
    background = EthernetBrandColors.DeepSlate,
    onBackground = Color(0xFFF1F5F9),
    surface = EthernetBrandColors.CardSlate,
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = EthernetBrandColors.CardElevated,
    onSurfaceVariant = Color(0xFF94A3B8),
    outline = EthernetBrandColors.CardBorder,
    error = EthernetBrandColors.CrimsonError
)

private val EthernetLightColorScheme = lightColorScheme(
    primary = Color(0xFF0D9488),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCCFBF1),
    onPrimaryContainer = Color(0xFF134E4A),
    secondary = Color(0xFF0284C7),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF0C4A6E),
    tertiary = Color(0xFFD97706),
    onTertiary = Color.White,
    background = Color(0xFFF8FAFC),
    onBackground = Color(0xFF0F172A),
    surface = Color.White,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFF475569),
    outline = Color(0xFFCBD5E1),
    error = Color(0xFFDC2626)
)

private val EthernetShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp)
)

@Composable
fun EthernetBridgeTheme(
    themeMode: BridgeThemeMode,
    content: @Composable () -> Unit
) {
    val useDark = when (themeMode) {
        BridgeThemeMode.DARK -> true
        BridgeThemeMode.LIGHT -> false
        BridgeThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (useDark) EthernetDarkColorScheme else EthernetLightColorScheme,
        shapes = EthernetShapes,
        content = content
    )
}
