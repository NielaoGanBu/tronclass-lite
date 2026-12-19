package top.nyqking.kb

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF

/**
 * 今日进度环小组件的圆环：每门课一段，段与段之间留一点缝。
 * 上完的段用主色，正在上的段按进度点亮一部分，还没上的段是浅灰（不得翘课的用浅红）。
 */
object ProgressRing {
    fun draw(ctx: Context, model: WidgetModels.DayProgress, sizeDp: Float): Bitmap {
        val d = ctx.resources.displayMetrics.density
        val px = (sizeDp.coerceIn(48f, 220f) * d).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val stroke = (px * 0.085f).coerceAtLeast(4 * d)
        val inset = stroke / 2 + d
        val rect = RectF(inset, inset, px - inset, px - inset)

        val track = ctx.getColor(R.color.kb_ruler_empty)
        val upcoming = ctx.getColor(R.color.kb_ruler_done)
        val accent = ctx.getColor(R.color.kb_hue)
        val must = ctx.getColor(R.color.kb_negative)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            strokeCap = Paint.Cap.ROUND
        }
        val segs = model.segments
        if (segs.isEmpty()) {
            paint.color = track
            c.drawArc(rect, 0f, 360f, false, paint)
            return bmp
        }

        // 圆头笔画会向两边各多出半个笔宽，缝隙要把它算进去
        val radius = rect.width() / 2
        val capDeg = Math.toDegrees((stroke / 2 / radius).toDouble()).toFloat()
        val gap = if (segs.size == 1) 0f else (capDeg * 2 + 5f)
        val sweepEach = 360f / segs.size
        segs.forEachIndexed { i, seg ->
            val start = -90f + i * sweepEach + gap / 2 + if (segs.size == 1) 0f else capDeg
            val sweep = (sweepEach - gap - if (segs.size == 1) 0f else capDeg * 2).coerceAtLeast(0.5f)
            val doneColor = if (seg.must) must else accent
            val restColor = if (seg.must) (must and 0x00FFFFFF) or (0x55 shl 24) else upcoming
            when (seg.state) {
                WidgetModels.SegState.DONE -> {
                    paint.color = doneColor
                    c.drawArc(rect, start, if (segs.size == 1) 360f else sweep, false, paint)
                }
                WidgetModels.SegState.UPCOMING -> {
                    paint.color = restColor
                    c.drawArc(rect, start, if (segs.size == 1) 360f else sweep, false, paint)
                }
                WidgetModels.SegState.LIVE -> {
                    paint.color = restColor
                    c.drawArc(rect, start, if (segs.size == 1) 360f else sweep, false, paint)
                    val total = if (segs.size == 1) 360f else sweep
                    val lit = (total * seg.fraction.coerceIn(0f, 1f)).coerceAtLeast(0.5f)
                    paint.color = doneColor
                    c.drawArc(rect, start, lit, false, paint)
                }
            }
        }
        return bmp
    }
}
