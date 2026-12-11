package com.example.ui.theme

import androidx.compose.ui.graphics.Color
import com.example.model.XboxThemePreset

val XboxGreen = Color(0xFF107C10)
val XboxNeon = Color(0xFF00D26A)
val CyberCyan = Color(0xFF00E5FF)
val SubtitleYellow = Color(0xFFFFD600)
val AlertRed = Color(0xFFEF4444)
val DarkBackground = Color(0xFF080B10)
val DarkSurface = Color(0xFF101622)
val DarkSurfaceVariant = Color(0xFF1A2332)
val DarkSurfaceCard = Color(0xFF161F2E)
val TextPrimary = Color(0xFFF8FAFC)
val TextSecondary = Color(0xFF94A3B8)
val BorderHighlight = Color(0x3300D26A)

data class ThemeColors(
    val background: Color,
    val surface: Color,
    val card: Color,
    val accent: Color,
    val secondary: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val overlayBg: Color,
    val border: Color
)

fun XboxThemePreset.toThemeColors(): ThemeColors = ThemeColors(
    background = Color(bgHex),
    surface = Color(surfaceHex),
    card = Color(cardHex),
    accent = Color(accentHex),
    secondary = Color(secondaryHex),
    textPrimary = Color(textPrimaryHex),
    textSecondary = Color(0xFF94A3B8),
    overlayBg = Color(overlayBgHex),
    border = Color(accentHex).copy(alpha = 0.30f)
)
