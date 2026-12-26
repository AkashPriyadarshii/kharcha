package io.kharcha.nativeapp.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Clean-room 24dp outline tab icons for the floating capsule bottom bar. */
object TabIcons {
    private const val STROKE = 1.9f

    val Pulse: ImageVector by lazy {
        ImageVector.Builder(
            name = "TabPulse",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = STROKE,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(3f, 12f)
                horizontalLineTo(6.5f)
                lineTo(9f, 5f)
                lineTo(13f, 19f)
                lineTo(15.5f, 12f)
                horizontalLineTo(21f)
            }
        }.build()
    }

    val Ledger: ImageVector by lazy {
        ImageVector.Builder(
            name = "TabLedger",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = STROKE,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                // Rounded sheet outline
                moveTo(7f, 3f)
                horizontalLineTo(17f)
                arcTo(2f, 2f, 0f, false, true, 19f, 5f)
                verticalLineTo(19f)
                arcTo(2f, 2f, 0f, false, true, 17f, 21f)
                horizontalLineTo(7f)
                arcTo(2f, 2f, 0f, false, true, 5f, 19f)
                verticalLineTo(5f)
                arcTo(2f, 2f, 0f, false, true, 7f, 3f)
                close()
                // Entry lines
                moveTo(9f, 8f)
                horizontalLineTo(15f)
                moveTo(9f, 12f)
                horizontalLineTo(15f)
                moveTo(9f, 16f)
                horizontalLineTo(12.5f)
            }
        }.build()
    }

    val Insights: ImageVector by lazy {
        ImageVector.Builder(
            name = "TabInsights",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = STROKE,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                // Baseline
                moveTo(4f, 19f)
                horizontalLineTo(20f)
                // Three bars
                moveTo(7.5f, 19f)
                verticalLineTo(13f)
                moveTo(12f, 19f)
                verticalLineTo(6.5f)
                moveTo(16.5f, 19f)
                verticalLineTo(10f)
            }
        }.build()
    }

    val Split: ImageVector by lazy {
        ImageVector.Builder(
            name = "TabSplit",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = STROKE,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                // Common stem
                moveTo(12f, 20f)
                verticalLineTo(13f)
                // Left branch + arrow head
                moveTo(12f, 13f)
                lineTo(6.5f, 7.5f)
                moveTo(6.5f, 11.5f)
                verticalLineTo(7.5f)
                horizontalLineTo(10.5f)
                // Right branch + arrow head
                moveTo(12f, 13f)
                lineTo(17.5f, 7.5f)
                moveTo(17.5f, 11.5f)
                verticalLineTo(7.5f)
                horizontalLineTo(13.5f)
            }
        }.build()
    }
}
