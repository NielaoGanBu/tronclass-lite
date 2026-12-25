package top.nyqking.tronclasslite.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class LiteIcon {
    Radar,
    Task,
    Bell,
    Book,
    Calendar, Today, Tools,
    Scan,
    Back,
    Refresh,
    Palette, Thumbtack, More,
    Settings,
    Download,
    Preview,
    Clip,
    Upload,
    Check,
    Close,
    Torch,
    External, Share,
    ChevronRight,
    ChevronDown,
    School,
    Exam,
    Forum,
    Poll,
    Attendance,
    Folder,
    Send,
    Plus,
    Heart,
    Search,
    List, Grid, Pin, Bluetooth, Clock, Backspace,
}

@Composable
fun LiteIconView(
    icon: LiteIcon,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
    strokeWidthDp: Float = 1.75f,
) {
    Canvas(modifier = modifier.size(size)) {
        val u = this.size.width / 20f
        val stroke = Stroke(
            width = strokeWidthDp * u,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )
        drawLiteIcon(icon, tint, u, stroke)
    }
}

private fun DrawScope.drawLiteIcon(
    icon: LiteIcon,
    tint: Color,
    u: Float,
    stroke: Stroke,
) {
    when (icon) {
        LiteIcon.Today -> {
            drawCircle(tint, 4.8f * u, Offset(10 * u, 10 * u), style = stroke)
            repeat(8) { index ->
                val angle = index * Math.PI / 4.0
                val ray = Offset(kotlin.math.cos(angle).toFloat(), kotlin.math.sin(angle).toFloat())
                drawLine(tint, center + ray * (7.4f * u), center + ray * (8.8f * u), stroke.width, StrokeCap.Round)
            }
        }
        LiteIcon.Tools -> {
            for (x in listOf(2.5f, 11.5f)) for (y in listOf(2.5f, 11.5f)) {
                if (x > 10 && y > 10) {
                    drawLine(tint, Offset(11.5f * u, 14.5f * u), Offset(17.5f * u, 14.5f * u), stroke.width, StrokeCap.Round)
                    drawLine(tint, Offset(14.5f * u, 11.5f * u), Offset(14.5f * u, 17.5f * u), stroke.width, StrokeCap.Round)
                } else {
                    drawRoundRect(tint, Offset(x * u, y * u), Size(6 * u, 6 * u), CornerRadius(1.8f * u), style = stroke)
                }
            }
        }
        LiteIcon.Calendar -> {
            drawRoundRect(
                tint, Offset(2.5f * u, 4 * u), Size(15 * u, 13.5f * u),
                CornerRadius(3 * u), style = stroke,
            )
            for (x in listOf(6.4f, 13.6f)) {
                drawLine(tint, Offset(x * u, 2 * u), Offset(x * u, 5.6f * u), stroke.width, StrokeCap.Round)
            }
            drawLine(tint, Offset(2.5f * u, 8.5f * u), Offset(17.5f * u, 8.5f * u), stroke.width)
            drawLine(tint, Offset(6.5f * u, 13 * u), Offset(9.5f * u, 13 * u), stroke.width, StrokeCap.Round)
        }
        LiteIcon.Share -> {
            val from = Offset(4 * u, 10 * u)
            val top = Offset(15 * u, 4 * u)
            val bottom = Offset(15 * u, 16 * u)
            for (point in listOf(from, top, bottom)) drawCircle(tint, 2.5f * u, point, style = stroke)
            drawLine(tint, Offset(6 * u, 8.8f * u), Offset(13 * u, 5.2f * u), stroke.width)
            drawLine(tint, Offset(6 * u, 11.2f * u), Offset(13 * u, 14.8f * u), stroke.width)
        }
        LiteIcon.More -> repeat(3) { i ->
            drawCircle(tint, 1.4f * u, Offset((4 + i * 6) * u, 10 * u))
        }
        LiteIcon.Thumbtack -> {
            drawPath(Path().apply {
                moveTo(5 * u, 3 * u)
                lineTo(15 * u, 3 * u)
                lineTo(14 * u, 9 * u)
                lineTo(17 * u, 13 * u)
                lineTo(3 * u, 13 * u)
                lineTo(6 * u, 9 * u)
                close()
            }, tint, style = stroke)
            drawLine(tint, Offset(10 * u, 13 * u), Offset(10 * u, 18 * u), stroke.width, StrokeCap.Round)
        }
        LiteIcon.Palette -> {
            drawPath(Path().apply {
                moveTo(10 * u, 18 * u)
                cubicTo(5.6f * u, 18 * u, 2 * u, 14.4f * u, 2 * u, 10 * u)
                cubicTo(2 * u, 5.6f * u, 5.6f * u, 2 * u, 10 * u, 2 * u)
                cubicTo(14.5f * u, 2 * u, 18 * u, 5.2f * u, 18 * u, 9.3f * u)
                cubicTo(18 * u, 12 * u, 16 * u, 13 * u, 14 * u, 13 * u)
                lineTo(12.5f * u, 13 * u)
                cubicTo(9 * u, 13 * u, 14.8f * u, 18 * u, 10 * u, 18 * u)
                close()
            }, tint, style = stroke)
            drawCircle(tint, 1.1f * u, Offset(6 * u, 10 * u))
            drawCircle(tint, 1.1f * u, Offset(9 * u, 6.5f * u))
            drawCircle(tint, 1.1f * u, Offset(13.5f * u, 7.5f * u))
        }
        LiteIcon.List -> repeat(3) {
            val y = (5.6f + 4.4f * it) * u
            drawCircle(tint, .9f * u, Offset(4.2f * u, y))
            drawLine(tint, Offset(7.2f * u, y), Offset(16 * u, y), stroke.width, StrokeCap.Round)
        }
        LiteIcon.Grid -> repeat(4) {
            drawRoundRect(
                tint, Offset((3.6f + it % 2 * 7.4f) * u, (3.6f + it / 2 * 7.4f) * u),
                Size(5.4f * u, 5.4f * u), CornerRadius(1.4f * u), style = stroke,
            )
        }
        LiteIcon.Pin -> {
            drawPath(Path().apply {
                moveTo(10 * u, 17.2f * u)
                cubicTo(10 * u, 17.2f * u, 15 * u, 12.4f * u, 15 * u, 8.4f * u)
                cubicTo(15 * u, 1.7f * u, 5 * u, 1.7f * u, 5 * u, 8.4f * u)
                cubicTo(5 * u, 12.4f * u, 10 * u, 17.2f * u, 10 * u, 17.2f * u)
            }, tint, style = stroke)
            drawCircle(tint, 1.9f * u, Offset(10 * u, 8.4f * u), style = stroke)
        }
        LiteIcon.Bluetooth -> drawPath(Path().apply {
            moveTo(6 * u, 6.6f * u)
            lineTo(13.6f * u, 13.2f * u)
            lineTo(10 * u, 16.4f * u)
            lineTo(10 * u, 3.6f * u)
            lineTo(13.6f * u, 6.8f * u)
            lineTo(6 * u, 13.4f * u)
        }, tint, style = stroke)
        LiteIcon.Clock -> {
            drawCircle(tint, 6.8f * u, center, style = stroke)
            drawPath(Path().apply {
                moveTo(10 * u, 6.4f * u)
                lineTo(10 * u, 10 * u)
                lineTo(12.6f * u, 11.6f * u)
            }, tint, style = stroke)
        }
        LiteIcon.Backspace -> drawPath(Path().apply {
            moveTo(2.8f * u, 10 * u)
            lineTo(7.4f * u, 4.8f * u)
            lineTo(17.2f * u, 4.8f * u)
            lineTo(17.2f * u, 15.2f * u)
            lineTo(7.4f * u, 15.2f * u)
            close()
            moveTo(10 * u, 8 * u)
            lineTo(13.6f * u, 12 * u)
            moveTo(13.6f * u, 8 * u)
            lineTo(10 * u, 12 * u)
        }, tint, style = stroke)
        LiteIcon.Radar -> {
            drawCircle(tint, radius = 7.2f * u, center = Offset(10f * u, 10f * u), style = stroke)
            drawCircle(tint, radius = 3.8f * u, center = Offset(10f * u, 10f * u), style = stroke)
            drawCircle(tint, radius = 1.2f * u, center = Offset(10f * u, 10f * u))
            drawLine(tint, Offset(10f * u, 10f * u), Offset(15.2f * u, 4.8f * u), stroke.width, StrokeCap.Round)
        }

        LiteIcon.Task -> {
            drawRoundRect(
                color = tint,
                topLeft = Offset(3.2f * u, 3.2f * u),
                size = Size(13.6f * u, 13.6f * u),
                cornerRadius = CornerRadius(3.5f * u, 3.5f * u),
                style = stroke,
            )
            val p = Path().apply {
                moveTo(6.6f * u, 10.2f * u)
                lineTo(9.1f * u, 12.6f * u)
                lineTo(13.6f * u, 7.6f * u)
            }
            drawPath(p, tint, style = stroke)
        }

        LiteIcon.Bell -> {
            val p = Path().apply {
                moveTo(10f * u, 2.8f * u)
                lineTo(10f * u, 4f * u)
                moveTo(5.2f * u, 13.5f * u)
                lineTo(5.2f * u, 9.2f * u)
                cubicTo(5.2f * u, 6.2f * u, 7.2f * u, 4.2f * u, 10f * u, 4.2f * u)
                cubicTo(12.8f * u, 4.2f * u, 14.8f * u, 6.2f * u, 14.8f * u, 9.2f * u)
                lineTo(14.8f * u, 13.5f * u)
                lineTo(16.4f * u, 15.2f * u)
                lineTo(3.6f * u, 15.2f * u)
                close()
            }
            drawPath(p, tint, style = stroke)
            drawArc(
                color = tint,
                startAngle = 20f,
                sweepAngle = 140f,
                useCenter = false,
                topLeft = Offset(8.2f * u, 15.6f * u),
                size = Size(3.6f * u, 2.4f * u),
                style = stroke,
            )
        }

        LiteIcon.Book -> {
            val p = Path().apply {
                moveTo(4f * u, 4.5f * u)
                cubicTo(6.5f * u, 3.8f * u, 8.6f * u, 4.2f * u, 10f * u, 5.5f * u)
                cubicTo(11.4f * u, 4.2f * u, 13.5f * u, 3.8f * u, 16f * u, 4.5f * u)
                lineTo(16f * u, 15.4f * u)
                cubicTo(13.5f * u, 14.8f * u, 11.4f * u, 15.2f * u, 10f * u, 16.4f * u)
                cubicTo(8.6f * u, 15.2f * u, 6.5f * u, 14.8f * u, 4f * u, 15.4f * u)
                close()
                moveTo(10f * u, 5.5f * u)
                lineTo(10f * u, 16.2f * u)
            }
            drawPath(p, tint, style = stroke)
        }

        LiteIcon.Scan -> {
            val p = Path().apply {
                moveTo(3.5f * u, 7f * u); lineTo(3.5f * u, 4.2f * u); lineTo(6.5f * u, 4.2f * u)
                moveTo(13.5f * u, 4.2f * u); lineTo(16.5f * u, 4.2f * u); lineTo(16.5f * u, 7f * u)
                moveTo(3.5f * u, 13f * u); lineTo(3.5f * u, 15.8f * u); lineTo(6.5f * u, 15.8f * u)
                moveTo(13.5f * u, 15.8f * u); lineTo(16.5f * u, 15.8f * u); lineTo(16.5f * u, 13f * u)
                moveTo(4.2f * u, 10f * u); lineTo(15.8f * u, 10f * u)
            }
            drawPath(p, tint, style = stroke)
        }

        LiteIcon.Back -> {
            val p = Path().apply {
                moveTo(12.6f * u, 4.4f * u)
                lineTo(6.8f * u, 10f * u)
                lineTo(12.6f * u, 15.6f * u)
            }
            drawPath(p, tint, style = stroke)
        }

        LiteIcon.Refresh -> {
            drawArc(
                color = tint,
                startAngle = -55f,
                sweepAngle = 285f,
                useCenter = false,
                topLeft = Offset(3.8f * u, 3.8f * u),
                size = Size(12.4f * u, 12.4f * u),
                style = stroke,
            )
            val p = Path().apply {
                moveTo(13.5f * u, 2.8f * u)
                lineTo(15.8f * u, 5.4f * u)
                lineTo(12.6f * u, 6.2f * u)
            }
            drawPath(p, tint, style = stroke)
        }

        LiteIcon.Settings -> {
            drawCircle(tint, radius = 2.6f * u, center = Offset(10f * u, 10f * u), style = stroke)
            // Eight teeth. A plain ring would read as the attendance target next to it.
            val gear = Path().apply {
                for (tooth in 0 until 8) {
                    for ((offset, radius) in listOf(-15f to 5.9f, -9f to 7.9f, 9f to 7.9f, 15f to 5.9f)) {
                        val angle = Math.toRadians(tooth * 45.0 + offset)
                        val x = (10f + radius * kotlin.math.cos(angle).toFloat()) * u
                        val y = (10f + radius * kotlin.math.sin(angle).toFloat()) * u
                        if (isEmpty) moveTo(x, y) else lineTo(x, y)
                    }
                }
                close()
            }
            drawPath(gear, tint, style = stroke)
        }

        LiteIcon.Download -> {
            val p = Path().apply {
                moveTo(10f * u, 3.4f * u); lineTo(10f * u, 12.4f * u)
                moveTo(6.6f * u, 9.2f * u); lineTo(10f * u, 12.6f * u); lineTo(13.4f * u, 9.2f * u)
                moveTo(4f * u, 15.6f * u); lineTo(16f * u, 15.6f * u)
            }
            drawPath(p, tint, style = stroke)
        }

        LiteIcon.Preview -> {
            val p = Path().apply {
                moveTo(2.8f * u, 10f * u)
                cubicTo(5.2f * u, 5.8f * u, 14.8f * u, 5.8f * u, 17.2f * u, 10f * u)
                cubicTo(14.8f * u, 14.2f * u, 5.2f * u, 14.2f * u, 2.8f * u, 10f * u)
                close()
            }
            drawPath(p, tint, style = stroke)
            drawCircle(tint, radius = 2.1f * u, center = Offset(10f * u, 10f * u), style = stroke)
        }

        LiteIcon.Clip -> {
            val p = Path().apply {
                moveTo(13.2f * u, 6.2f * u)
                lineTo(7.4f * u, 12f * u)
                cubicTo(6.2f * u, 13.2f * u, 7.8f * u, 14.8f * u, 9f * u, 13.6f * u)
                lineTo(15.2f * u, 7.4f * u)
                cubicTo(16.9f * u, 5.7f * u, 14.4f * u, 3.2f * u, 12.7f * u, 4.9f * u)
                lineTo(5.8f * u, 11.8f * u)
                cubicTo(3.5f * u, 14.1f * u, 6.9f * u, 17.5f * u, 9.2f * u, 15.2f * u)
                lineTo(14.8f * u, 9.6f * u)
            }
            drawPath(p, tint, style = stroke)
        }

        LiteIcon.Upload -> {
            val p = Path().apply {
                moveTo(10f * u, 13.2f * u); lineTo(10f * u, 4.2f * u)
                moveTo(6.6f * u, 7.4f * u); lineTo(10f * u, 4f * u); lineTo(13.4f * u, 7.4f * u)
                moveTo(4f * u, 15.8f * u); lineTo(16f * u, 15.8f * u)
            }
            drawPath(p, tint, style = stroke)
        }

        LiteIcon.Check -> {
            val p = Path().apply {
                moveTo(4.6f * u, 10.4f * u)
                lineTo(8.4f * u, 14.2f * u)
                lineTo(15.4f * u, 6.4f * u)
            }
            drawPath(p, tint, style = stroke)
        }

        LiteIcon.Close -> {
            val p = Path().apply {
                moveTo(5.2f * u, 5.2f * u); lineTo(14.8f * u, 14.8f * u)
                moveTo(14.8f * u, 5.2f * u); lineTo(5.2f * u, 14.8f * u)
            }
            drawPath(p, tint, style = stroke)
        }

        LiteIcon.Torch -> {
            val p = Path().apply {
                moveTo(11f * u, 2.8f * u)
                lineTo(5.8f * u, 10.8f * u)
                lineTo(10f * u, 10.8f * u)
                lineTo(9f * u, 17.2f * u)
                lineTo(14.2f * u, 9.2f * u)
                lineTo(10f * u, 9.2f * u)
                close()
            }
            drawPath(p, tint, style = stroke)
        }

        LiteIcon.External -> {
            val p = Path().apply {
                moveTo(11f * u, 4.2f * u); lineTo(15.8f * u, 4.2f * u); lineTo(15.8f * u, 9f * u)
                moveTo(9.6f * u, 10.4f * u); lineTo(15.6f * u, 4.4f * u)
                moveTo(14.2f * u, 12.2f * u); lineTo(14.2f * u, 15.8f * u); lineTo(4.2f * u, 15.8f * u); lineTo(4.2f * u, 5.8f * u); lineTo(7.8f * u, 5.8f * u)
            }
            drawPath(p, tint, style = stroke)
        }

        LiteIcon.ChevronRight -> {
            val p = Path().apply {
                moveTo(7.8f * u, 5f * u)
                lineTo(12.8f * u, 10f * u)
                lineTo(7.8f * u, 15f * u)
            }
            drawPath(p, tint, style = stroke)
        }

        LiteIcon.ChevronDown -> {
            val p = Path().apply {
                moveTo(5.2f * u, 7.6f * u)
                lineTo(10f * u, 12.6f * u)
                lineTo(14.8f * u, 7.6f * u)
            }
            drawPath(p, tint, style = stroke)
        }

        LiteIcon.School -> {
            val p = Path().apply {
                moveTo(2.8f * u, 8.2f * u)
                lineTo(10f * u, 4.5f * u)
                lineTo(17.2f * u, 8.2f * u)
                lineTo(10f * u, 11.8f * u)
                close()
                moveTo(5.6f * u, 9.8f * u)
                lineTo(5.6f * u, 14.4f * u)
                cubicTo(7.4f * u, 16f * u, 12.6f * u, 16f * u, 14.4f * u, 14.4f * u)
                lineTo(14.4f * u, 9.8f * u)
            }
            drawPath(p, tint, style = stroke)
        }

        LiteIcon.Exam -> {
            drawRoundRect(
                color = tint,
                topLeft = Offset(4f * u, 2.8f * u),
                size = Size(12f * u, 14.4f * u),
                cornerRadius = CornerRadius(2.4f * u, 2.4f * u),
                style = stroke,
            )
            val p = Path().apply {
                moveTo(6.8f * u, 6.8f * u); lineTo(13.2f * u, 6.8f * u)
                moveTo(6.8f * u, 11.2f * u); lineTo(8.8f * u, 13.2f * u); lineTo(13.2f * u, 9.2f * u)
            }
            drawPath(p, tint, style = stroke)
        }

        LiteIcon.Forum -> {
            val p = Path().apply {
                moveTo(4.2f * u, 4.4f * u)
                lineTo(15.8f * u, 4.4f * u)
                cubicTo(16.6f * u, 4.4f * u, 17f * u, 4.8f * u, 17f * u, 5.6f * u)
                lineTo(17f * u, 12.4f * u)
                cubicTo(17f * u, 13.2f * u, 16.6f * u, 13.6f * u, 15.8f * u, 13.6f * u)
                lineTo(8.8f * u, 13.6f * u)
                lineTo(5.4f * u, 16.4f * u)
                lineTo(5.8f * u, 13.6f * u)
                lineTo(4.2f * u, 13.6f * u)
                cubicTo(3.4f * u, 13.6f * u, 3f * u, 13.2f * u, 3f * u, 12.4f * u)
                lineTo(3f * u, 5.6f * u)
                cubicTo(3f * u, 4.8f * u, 3.4f * u, 4.4f * u, 4.2f * u, 4.4f * u)
                close()
                moveTo(6.6f * u, 7.8f * u); lineTo(13.4f * u, 7.8f * u)
                moveTo(6.6f * u, 10.4f * u); lineTo(11.4f * u, 10.4f * u)
            }
            drawPath(p, tint, style = stroke)
        }

        LiteIcon.Poll -> {
            val p = Path().apply {
                moveTo(3.6f * u, 16.2f * u); lineTo(16.4f * u, 16.2f * u)
                moveTo(5.8f * u, 13.6f * u); lineTo(5.8f * u, 9.8f * u)
                moveTo(10f * u, 13.6f * u); lineTo(10f * u, 4.6f * u)
                moveTo(14.2f * u, 13.6f * u); lineTo(14.2f * u, 7.4f * u)
            }
            drawPath(p, tint, style = stroke)
        }

        LiteIcon.Attendance -> {
            drawRoundRect(
                color = tint,
                topLeft = Offset(3.4f * u, 4.8f * u),
                size = Size(13.2f * u, 11.8f * u),
                cornerRadius = CornerRadius(2.6f * u, 2.6f * u),
                style = stroke,
            )
            val p = Path().apply {
                moveTo(6.8f * u, 3.2f * u); lineTo(6.8f * u, 5.8f * u)
                moveTo(13.2f * u, 3.2f * u); lineTo(13.2f * u, 5.8f * u)
                moveTo(6.8f * u, 10.8f * u); lineTo(9.1f * u, 13f * u); lineTo(13.4f * u, 8.6f * u)
            }
            drawPath(p, tint, style = stroke)
        }

        LiteIcon.Folder -> {
            val p = Path().apply {
                moveTo(3f * u, 5.4f * u)
                lineTo(8.2f * u, 5.4f * u)
                lineTo(9.8f * u, 7.2f * u)
                lineTo(17f * u, 7.2f * u)
                lineTo(17f * u, 15f * u)
                lineTo(3f * u, 15f * u)
                close()
            }
            drawPath(p, tint, style = stroke)
        }

        LiteIcon.Send -> {
            val p = Path().apply {
                moveTo(16.8f * u, 3.6f * u)
                lineTo(10f * u, 16.4f * u)
                lineTo(8.3f * u, 11.6f * u)
                lineTo(3.4f * u, 9.8f * u)
                close()
                moveTo(16.8f * u, 3.6f * u)
                lineTo(8.3f * u, 11.6f * u)
            }
            drawPath(p, tint, style = stroke)
        }

        LiteIcon.Plus -> {
            val p = Path().apply {
                moveTo(10f * u, 4.4f * u); lineTo(10f * u, 15.6f * u)
                moveTo(4.4f * u, 10f * u); lineTo(15.6f * u, 10f * u)
            }
            drawPath(p, tint, style = stroke)
        }

        LiteIcon.Heart -> {
            val p = Path().apply {
                moveTo(10f * u, 15.8f * u)
                cubicTo(5.6f * u, 13f * u, 3.2f * u, 9.8f * u, 3.2f * u, 7.1f * u)
                cubicTo(3.2f * u, 4.9f * u, 4.9f * u, 3.6f * u, 6.8f * u, 3.6f * u)
                cubicTo(8.2f * u, 3.6f * u, 9.4f * u, 4.4f * u, 10f * u, 5.6f * u)
                cubicTo(10.6f * u, 4.4f * u, 11.8f * u, 3.6f * u, 13.2f * u, 3.6f * u)
                cubicTo(15.1f * u, 3.6f * u, 16.8f * u, 4.9f * u, 16.8f * u, 7.1f * u)
                cubicTo(16.8f * u, 9.8f * u, 14.4f * u, 13f * u, 10f * u, 15.8f * u)
                close()
            }
            drawPath(p, tint, style = stroke)
        }

        LiteIcon.Search -> {
            drawCircle(tint, radius = 5.4f * u, center = Offset(8.8f * u, 8.8f * u), style = stroke)
            drawLine(tint, Offset(12.8f * u, 12.8f * u), Offset(16.4f * u, 16.4f * u), stroke.width, StrokeCap.Round)
        }
    }
}
