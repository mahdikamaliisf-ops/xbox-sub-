package com.aistudio.xboxsub.tv

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Lightweight inline console icons replacing the ~15MB material-icons-extended library on Android TV.
 * Crisp geometric 24dp strokes tailored for 10-foot living-room readability.
 */
object TvIcons {
    val Tv: ImageVector by lazy {
        strokeIcon("Tv") {
            moveTo(3f, 6f); lineTo(21f, 6f); lineTo(21f, 17f); lineTo(3f, 17f); close()
            moveTo(8f, 20f); lineTo(16f, 20f)
            moveTo(12f, 17f); lineTo(12f, 20f)
        }
    }

    val Tune: ImageVector by lazy {
        strokeIcon("Tune") {
            moveTo(4f, 6f); lineTo(20f, 6f)
            moveTo(4f, 12f); lineTo(20f, 12f)
            moveTo(4f, 18f); lineTo(20f, 18f)
            moveTo(8f, 4f); lineTo(8f, 8f)
            moveTo(16f, 10f); lineTo(16f, 14f)
            moveTo(10f, 16f); lineTo(10f, 20f)
        }
    }

    val Bookmark: ImageVector by lazy {
        strokeIcon("Bookmark") {
            moveTo(6f, 4f); lineTo(18f, 4f); lineTo(18f, 20f); lineTo(12f, 15.5f); lineTo(6f, 20f); close()
        }
    }

    val Layers: ImageVector by lazy {
        strokeIcon("Layers") {
            moveTo(12f, 3f); lineTo(21f, 8f); lineTo(12f, 13f); lineTo(3f, 8f); close()
            moveTo(3f, 12.5f); lineTo(12f, 17.5f); lineTo(21f, 12.5f)
            moveTo(3f, 16.5f); lineTo(12f, 21f); lineTo(21f, 16.5f)
        }
    }

    val Wifi: ImageVector by lazy {
        strokeIcon("Wifi") {
            moveTo(2.5f, 8.5f); curveTo(7.5f, 3.5f, 16.5f, 3.5f, 21.5f, 8.5f)
            moveTo(6f, 12f); curveTo(9.2f, 8.8f, 14.8f, 8.8f, 18f, 12f)
            moveTo(9.5f, 15.5f); curveTo(11f, 14f, 13f, 14f, 14.5f, 15.5f)
            moveTo(12f, 19f); lineTo(12.01f, 19f)
        }
    }

    val Save: ImageVector by lazy {
        strokeIcon("Save") {
            moveTo(5f, 4f); lineTo(16f, 4f); lineTo(20f, 8f); lineTo(20f, 20f); lineTo(5f, 20f); close()
            moveTo(8f, 4f); lineTo(8f, 9f); lineTo(15f, 9f); lineTo(15f, 4f)
            moveTo(8f, 20f); lineTo(8f, 14f); lineTo(16f, 14f); lineTo(16f, 20f)
        }
    }

    val Battery: ImageVector by lazy {
        strokeIcon("Battery") {
            moveTo(3f, 7f); lineTo(18f, 7f); lineTo(18f, 17f); lineTo(3f, 17f); close()
            moveTo(21f, 10f); lineTo(21f, 14f)
            moveTo(11f, 9.5f); lineTo(8.5f, 12.5f); lineTo(11.5f, 12.5f); lineTo(9.5f, 15f)
        }
    }

    val Palette: ImageVector by lazy {
        strokeIcon("Palette") {
            moveTo(12f, 3f)
            curveTo(6.5f, 3f, 3f, 7f, 3f, 12f)
            curveTo(3f, 17f, 7f, 21f, 12f, 21f)
            curveTo(13.8f, 21f, 15f, 19.9f, 15f, 18.4f)
            curveTo(15f, 17.3f, 14.3f, 16.5f, 14.3f, 15.6f)
            curveTo(14.3f, 14.5f, 15.1f, 14f, 16.2f, 14f)
            lineTo(18f, 14f)
            curveTo(20f, 14f, 21f, 12.5f, 21f, 10.5f)
            curveTo(21f, 6.2f, 17f, 3f, 12f, 3f)
            close()
        }
    }

    private fun strokeIcon(
        name: String,
        block: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block
        )
    }.build()
}
