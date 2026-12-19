package top.nyqking.kb

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import top.nyqking.kb.ui.shortCourseName

/**
 * 为「本周课表 · 迷你周视图」桌面小组件高清绘制整周网格。
 * 复用方案 A 色板、课程简称、午休/晚饭间隔、不得翘课左红边和当前时间线。
 */
object WeekWidgetRenderer {
    private val LIGHT_TINTS = listOf(
        0xFFEDF2FE.toInt() to 0xFF1E3A8A.toInt(),
        0xFFECFEFF.toInt() to 0xFF155E75.toInt(),
        0xFFF3F0FF.toInt() to 0xFF5B21B6.toInt(),
        0xFFECFDF5.toInt() to 0xFF065F46.toInt(),
        0xFFFEFCE8.toInt() to 0xFF854D0E.toInt(),
        0xFFFAF5FF.toInt() to 0xFF7E22CE.toInt(),
    )
    private val DARK_TINTS = listOf(
        0xFF1D283E.toInt() to 0xFF93C5FD.toInt(),
        0xFF1A2A2E.toInt() to 0xFF67E8F9.toInt(),
        0xFF24233C.toInt() to 0xFFC4B5FD.toInt(),
        0xFF1A2B24.toInt() to 0xFF86EFAC.toInt(),
        0xFF2B251D.toInt() to 0xFFFCD34D.toInt(),
        0xFF2B1F2E.toInt() to 0xFFF0ABFC.toInt(),
    )

    private data class Tile(val course: Schedule.Course, val lane: Int, val laneCount: Int)

    fun draw(
        ctx: Context,
        schedule: Schedule,
        week: Int,
        now: LocalDateTime,
        widthDp: Float,
        heightDp: Float,
    ): Bitmap? {
        if (widthDp < 120f || heightDp < 100f) return null
        val d = ctx.resources.displayMetrics.density
        // 控制位图总像素，防止 RemoteViews Binder 传输超限，同时保持高分屏清晰
        val scale = d.coerceAtMost(2.5f)
        val w = (widthDp * scale).toInt().coerceAtLeast(1)
        val h = (heightDp * scale).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)

        val dark = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val surfaceColor = ctx.getColor(R.color.kb_surface)
        val textColor = ctx.getColor(R.color.kb_text)
        val mutedColor = ctx.getColor(R.color.kb_muted)
        val accentColor = ctx.getColor(R.color.kb_hue)
        val accentSoft = ctx.getColor(R.color.kb_hue_soft)
        val mustColor = ctx.getColor(R.color.kb_negative)
        val lineColor = ctx.getColor(R.color.kb_rule)
        val doneBg = if (dark) Color.argb(14, 255, 255, 255) else 0xFFF1F3F7.toInt()

        val view = schedule.weekView(week)
        val days = view.columns
        val periods = schedule.periodList()
        if (periods.isEmpty()) return bmp

        val railW = 18f * scale
        val headerH = 26f * scale
        val colW = (w - railW) / days

        // 计算每节高度（午休/晚饭留微间距）
        val breakIndices = mutableSetOf<Int>()
        for (i in 1 until periods.size) {
            val gap = ChronoUnit.MINUTES.between(periods[i - 1].second.end, periods[i].second.start)
            if (gap >= 30L) breakIndices += i
        }
        val breakH = 4.5f * scale
        val availH = (h - headerH - breakIndices.size * breakH).coerceAtLeast(periods.size * 6f)
        val rowH = availH / periods.size

        val rowTop = HashMap<Int, Float>()
        val rowBottom = HashMap<Int, Float>()
        var y = headerH
        periods.forEachIndexed { idx, (num, _) ->
            if (idx in breakIndices) y += breakH
            rowTop[num] = y
            rowBottom[num] = y + rowH
            y += rowH
        }

        val today = now.toLocalDate()
        val todayCol = now.dayOfWeek.value.takeIf { it <= days && schedule.weekOf(today) == week }

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = lineColor
            strokeWidth = 0.8f * scale
        }

        // 1. 今日列浅蓝底 + 表头底线
        if (todayCol != null) {
            val tx = railW + (todayCol - 1) * colW
            paint.color = accentSoft
            paint.alpha = if (dark) 110 else 155
            c.drawRect(tx, 0f, tx + colW, h.toFloat(), paint)
            paint.alpha = 255
            paint.color = accentColor
            c.drawRect(tx, headerH - 1.8f * scale, tx + colW, headerH, paint)
        }

        c.drawLine(0f, headerH, w.toFloat(), headerH, linePaint)
        for (day in 0 until days) {
            val x = railW + day * colW
            c.drawLine(x, 0f, x, h.toFloat(), linePaint)
        }
        periods.forEachIndexed { idx, (num, _) ->
            val top = rowTop.getValue(num)
            c.drawLine(0f, top, w.toFloat(), top, linePaint)
            if (idx in breakIndices) {
                paint.color = if (dark) Color.argb(14, 255, 255, 255) else Color.argb(12, 14, 18, 27)
                c.drawRect(0f, top - breakH, w.toFloat(), top, paint)
            }
        }

        // 2. 星期表头文字
        val dayNumPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 9.5f * scale
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val dayNamePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 8f * scale
            typeface = Typeface.DEFAULT
        }
        for (day in 1..days) {
            val cx = railW + (day - 0.5f) * colW
            val isToday = day == todayCol
            val date = schedule.dateOf(week, day)
            dayNumPaint.color = if (isToday) accentColor else textColor
            val off = view.offDays.containsKey(day)
            val makeup = view.makeupDays[day]
            dayNamePaint.color = when {
                off -> mustColor
                makeup != null -> accentColor
                isToday -> accentColor
                else -> mutedColor
            }
            val numStr = date?.dayOfMonth?.toString() ?: Schedule.DAY_NAMES[day].takeLast(1)
            c.drawText(numStr, cx, 11.5f * scale, dayNumPaint)
            val label = when {
                off -> "休"
                makeup != null -> "补" + Schedule.DAY_NAMES[makeup.dayOfWeek.value].takeLast(1)
                else -> Schedule.DAY_NAMES[day]
            }
            c.drawText(label, cx, 21.5f * scale, dayNamePaint)
        }

        // 3. 左侧节次号
        val railPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 8f * scale
            color = mutedColor
            typeface = Typeface.MONOSPACE
        }
        for ((num, _) in periods) {
            val cy = (rowTop.getValue(num) + rowBottom.getValue(num)) / 2f + 2.8f * scale
            c.drawText(num.toString(), railW / 2f, cy, railPaint)
        }

        // 4. 课程块
        val nextToday = schedule.nextAfter(now)?.takeIf { schedule.weekOf(today) == week && it.date == today }?.course
        val tiles = view.displayCourses.groupBy { it.day }.values.flatMap(::placeLanes)
        val tints = if (dark) DARK_TINTS else LIGHT_TINTS
        val pad = 1.5f * scale
        val cr = 5f * scale

        for (tile in tiles) {
            val course = tile.course
            val top = rowTop[course.startSection] ?: continue
            val bot = rowBottom[course.endSection] ?: continue
            val laneW = colW / tile.laneCount
            val left = railW + (course.day - 1) * colW + laneW * tile.lane + pad
            val right = left + laneW - pad * 2
            val rect = RectF(left, top + pad, right, bot - pad)
            if (rect.width() < 4f || rect.height() < 4f) continue

            val times = schedule.timesOf(course)
            val item = view.itemFor(course)
            val origin = item?.course ?: course
            val cancelled = item?.cancelled == true
            val isLive = !cancelled && course.day == todayCol && !now.toLocalTime().isBefore(times.start) && now.toLocalTime().isBefore(times.end)
            val isDone = cancelled || (schedule.dateOf(week, course.day)?.atTime(times.end)?.let { !now.isBefore(it) } ?: false)
            val isNext = !isLive && !cancelled && origin == nextToday
            val isMust = !cancelled && schedule.markFor(origin, item?.week ?: week) != null

            val (tintBg, tintInk) = tints[abs(course.name.hashCode()) % tints.size]
            val bg = when {
                isLive -> accentColor
                isNext -> surfaceColor
                isDone -> doneBg
                else -> tintBg
            }
            val titleInk = when {
                isLive -> Color.WHITE
                isNext -> textColor
                isDone -> mutedColor
                else -> tintInk
            }
            val roomInk = when {
                isLive -> Color.argb(215, 255, 255, 255)
                else -> mutedColor
            }

            paint.style = Paint.Style.FILL
            paint.color = bg
            c.drawRoundRect(rect, cr, cr, paint)

            if (isNext) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 1.2f * scale
                paint.color = accentColor
                c.drawRoundRect(rect, cr, cr, paint)
                paint.style = Paint.Style.FILL
            }

            // 不得翘课左红边
            if (isMust) {
                c.save()
                val clipPath = android.graphics.Path().apply { addRoundRect(rect, cr, cr, android.graphics.Path.Direction.CW) }
                c.clipPath(clipPath)
                paint.color = mustColor
                c.drawRect(rect.left, rect.top, rect.left + 2.5f * scale, rect.bottom, paint)
                c.restore()
            }

            // 文字（课程简称 + 教室）
            val textPadL = (if (isMust) 4.5f else 3f) * scale
            val textPadR = 2.5f * scale
            val textW = (rect.width() - textPadL - textPadR).toInt().coerceAtLeast(1)
            val textTop = rect.top + 2.5f * scale
            val availTextH = rect.height() - 4.5f * scale

            val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = titleInk
                textSize = (if (days > 5) 7.5f else 8.5f) * scale
                typeface = Typeface.create(Typeface.DEFAULT, if (isDone) Typeface.NORMAL else Typeface.BOLD)
            }
            val shortName = shortCourseName(course.name)
            val maxNameLines = if (availTextH > 26f * scale) 2 else 1
            val nameLayout = StaticLayout.Builder.obtain(shortName, 0, shortName.length, namePaint, textW)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setMaxLines(maxNameLines)
                .setEllipsize(TextUtils.TruncateAt.END)
                .setIncludePad(false)
                .build()

            c.save()
            c.clipRect(rect)
            c.translate(rect.left + textPadL, textTop)
            nameLayout.draw(c)

            val room = course.room.trim()
            if (room.isNotEmpty() && availTextH - nameLayout.height > 8f * scale) {
                val roomPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = roomInk
                    textSize = (if (days > 5) 6.5f else 7.2f) * scale
                }
                val roomLayout = StaticLayout.Builder.obtain(room, 0, room.length, roomPaint, textW)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setMaxLines(1)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .setIncludePad(false)
                    .build()
                c.translate(0f, nameLayout.height + 1.5f * scale)
                roomLayout.draw(c)
            }
            c.restore()
        }

        // 5. 「现在」时间线
        if (todayCol != null) {
            val nowY = yAt(periods, rowTop, rowBottom, now.toLocalTime())
            if (nowY != null) {
                val tx = railW + (todayCol - 1) * colW
                paint.color = accentColor
                paint.alpha = 72
                paint.strokeWidth = 0.8f * scale
                c.drawLine(railW, nowY, w.toFloat(), nowY, paint)
                paint.alpha = 255
                paint.strokeWidth = 1.6f * scale
                c.drawLine(tx, nowY, tx + colW, nowY, paint)
                paint.style = Paint.Style.FILL
                paint.color = surfaceColor
                c.drawCircle(tx, nowY, 3.4f * scale, paint)
                paint.color = accentColor
                c.drawCircle(tx, nowY, 2.2f * scale, paint)
            }
        }

        return bmp
    }

    private fun placeLanes(courses: List<Schedule.Course>): List<Tile> {
        val result = mutableListOf<Tile>()
        val group = mutableListOf<Pair<Schedule.Course, Int>>()
        val ends = mutableListOf<Int>()
        var maxEnd = 0
        fun flush() {
            val count = ends.size.coerceAtLeast(1)
            for ((c, l) in group) result += Tile(c, l, count)
            group.clear(); ends.clear(); maxEnd = 0
        }
        for (c in courses.sortedBy { it.startSection }) {
            if (c.startSection > maxEnd && group.isNotEmpty()) flush()
            val lane = ends.indexOfFirst { it < c.startSection }.takeIf { it >= 0 } ?: ends.size
            if (lane == ends.size) ends += c.endSection else ends[lane] = c.endSection
            group += c to lane
            maxEnd = maxOf(maxEnd, c.endSection)
        }
        if (group.isNotEmpty()) flush()
        return result
    }

    private fun yAt(
        periods: List<Pair<Int, Schedule.Period>>,
        topMap: Map<Int, Float>,
        botMap: Map<Int, Float>,
        time: LocalTime,
    ): Float? {
        if (time < periods.first().second.start || time > periods.last().second.end) return null
        for (i in periods.indices) {
            val (n, p) = periods[i]
            val t = topMap.getValue(n)
            val b = botMap.getValue(n)
            if (!time.isBefore(p.start) && !time.isAfter(p.end)) {
                val dur = ChronoUnit.SECONDS.between(p.start, p.end).coerceAtLeast(1L)
                return t + (b - t) * ChronoUnit.SECONDS.between(p.start, time) / dur.toFloat()
            }
            val next = periods.getOrNull(i + 1) ?: continue
            if (time.isAfter(p.end) && time.isBefore(next.second.start)) {
                val dur = ChronoUnit.SECONDS.between(p.end, next.second.start).coerceAtLeast(1L)
                val nt = topMap.getValue(next.first)
                return b + (nt - b) * ChronoUnit.SECONDS.between(p.end, time) / dur.toFloat()
            }
        }
        return null
    }
}
