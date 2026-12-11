package com.example.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.XboxThemePreset
import com.example.ui.theme.LocalXboxThemeColors

/**
 * Full-screen game-matched backdrop layer with smooth crossfade and readable dark scrim
 * so every theme renders its signature visual world behind translucent glassmorphic cards.
 */
@Composable
fun GameThemeBackground(
    preset: XboxThemePreset,
    modifier: Modifier = Modifier
) {
    val palette = LocalXboxThemeColors.current

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        Crossfade(
            targetState = preset,
            animationSpec = tween(durationMillis = 450),
            label = "game_theme_backdrop"
        ) { activePreset ->
            val drawableRes = activePreset.backgroundDrawableOrNull()
            Box(modifier = Modifier.fillMaxSize()) {
                if (drawableRes != null) {
                    Image(
                        painter = painterResource(id = drawableRes),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        alpha = 0.64f,
                        modifier = Modifier.fillMaxSize()
                    )
                    // Calibrated atmospheric scrim for crisp Persian text legibility + top status bar clarity
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        palette.background.copy(alpha = 0.80f),
                                        palette.background.copy(alpha = 0.44f),
                                        palette.background.copy(alpha = 0.68f),
                                        palette.background.copy(alpha = 0.90f)
                                    )
                                )
                            )
                    )
                    // Subtle theme neon corner glow
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(
                                        palette.accent.copy(alpha = 0.14f),
                                        Color.Transparent
                                    )
                                )
                            )
                    )
                } else {
                    // STEALTH_OLED: pure #000000 with delicate tactical vector grid
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val stepPx = 44.dp.toPx()
                        val gridColor = palette.accent.copy(alpha = 0.06f)
                        var x = 0f
                        while (x <= size.width) {
                            drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                            x += stepPx
                        }
                        var y = 0f
                        while (y <= size.height) {
                            drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                            y += stepPx
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(
                                        palette.accent.copy(alpha = 0.08f),
                                        Color.Transparent
                                    )
                                )
                            )
                    )
                }
            }
        }
    }
}

private fun XboxThemePreset.backgroundDrawableOrNull(): Int? = when (this) {
    XboxThemePreset.GTA_VI -> R.drawable.bg_theme_gta_vi
    XboxThemePreset.XBOX_NEON -> R.drawable.bg_theme_xbox_halo
    XboxThemePreset.CYBER_EDGE -> R.drawable.bg_theme_cyberpunk
    XboxThemePreset.CRIMSON_MYTH -> R.drawable.bg_theme_crimson_myth
    XboxThemePreset.HORIZON_ROYAL -> R.drawable.bg_theme_horizon_royal
    XboxThemePreset.STEALTH_OLED -> null
}

@Composable
fun Modifier.glassSurface(
    cornerRadius: Dp = 18.dp,
    accentTint: Color? = null,
    borderColor: Color? = null,
    fillAlpha: Float = 0.56f
): Modifier {
    val palette = LocalXboxThemeColors.current
    val shape = RoundedCornerShape(cornerRadius)
    val baseFill = accentTint ?: palette.card
    val edgeAccent = borderColor ?: palette.border
    return this
        .clip(shape)
        .background(
            Brush.verticalGradient(
                colors = listOf(
                    baseFill.copy(alpha = fillAlpha),
                    palette.surface.copy(alpha = (fillAlpha + 0.12f).coerceAtMost(0.86f))
                )
            )
        )
        .border(
            width = 1.dp,
            brush = Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.24f),
                    edgeAccent.copy(alpha = 0.55f),
                    palette.secondary.copy(alpha = 0.22f)
                )
            ),
            shape = shape
        )
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 18.dp,
    accentTint: Color? = null,
    borderColor: Color? = null,
    fillAlpha: Float = 0.56f,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier.glassSurface(
            cornerRadius = cornerRadius,
            accentTint = accentTint,
            borderColor = borderColor,
            fillAlpha = fillAlpha
        ),
        content = content
    )
}
