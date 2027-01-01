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
        name = "AiMark",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        // Clean frameless "A"
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2.15f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(4.2f, 18.2f)
            lineTo(8.5f, 5.8f)
            lineTo(12.8f, 18.2f)
            moveTo(5.8f, 14.2f)
            lineTo(11.2f, 14.2f)
        }
        // Clean frameless "I"
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2.15f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(16.2f, 5.8f)
            lineTo(19.8f, 5.8f)
            moveTo(18.0f, 5.8f)
            lineTo(18.0f, 18.2f)
            moveTo(16.2f, 18.2f)
            lineTo(19.8f, 18.2f)
        }
    }.build()
}
