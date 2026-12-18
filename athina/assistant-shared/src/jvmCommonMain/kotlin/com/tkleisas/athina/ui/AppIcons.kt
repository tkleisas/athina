package com.tkleisas.athina.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke

enum class AppIcon {
    Mic, Stop, Folder, AudioFile, Copy, Check, Trash, Bolt, Model, Close, Wave, Sparkle, Clock, Volume, Send
}

/** Dependency-free canvas icons so both targets share the exact same visuals. */
@Composable
fun AppIcon(
    icon: AppIcon,
    modifier: Modifier = Modifier,
    tint: Color = AppColors.TextPrimary,
) {
    Canvas(modifier) {
        val s = size.minDimension / 24f
        val sw = 1.9f * s
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun p(x: Float, y: Float) = Offset(x * s, y * s)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float, width: Float = sw) =
            drawLine(tint, p(x1, y1), p(x2, y2), strokeWidth = width, cap = StrokeCap.Round)

        when (icon) {
            AppIcon.Mic -> {
                drawRoundRect(
                    color = tint,
                    topLeft = p(9f, 2.8f),
                    size = Size(6f * s, 11.4f * s),
                    cornerRadius = CornerRadius(3f * s, 3f * s),
                )
                drawArc(
                    color = tint,
                    startAngle = 0f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = p(5f, 7f),
                    size = Size(14f * s, 13f * s),
                    style = stroke,
                )
                line(12f, 20f, 12f, 22f)
                line(8.5f, 22f, 15.5f, 22f)
            }
            AppIcon.Stop -> drawRoundRect(
                color = tint,
                topLeft = p(6f, 6f),
                size = Size(12f * s, 12f * s),
                cornerRadius = CornerRadius(3f * s, 3f * s),
            )
            AppIcon.Folder -> {
                val path = Path().apply {
                    moveTo(3f * s, 7f * s)
                    lineTo(5f * s, 7f * s)
                    lineTo(8.5f * s, 4.2f * s)
                    lineTo(12f * s, 4.2f * s)
                    lineTo(13.8f * s, 7f * s)
                    lineTo(20f * s, 7f * s)
                    quadraticTo(21.5f * s, 7f * s, 21.5f * s, 8.5f * s)
                    lineTo(21.5f * s, 18.5f * s)
                    quadraticTo(21.5f * s, 20f * s, 20f * s, 20f * s)
                    lineTo(4f * s, 20f * s)
                    quadraticTo(2.5f * s, 20f * s, 2.5f * s, 18.5f * s)
                    lineTo(2.5f * s, 8.5f * s)
                    quadraticTo(2.5f * s, 7f * s, 3f * s, 7f * s)
                    close()
                }
                drawPath(path, tint, style = stroke)
            }
            AppIcon.AudioFile -> {
                val doc = Path().apply {
                    moveTo(6f * s, 3f * s)
                    lineTo(14f * s, 3f * s)
                    lineTo(19f * s, 8f * s)
                    lineTo(19f * s, 21f * s)
                    lineTo(6f * s, 21f * s)
                    close()
                }
                drawPath(doc, tint, style = stroke)
                line(14f, 3f, 14f, 8f)
                line(14f, 8f, 19f, 8f)
                line(9.2f, 12f, 9.2f, 15.5f)
                line(12f, 10.5f, 12f, 17.5f)
                line(14.8f, 12.5f, 14.8f, 16.5f)
            }
            AppIcon.Copy -> {
                drawRoundRect(tint, p(8.5f, 8.5f), Size(11.5f * s, 12.5f * s), CornerRadius(2.2f * s), style = stroke)
                val back = Path().apply {
                    moveTo(15.5f * s, 5.5f * s)
                    lineTo(15.5f * s, 4.8f * s)
                    quadraticTo(15.5f * s, 3f * s, 13.7f * s, 3f * s)
                    lineTo(5.8f * s, 3f * s)
                    quadraticTo(4f * s, 3f * s, 4f * s, 4.8f * s)
                    lineTo(4f * s, 14f * s)
                    quadraticTo(4f * s, 15.8f * s, 5.8f * s, 15.8f * s)
                    lineTo(8.5f * s, 15.8f * s)
                }
                drawPath(back, tint, style = stroke)
            }
            AppIcon.Check -> {
                val path = Path().apply {
                    moveTo(4.5f * s, 12.5f * s)
                    lineTo(9.5f * s, 17.2f * s)
                    lineTo(19.5f * s, 6.8f * s)
                }
                drawPath(path, tint, style = stroke)
            }
            AppIcon.Trash -> {
                line(4f, 7f, 20f, 7f)
                line(9f, 7f, 9f, 4.5f)
                line(9f, 4.5f, 15f, 4.5f)
                line(15f, 4.5f, 15f, 7f)
                val body = Path().apply {
                    moveTo(6.2f * s, 7f * s)
                    lineTo(7.3f * s, 20f * s)
                    lineTo(16.7f * s, 20f * s)
                    lineTo(17.8f * s, 7f * s)
                }
                drawPath(body, tint, style = stroke)
                line(10.2f, 10.8f, 10.5f, 16.5f)
                line(13.8f, 10.8f, 13.5f, 16.5f)
            }
            AppIcon.Bolt -> {
                val path = Path().apply {
                    moveTo(13.2f * s, 2f * s)
                    lineTo(4.5f * s, 13.6f * s)
                    lineTo(11f * s, 13.6f * s)
                    lineTo(10.2f * s, 22f * s)
                    lineTo(19.5f * s, 9.8f * s)
                    lineTo(12.7f * s, 9.8f * s)
                    close()
                }
                drawPath(path, tint)
            }
            AppIcon.Model -> {
                drawRoundRect(tint, p(6.5f, 6.5f), Size(11f * s, 11f * s), CornerRadius(2.5f * s), style = stroke)
                drawRoundRect(tint, p(10f, 10f), Size(4f * s, 4f * s), CornerRadius(1f * s))
                for (v in listOf(9.5f, 12f, 14.5f)) {
                    line(v, 6.5f, v, 3f, width = 1.6f * s)
                    line(v, 17.5f, v, 21f, width = 1.6f * s)
                    line(6.5f, v, 3f, v, width = 1.6f * s)
                    line(17.5f, v, 21f, v, width = 1.6f * s)
                }
            }
            AppIcon.Close -> {
                line(6f, 6f, 18f, 18f)
                line(18f, 6f, 6f, 18f)
            }
            AppIcon.Wave -> {
                val bars = listOf(3f to 5f, 7.5f to 9f, 12f to 11f, 16.5f to 8f, 21f to 4.5f)
                for ((x, half) in bars) {
                    drawLine(
                        color = tint,
                        start = p(x, 12f - half),
                        end = p(x, 12f + half),
                        strokeWidth = 2.6f * s,
                        cap = StrokeCap.Round,
                    )
                }
            }
            AppIcon.Sparkle -> {
                val path = Path().apply {
                    moveTo(12f * s, 2.2f * s)
                    quadraticTo(13.1f * s, 9.3f * s, 21.8f * s, 12f * s)
                    quadraticTo(13.1f * s, 14.7f * s, 12f * s, 21.8f * s)
                    quadraticTo(10.9f * s, 14.7f * s, 2.2f * s, 12f * s)
                    quadraticTo(10.9f * s, 9.3f * s, 12f * s, 2.2f * s)
                    close()
                }
                drawPath(path, tint)
            }
            AppIcon.Clock -> {
                drawCircle(tint, radius = 8.6f * s, center = p(12f, 12f), style = stroke)
                line(12f, 7.2f, 12f, 12.2f)
                line(12f, 12.2f, 15.6f, 14.3f)
            }
            AppIcon.Volume -> {
                val speaker = Path().apply {
                    moveTo(3f * s, 9.2f * s)
                    lineTo(7.4f * s, 9.2f * s)
                    lineTo(12.2f * s, 5.2f * s)
                    lineTo(12.2f * s, 18.8f * s)
                    lineTo(7.4f * s, 14.8f * s)
                    lineTo(3f * s, 14.8f * s)
                    close()
                }
                drawPath(speaker, tint)
                drawArc(
                    color = tint,
                    startAngle = -48f,
                    sweepAngle = 96f,
                    useCenter = false,
                    topLeft = p(10.5f, 8.4f),
                    size = Size(6.5f * s, 7.2f * s),
                    style = stroke,
                )
                drawArc(
                    color = tint,
                    startAngle = -45f,
                    sweepAngle = 90f,
                    useCenter = false,
                    topLeft = p(10.5f, 4.8f),
                    size = Size(10.5f * s, 14.4f * s),
                    style = stroke,
                )
            }
            AppIcon.Send -> {
                val plane = Path().apply {
                    moveTo(3f * s, 11.2f * s)
                    lineTo(21.2f * s, 3.2f * s)
                    lineTo(14.2f * s, 20.8f * s)
                    lineTo(11.2f * s, 13.2f * s)
                    close()
                }
                drawPath(plane, tint, style = stroke)
                line(11.2f, 13.2f, 21.0f, 3.4f)
            }
        }
    }
}

/** Small decorative sound-wave row used on empty states. */
@Composable
fun WaveformDecoration(modifier: Modifier, color: Color = AppColors.Accent) {
    Canvas(modifier) {
        val heights = listOf(0.24f, 0.48f, 0.78f, 0.52f, 1.0f, 0.64f, 0.86f, 0.42f, 0.7f, 0.34f, 0.55f, 0.22f)
        val gap = size.width / (heights.size + 1)
        for ((i, h) in heights.withIndex()) {
            val x = gap * (i + 1)
            val half = size.height * h / 2f
            drawLine(
                color = color.copy(alpha = 0.35f + 0.55f * h),
                start = Offset(x, size.height / 2f - half),
                end = Offset(x, size.height / 2f + half),
                strokeWidth = gap * 0.34f,
                cap = StrokeCap.Round,
            )
        }
    }
}
