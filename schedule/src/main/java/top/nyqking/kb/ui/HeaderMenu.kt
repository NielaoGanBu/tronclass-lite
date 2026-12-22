package top.nyqking.kb.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import kotlin.math.cos
import kotlin.math.sin

enum class MenuGlyph {
    REFRESH, HOLIDAY, EXPORT, BELL, TILE, UPDATE, DEMO, LOGOUT, EXAM, TASK, SHARE, COMPARE,
    ADD_COURSE, GRADES, FREE_ROOM, APPEARANCE, BACKUP, POWER, WATER, SCAN,
}

/** 设置与工具页共用的线条图标 */
@Composable
internal fun MenuIcon(glyph: MenuGlyph, color: Color, size: Dp = 17.dp) {
    if (glyph == MenuGlyph.BELL) {
        IconBell(color = color, size = size)
        return
    }
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension / 24f
        val stroke = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun p(x: Float, y: Float) = Offset(x * s, y * s)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(color, p(x1, y1), p(x2, y2), strokeWidth = stroke.width, cap = StrokeCap.Round)

        when (glyph) {
            MenuGlyph.SCAN -> {
                for (x in listOf(3f, 21f)) for (y in listOf(3f, 21f)) {
                    line(x, y, if (x < 12) 8f else 16f, y)
                    line(x, y, x, if (y < 12) 8f else 16f)
                }
                line(5f, 12f, 19f, 12f)
            }
            MenuGlyph.WATER -> {
                val drop = Path().apply {
                    moveTo(12f * s, 2.5f * s)
                    cubicTo(10f * s, 6f * s, 5f * s, 10f * s, 5f * s, 14f * s)
                    cubicTo(5f * s, 23.5f * s, 19f * s, 23.5f * s, 19f * s, 14f * s)
                    cubicTo(19f * s, 10f * s, 14f * s, 6f * s, 12f * s, 2.5f * s)
                    close()
                }
                drawPath(drop, color, style = stroke)
                drawArc(color, 100f, 68f, false, p(8.7f, 10.4f), Size(6.6f * s, 6.6f * s), style = stroke)
            }
            MenuGlyph.POWER -> {
                val bolt = Path().apply {
                    moveTo(14f * s, 2f * s)
                    lineTo(4.5f * s, 13.5f * s)
                    lineTo(11f * s, 13.5f * s)
                    lineTo(10f * s, 22f * s)
                    lineTo(19.5f * s, 10.5f * s)
                    lineTo(13f * s, 10.5f * s)
                    close()
                }
                drawPath(bolt, color, style = stroke)
            }
            MenuGlyph.REFRESH -> {
                drawArc(color, 20f, 280f, false, p(5f, 5f), Size(14f * s, 14f * s), style = stroke)
                arrowHead(color, stroke, center = p(12f, 12f), radius = 7f * s, angleDeg = 300f, s = s)
            }
            MenuGlyph.HOLIDAY -> {
                calendar(color, stroke, s)
                line(8.5f, 14f, 15.5f, 14f)
                line(13.5f, 12f, 15.5f, 14f)
                line(15.5f, 17.5f, 8.5f, 17.5f)
                line(10.5f, 19.5f, 8.5f, 17.5f)
            }
            MenuGlyph.EXPORT -> {
                val tray = Path().apply {
                    moveTo(5f * s, 13.5f * s)
                    lineTo(5f * s, 19f * s)
                    lineTo(19f * s, 19f * s)
                    lineTo(19f * s, 13.5f * s)
                }
                drawPath(tray, color, style = stroke)
                line(12f, 15f, 12f, 4.5f)
                line(8.5f, 8f, 12f, 4.5f)
                line(15.5f, 8f, 12f, 4.5f)
            }
            MenuGlyph.TILE -> {
                val r = CornerRadius(2.2f * s)
                drawRoundRect(color, p(4f, 4f), Size(6.8f * s, 6.8f * s), r)
                drawRoundRect(color, p(13.2f, 4f), Size(6.8f * s, 6.8f * s), r, style = stroke)
                drawRoundRect(color, p(4f, 13.2f), Size(6.8f * s, 6.8f * s), r, style = stroke)
                drawRoundRect(color, p(13.2f, 13.2f), Size(6.8f * s, 6.8f * s), r, style = stroke)
            }
            MenuGlyph.UPDATE -> {
                drawCircle(color, 8.5f * s, p(12f, 12f), style = stroke)
                line(12f, 7.5f, 12f, 16f)
                line(8.8f, 12.8f, 12f, 16f)
                line(15.2f, 12.8f, 12f, 16f)
            }
            MenuGlyph.DEMO -> {
                val star = Path().apply {
                    moveTo(12f * s, 3.5f * s)
                    quadraticTo(13f * s, 11f * s, 20.5f * s, 12f * s)
                    quadraticTo(13f * s, 13f * s, 12f * s, 20.5f * s)
                    quadraticTo(11f * s, 13f * s, 3.5f * s, 12f * s)
                    quadraticTo(11f * s, 11f * s, 12f * s, 3.5f * s)
                    close()
                }
                drawPath(star, color, style = stroke)
            }
            MenuGlyph.LOGOUT -> {
                val door = Path().apply {
                    moveTo(12.5f * s, 4.5f * s)
                    lineTo(6.5f * s, 4.5f * s)
                    quadraticTo(5f * s, 4.5f * s, 5f * s, 6f * s)
                    lineTo(5f * s, 18f * s)
                    quadraticTo(5f * s, 19.5f * s, 6.5f * s, 19.5f * s)
                    lineTo(12.5f * s, 19.5f * s)
                }
                drawPath(door, color, style = stroke)
                line(10f, 12f, 20f, 12f)
                line(16.5f, 8.5f, 20f, 12f)
                line(16.5f, 15.5f, 20f, 12f)
            }
            MenuGlyph.EXAM -> {
                drawRoundRect(color, p(5.5f, 3.5f), Size(13f * s, 17f * s), CornerRadius(2.5f * s), style = stroke)
                line(9f, 9f, 15f, 9f)
                line(9f, 12.5f, 15f, 12.5f)
                line(9f, 16f, 12.5f, 16f)
            }
            MenuGlyph.TASK -> {
                drawRoundRect(color, p(4.5f, 4.5f), Size(15f * s, 15f * s), CornerRadius(3.5f * s), style = stroke)
                line(8.5f, 12.2f, 11f, 14.7f)
                line(11f, 14.7f, 15.8f, 9.6f)
            }
            MenuGlyph.SHARE -> {
                drawCircle(color, 2.6f * s, p(17.5f, 6f), style = stroke)
                drawCircle(color, 2.6f * s, p(6.5f, 12f), style = stroke)
                drawCircle(color, 2.6f * s, p(17.5f, 18f), style = stroke)
                line(8.8f, 10.8f, 15.2f, 7.2f)
                line(8.8f, 13.2f, 15.2f, 16.8f)
            }
            MenuGlyph.COMPARE -> {
                drawCircle(color, 5.6f * s, p(9.2f, 12f), style = stroke)
                drawCircle(color, 5.6f * s, p(14.8f, 12f), style = stroke)
            }
            MenuGlyph.ADD_COURSE -> {
                drawCircle(color, 8.5f * s, p(12f, 12f), style = stroke)
                line(12f, 8f, 12f, 16f)
                line(8f, 12f, 16f, 12f)
            }
            MenuGlyph.GRADES -> {
                line(5f, 19f, 19f, 19f)
                line(7.5f, 19f, 7.5f, 13f)
                line(12f, 19f, 12f, 8.5f)
                line(16.5f, 19f, 16.5f, 5.5f)
            }
            MenuGlyph.FREE_ROOM -> {
                drawRoundRect(color, p(4.5f, 4.5f), Size(15f * s, 15f * s), CornerRadius(2.5f * s), style = stroke)
                line(9.5f, 4.5f, 9.5f, 19.5f)
                line(14.5f, 11.5f, 16f, 11.5f)
            }
            MenuGlyph.APPEARANCE -> {
                drawCircle(color, 8.2f * s, p(12f, 12f), style = stroke)
                drawCircle(color, 2.2f * s, p(9f, 10f))
                drawCircle(color, 2.2f * s, p(14.5f, 9.5f))
                drawCircle(color, 2.2f * s, p(15f, 14.5f))
            }
            MenuGlyph.BACKUP -> {
                drawRoundRect(color, p(4.5f, 5f), Size(15f * s, 14f * s), CornerRadius(3f * s), style = stroke)
                line(8f, 12f, 16f, 12f)
                line(13f, 9f, 16f, 12f)
                line(13f, 15f, 16f, 12f)
            }
            MenuGlyph.BELL -> Unit
        }
    }
}

private fun DrawScope.calendar(color: Color, stroke: Stroke, s: Float) {
    drawRoundRect(color, Offset(4f * s, 5.5f * s), Size(16f * s, 14.5f * s), CornerRadius(3f * s), style = stroke)
    drawLine(color, Offset(4f * s, 10f * s), Offset(20f * s, 10f * s), strokeWidth = stroke.width)
    drawLine(color, Offset(8.5f * s, 3.5f * s), Offset(8.5f * s, 7f * s), strokeWidth = stroke.width, cap = StrokeCap.Round)
    drawLine(color, Offset(15.5f * s, 3.5f * s), Offset(15.5f * s, 7f * s), strokeWidth = stroke.width, cap = StrokeCap.Round)
}

/** 在圆弧 angleDeg 处画一个顺时针方向的箭头 */
private fun DrawScope.arrowHead(color: Color, stroke: Stroke, center: Offset, radius: Float, angleDeg: Float, s: Float) {
    val a = Math.toRadians(angleDeg.toDouble())
    val tip = Offset(center.x + radius * cos(a).toFloat(), center.y + radius * sin(a).toFloat())
    // 顺时针切线方向
    val dir = a + Math.PI / 2
    val len = 4.6f * s
    for (spread in listOf(Math.toRadians(140.0), Math.toRadians(-140.0))) {
        val b = dir + spread
        drawLine(color, tip, Offset(tip.x + len * cos(b).toFloat(), tip.y + len * sin(b).toFloat()), strokeWidth = stroke.width, cap = StrokeCap.Round)
    }
}
