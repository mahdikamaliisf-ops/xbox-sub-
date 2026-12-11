package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.model.XboxThemePreset

val LocalXboxThemeColors = staticCompositionLocalOf {
    XboxThemePreset.XBOX_NEON.toThemeColors()
}

val XboxShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp)
)

@Composable
fun XboxSubTheme(
    preset: XboxThemePreset = XboxThemePreset.XBOX_NEON,
    content: @Composable () -> Unit
) {
    val palette = preset.toThemeColors()

    val colorScheme = darkColorScheme(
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

    CompositionLocalProvider(LocalXboxThemeColors provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            shapes = XboxShapes,
            typography = Typography,
            content = content
        )
    }
}
