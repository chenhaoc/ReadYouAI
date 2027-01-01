package me.ash.reader.ui.component.base

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

val AiBadgeIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "AiBadge",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        // Rounded square frame: (3, 4) to (21, 20), corner radius 4
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(7f, 4f)
            lineTo(17f, 4f)
            quadTo(21f, 4f, 21f, 8f)
            lineTo(21f, 16f)
            quadTo(21f, 20f, 17f, 20f)
            lineTo(7f, 20f)
            quadTo(3f, 20f, 3f, 16f)
            lineTo(3f, 8f)
            quadTo(3f, 4f, 7f, 4f)
            close()
        }
        // Letter "A"
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(6.9f, 15.5f)
            lineTo(9.5f, 8.5f)
            lineTo(12.1f, 15.5f)
            moveTo(7.8f, 13.3f)
            lineTo(11.2f, 13.3f)
        }
        // Letter "I"
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(14.9f, 8.5f)
            lineTo(17.1f, 8.5f)
            moveTo(16.0f, 8.5f)
            lineTo(16.0f, 15.5f)
            moveTo(14.9f, 15.5f)
            lineTo(17.1f, 15.5f)
        }
    }.build()
}
