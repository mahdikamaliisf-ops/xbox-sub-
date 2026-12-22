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

// Matte obsidian console palette — zero neon blur clutter
val XboxNeon = Color(0xFF22C55E)
val XboxBrightNeon = Color(0xFF4ADE80)
val XboxGreen = Color(0xFF14532D)
val CyberCyan = Color(0xFF38BDF8)
val SubtitleYellow = Color(0xFFFACC15)
val AlertRed = Color(0xFFEF4444)
val DarkBackground = Color(0xFF0B0D10)
val DarkSurface = Color(0xFF13161B)
val DarkSurfaceCard = Color(0xFF181C23)
val DarkSurfaceVariant = Color(0xFF20252E)
val BorderHighlight = Color(0xFF2A313C)
val TextPrimary = Color(0xFFF3F4F6)
val TextSecondary = Color(0xFF9CA3AF)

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
    border = Color(0xFF2A313C)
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

// Crisp console geometry (6 / 8 / 10 dp)
val TvShapes = Shapes(
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(10.dp)
)

private val TvTypography = Typography(
    displaySmall = TextStyle(fontFamily = VazirmatnFamily, fontWeight = FontWeight.Bold, fontSize = 24.sp),
    titleLarge = TextStyle(fontFamily = VazirmatnFamily, fontWeight = FontWeight.Bold, fontSize = 18.sp),
    titleMedium = TextStyle(fontFamily = VazirmatnFamily, fontWeight = FontWeight.Bold, fontSize = 15.sp),
    titleSmall = TextStyle(fontFamily = VazirmatnFamily, fontWeight = FontWeight.Bold, fontSize = 13.sp),
    bodyLarge = TextStyle(fontFamily = VazirmatnFamily, fontWeight = FontWeight.Normal, fontSize = 14.sp),
    bodyMedium = TextStyle(fontFamily = VazirmatnFamily, fontWeight = FontWeight.Normal, fontSize = 12.sp),
    bodySmall = TextStyle(fontFamily = VazirmatnFamily, fontWeight = FontWeight.Normal, fontSize = 11.sp),
    labelMedium = TextStyle(fontFamily = VazirmatnFamily, fontWeight = FontWeight.Medium, fontSize = 11.sp),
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
