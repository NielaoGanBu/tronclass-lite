package top.nyqking.kb

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.ceil
import top.nyqking.kb.ui.hm

/**
 * 桌面小组件底部的节次尺，和方案 A App 内的 PrecisionDayRuler 保持同一套精密刻度画法：
 * 上层是按真实时长画的课程段，中层是半小时/整点刻度，“现在”是一根带顶部圆点的竖线。
 * 支持普通自适应底色（浅/深跟随系统）以及曜石微光小组件的永暗底色。
 */
object Ruler {
    data class Spec(
        val periods: List<Pair<Int, Schedule.Period>>,
        val slots: List<Schedule.Slot>, // 尺子画的那一天的课
        val focus: Schedule.Slot?,      // 焦点那节
        val focusMust: Boolean,         // 焦点那节是否标记“不得翘课”
        val now: LocalTime?,            // 尺子画的是今天时才有竖线
        val schoolDate: LocalDate? = null,
        val deviceZone: ZoneId = SCHOOL_ZONE,
    )

    fun draw(
        ctx: Context,
        spec: Spec,
        widthDp: Float,
        inApp: Boolean = false,
        forceObsidian: Boolean = false,
    ): Bitmap? {
        if (spec.periods.isEmpty() || widthDp < 32) return null
        val d = ctx.resources.displayMetrics.density
        val fontScale = ctx.resources.configuration.fontScale.coerceIn(0.85f, 1.3f)
        val w = (widthDp * d).toInt().coerceAtLeast(1)
        val segTop = 5 * d
        val segH = 6 * d
        val tickTop = segTop + segH + 3.5f * d
        val majorH = 7.5f * d
        val minorH = 4 * d
        val trackBottom = tickTop + majorH
        val labelSize = 10 * d * fontScale
        val h = (trackBottom + 3 * d + labelSize * 1.25f).toInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)

        val t0 = minutes(spec.periods.first().second.start)
        val t1 = minutes(spec.periods.last().second.end)
        if (t1 <= t0) return null
        fun x(m: Int) = (m - t0).toFloat() / (t1 - t0) * w

        val accentColor = when {
            forceObsidian && spec.focusMust -> ctx.getColor(R.color.kb_obsidian_must)
            forceObsidian -> ctx.getColor(R.color.kb_obsidian_accent)
            spec.focusMust -> ctx.getColor(R.color.kb_negative)
            inApp -> ctx.getColor(R.color.kb_app_accent)
            else -> ctx.getColor(R.color.kb_hue)
        }
        val emptyColor = if (forceObsidian) Color.argb(30, 255, 255, 255)
        else ctx.getColor(if (inApp) R.color.kb_app_divider else R.color.kb_ruler_empty)
        val doneColor = if (forceObsidian) Color.argb(66, 255, 255, 255)
        else ctx.getColor(if (inApp) R.color.kb_app_outline else R.color.kb_ruler_done)
        val hasColor = if (forceObsidian) Color.rgb(112, 130, 158)
        else ctx.getColor(R.color.kb_ruler_has)
        val dotRingColor = if (forceObsidian) ctx.getColor(R.color.kb_obsidian_bg)
        else ctx.getColor(R.color.kb_surface)
        val labelColor = if (forceObsidian) ctx.getColor(R.color.kb_obsidian_muted)
        else ctx.getColor(if (inApp) R.color.kb_app_muted else R.color.kb_muted)

        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = 2.2f * d
        val gap = 1.5f * d
        val nowMin = spec.now?.let { it.hour * 60 + it.minute }

        // 1. 课程段
        for ((n, p) in spec.periods) {
            val slot = spec.slots.firstOrNull { n in it.course.startSection..it.course.endSection }
            val done = nowMin != null && minutes(p.end) <= nowMin
            fill.color = when {
                slot == null -> emptyColor
                slot == spec.focus -> accentColor
                done -> doneColor
                else -> hasColor
            }
            val left = x(minutes(p.start)) + gap / 2
            val right = (x(minutes(p.end)) - gap / 2).coerceAtLeast(left + 2f)
            c.drawRoundRect(RectF(left, segTop, right, segTop + segH), r, r, fill)
        }

        // 2. 半小时 & 整点精密刻度
        val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1f * d }
        val majorTickColor = if (forceObsidian) Color.argb(95, 255, 255, 255) else ctx.getColor(R.color.kb_ruler_has)
        val minorTickColor = if (forceObsidian) Color.argb(46, 255, 255, 255) else ctx.getColor(R.color.kb_ruler_done)
        var m = ceil(t0 / 30.0).toInt() * 30
        while (m <= t1) {
            val tx = x(m)
            val major = m % 60 == 0
            tickPaint.color = if (major) majorTickColor else minorTickColor
            if (!forceObsidian) tickPaint.alpha = if (major) 190 else 160
            c.drawLine(tx, tickTop, tx, tickTop + if (major) majorH else minorH, tickPaint)
            m += 30
        }

        // 3. 贯穿两层的「现在」竖线 + 顶部带底色圆点
        if (nowMin != null && nowMin in t0..t1) {
            val nx = x(nowMin).coerceIn(4 * d, w - 4 * d)
            if (forceObsidian) {
                fill.color = accentColor
                fill.alpha = 72
                c.drawRoundRect(RectF(nx - 2.4f * d, 2 * d, nx + 2.4f * d, trackBottom), 2 * d, 2 * d, fill)
                fill.alpha = 255
            }
            fill.color = accentColor
            c.drawRoundRect(RectF(nx - d, 3 * d, nx + d, trackBottom), d, d, fill)
            val dotY = 3.5f * d
            fill.color = dotRingColor
            c.drawCircle(nx, dotY, 4.5f * d, fill)
            fill.color = accentColor
            c.drawCircle(nx, dotY, 3f * d, fill)
        }

        // 4. 每四小时整点标尺：08:00、12:00、16:00、20:00
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = labelColor
            textSize = labelSize
            typeface = Typeface.MONOSPACE
            fontFeatureSettings = "tnum"
        }
        val baseline = trackBottom + 2.5f * d + labelSize
        val labels = mutableListOf<Int>()
        var lm = ceil(t0 / 240.0).toInt() * 240
        while (lm <= t1) {
            labels += lm
            lm += 240
        }
        labels.forEachIndexed { i, min ->
            val time = LocalTime.of(min / 60, min % 60)
            val label = (spec.schoolDate?.atTime(time)?.toInstant(SCHOOL_ZONE)?.atZone(spec.deviceZone)?.toLocalTime() ?: time).hm()
            val tw = text.measureText(label)
            val lx = when (i) {
                0 -> 0f
                labels.lastIndex -> (w - tw).coerceAtLeast(0f)
                else -> (x(min) - tw / 2).coerceIn(0f, (w - tw).coerceAtLeast(0f))
            }
            c.drawText(label, lx, baseline, text)
        }
        return bmp
    }

    private fun minutes(t: LocalTime) = t.hour * 60 + t.minute
}
