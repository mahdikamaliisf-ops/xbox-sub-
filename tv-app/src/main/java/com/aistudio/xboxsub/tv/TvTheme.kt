package com.aistudio.xboxsub.tv

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val XboxNeon = Color(0xFF00D26A)
val XboxBrightNeon = Color(0xFF00FF66)
val XboxGreen = Color(0xFF107C10)
val CyberCyan = Color(0xFF00E5FF)
val SubtitleYellow = Color(0xFFFFD600)
val AlertRed = Color(0xFFEF4444)
val DarkBackground = Color(0xFF080B10)
val DarkSurface = Color(0xFF101622)
val DarkSurfaceCard = Color(0xFF161F2E)
val DarkSurfaceVariant = Color(0xFF1E293B)
val BorderHighlight = Color(0xFF28384F)
val TextPrimary = Color(0xFFF8FAFC)
val TextSecondary = Color(0xFF94A3B8)

val VazirmatnFamily = FontFamily(Font(R.font.vazirmatn, FontWeight.Normal))
val SpaceGroteskFamily = FontFamily(Font(R.font.space_grotesk, FontWeight.Normal))
val JetBrainsMonoFamily = FontFamily(Font(R.font.jetbrains_mono, FontWeight.Normal))

data class TvThemePalette(
    val background: Color,
    val surface: Color,
    val card: Color,
    val accent: Color,
    val secondary: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val border: Color
)

fun TvThemePreset.toPalette(): TvThemePalette = TvThemePalette(
    background = Color(bgHex),
    surface = Color(surfaceHex),
    card = Color(cardHex),
    accent = Color(accentHex),
    secondary = Color(secondaryHex),
    textPrimary = Color(textPrimaryHex),
    textSecondary = TextSecondary,
    border = Color(accentHex).copy(alpha = 0.30f)
)

val LocalTvThemePalette = staticCompositionLocalOf {
    TvThemePreset.XBOX_NEON.toPalette()
}

fun TvFontChoice.toComposeFontFamily(): FontFamily = when (this) {
    TvFontChoice.VAZIRMATN -> VazirmatnFamily
    TvFontChoice.SPACE_GROTESK -> SpaceGroteskFamily
    TvFontChoice.JETBRAINS_MONO -> JetBrainsMonoFamily
    TvFontChoice.SYSTEM -> FontFamily.Default
}

val TvShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp)
)

private val TvTypography = Typography(
    displaySmall = TextStyle(fontFamily = VazirmatnFamily, fontWeight = FontWeight.Black, fontSize = 28.sp),
    titleLarge = TextStyle(fontFamily = VazirmatnFamily, fontWeight = FontWeight.Bold, fontSize = 20.sp),
    titleMedium = TextStyle(fontFamily = VazirmatnFamily, fontWeight = FontWeight.Bold, fontSize = 16.sp),
    titleSmall = TextStyle(fontFamily = VazirmatnFamily, fontWeight = FontWeight.Bold, fontSize = 14.sp),
    bodyLarge = TextStyle(fontFamily = VazirmatnFamily, fontWeight = FontWeight.Normal, fontSize = 15.sp),
    bodyMedium = TextStyle(fontFamily = VazirmatnFamily, fontWeight = FontWeight.Normal, fontSize = 13.sp),
    bodySmall = TextStyle(fontFamily = VazirmatnFamily, fontWeight = FontWeight.Normal, fontSize = 12.sp),
    labelMedium = TextStyle(fontFamily = VazirmatnFamily, fontWeight = FontWeight.Medium, fontSize = 12.sp),
    labelSmall = TextStyle(fontFamily = VazirmatnFamily, fontWeight = FontWeight.Medium, fontSize = 10.sp)
)

@Composable
fun TvAppTheme(
    preset: TvThemePreset = TvThemePreset.XBOX_NEON,
    content: @Composable () -> Unit
) {
    val palette = remember(preset) { preset.toPalette() }
    val scheme = remember(palette) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = Color.Black,
            primaryContainer = XboxGreen,
            onPrimaryContainer = Color.White,
            secondary = palette.secondary,
            onSecondary = Color.Black,
            tertiary = SubtitleYellow,
            onTertiary = Color.Black,
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.card,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.border
        )
    }
    CompositionLocalProvider(LocalTvThemePalette provides palette) {
        MaterialTheme(
            colorScheme = scheme,
            shapes = TvShapes,
            typography = TvTypography,
            content = content
        )
    }
}
