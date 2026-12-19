package top.nyqking.kb

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import top.nyqking.kb.ui.clockRange
import top.nyqking.kb.ui.hasValidRoom
import top.nyqking.kb.ui.sectionsText

/** 统一刷新全部 10 种桌面小组件，并共用同一套闹钟定时调度（零额外耗电）。 */
object WidgetUpdater {
    const val ACTION_TICK = "top.nyqking.kb.WIDGET_TICK"

    private const val DAY_LAYOUT_MIN_HEIGHT = 170
    private const val DAY_LAYOUT_FULL_HEIGHT = 250
    private const val PAD_H = 18

    private val ALL_PROVIDERS = listOf(
        NextClassWidget::class.java,
        SquareNextWidget::class.java,
        ObsidianNextWidget::class.java,
        TodayAgendaWidget::class.java,
        WeekGridWidget::class.java,
        CountdownWidget::class.java,
        ProgressRingWidget::class.java,
        ExamCountdownWidget::class.java,
        TasksWidget::class.java,
        TwoDayWidget::class.java,
    )

    private val TASK_ROWS = listOf(
        intArrayOf(R.id.kb_tk_row1, R.id.kb_tk_check1, R.id.kb_tk_name1, R.id.kb_tk_sub1),
        intArrayOf(R.id.kb_tk_row2, R.id.kb_tk_check2, R.id.kb_tk_name2, R.id.kb_tk_sub2),
        intArrayOf(R.id.kb_tk_row3, R.id.kb_tk_check3, R.id.kb_tk_name3, R.id.kb_tk_sub3),
        intArrayOf(R.id.kb_tk_row4, R.id.kb_tk_check4, R.id.kb_tk_name4, R.id.kb_tk_sub4),
    )

    private val NEXT_ROWS = listOf(
        intArrayOf(R.id.kb_row1, R.id.kb_row1_time, R.id.kb_row1_room, R.id.kb_row1_name),
        intArrayOf(R.id.kb_row2, R.id.kb_row2_time, R.id.kb_row2_room, R.id.kb_row2_name),
        intArrayOf(R.id.kb_row3, R.id.kb_row3_time, R.id.kb_row3_room, R.id.kb_row3_name),
    )

    private val AGENDA_ROWS = listOf(
        intArrayOf(R.id.kb_ag_row1, R.id.kb_ag_bar1, R.id.kb_ag_name1, R.id.kb_ag_sub1, R.id.kb_ag_room1),
        intArrayOf(R.id.kb_ag_row2, R.id.kb_ag_bar2, R.id.kb_ag_name2, R.id.kb_ag_sub2, R.id.kb_ag_room2),
        intArrayOf(R.id.kb_ag_row3, R.id.kb_ag_bar3, R.id.kb_ag_name3, R.id.kb_ag_sub3, R.id.kb_ag_room3),
        intArrayOf(R.id.kb_ag_row4, R.id.kb_ag_bar4, R.id.kb_ag_name4, R.id.kb_ag_sub4, R.id.kb_ag_room4),
        intArrayOf(R.id.kb_ag_row5, R.id.kb_ag_bar5, R.id.kb_ag_name5, R.id.kb_ag_sub5, R.id.kb_ag_room5),
    )

    private val TWO_DAY_TODAY_ROWS = listOf(
        intArrayOf(R.id.kb_tw_t_row1, R.id.kb_tw_t_bar1, R.id.kb_tw_t_name1, R.id.kb_tw_t_sub1, R.id.kb_tw_t_must1),
        intArrayOf(R.id.kb_tw_t_row2, R.id.kb_tw_t_bar2, R.id.kb_tw_t_name2, R.id.kb_tw_t_sub2, R.id.kb_tw_t_must2),
        intArrayOf(R.id.kb_tw_t_row3, R.id.kb_tw_t_bar3, R.id.kb_tw_t_name3, R.id.kb_tw_t_sub3, R.id.kb_tw_t_must3),
    )

    private val TWO_DAY_TOMORROW_ROWS = listOf(
        intArrayOf(R.id.kb_tw_m_row1, R.id.kb_tw_m_bar1, R.id.kb_tw_m_name1, R.id.kb_tw_m_sub1, R.id.kb_tw_m_must1),
        intArrayOf(R.id.kb_tw_m_row2, R.id.kb_tw_m_bar2, R.id.kb_tw_m_name2, R.id.kb_tw_m_sub2, R.id.kb_tw_m_must2),
        intArrayOf(R.id.kb_tw_m_row3, R.id.kb_tw_m_bar3, R.id.kb_tw_m_name3, R.id.kb_tw_m_sub3, R.id.kb_tw_m_must3),
    )

    private val TWO_DAY_TONES = intArrayOf(
        R.color.kb_ruler_has, R.color.kb_twoday_slate, R.color.kb_twoday_indigo,
    )

    fun hasAnyWidget(ctx: Context): Boolean {
        val mgr = AppWidgetManager.getInstance(ctx)
        return ALL_PROVIDERS.any { mgr.getAppWidgetIds(ComponentName(ctx, it)).isNotEmpty() }
    }

    // 十种组件共享边界闹钟和一个兜底 Job，不再分别向系统请求周期更新。
    @Synchronized
    fun updateAll(ctx: Context) {
        val mgr = AppWidgetManager.getInstance(ctx)
        val nextIds = mgr.getAppWidgetIds(ComponentName(ctx, NextClassWidget::class.java))
        val squareIds = mgr.getAppWidgetIds(ComponentName(ctx, SquareNextWidget::class.java))
        val obsidianIds = mgr.getAppWidgetIds(ComponentName(ctx, ObsidianNextWidget::class.java))
        val agendaIds = mgr.getAppWidgetIds(ComponentName(ctx, TodayAgendaWidget::class.java))
        val weekIds = mgr.getAppWidgetIds(ComponentName(ctx, WeekGridWidget::class.java))
        val countdownIds = mgr.getAppWidgetIds(ComponentName(ctx, CountdownWidget::class.java))
        val ringIds = mgr.getAppWidgetIds(ComponentName(ctx, ProgressRingWidget::class.java))
        val examIds = mgr.getAppWidgetIds(ComponentName(ctx, ExamCountdownWidget::class.java))
        val taskIds = mgr.getAppWidgetIds(ComponentName(ctx, TasksWidget::class.java))
        val twoDayIds = mgr.getAppWidgetIds(ComponentName(ctx, TwoDayWidget::class.java))

        val total = nextIds.size + squareIds.size + obsidianIds.size + agendaIds.size + weekIds.size +
            countdownIds.size + ringIds.size + examIds.size + taskIds.size + twoDayIds.size
        KeepAlive.reconcileWatchdog(ctx, widgets = total > 0)
        if (total == 0) {
            KeepAliveService.refresh(ctx)
            return cancelTicks(ctx)
        }

        val deviceNow = ZonedDateTime.now().truncatedTo(ChronoUnit.MINUTES)
        val now = deviceNow.schoolTime()
        val schedule = ScheduleStore.load(ctx)
        val content = Content.of(schedule, deviceNow)

        for (id in nextIds) mgr.updateAppWidget(id, nextViews(ctx, content, mgr.getAppWidgetOptions(id)))
        for (id in squareIds) mgr.updateAppWidget(id, square(ctx, content))
        for (id in obsidianIds) mgr.updateAppWidget(id, obsidian(ctx, content, mgr.getAppWidgetOptions(id)))
        for (id in agendaIds) mgr.updateAppWidget(id, agenda(ctx, schedule, deviceNow, mgr.getAppWidgetOptions(id)))
        for (id in weekIds) mgr.updateAppWidget(id, weekGrid(ctx, schedule, now, mgr.getAppWidgetOptions(id)))
        // 今明双栏的变化点（下课、午夜）都已在 nextChangeAfter 和下面的设备午夜里，不用额外加闹钟
        for (id in twoDayIds) mgr.updateAppWidget(id, twoDayViews(ctx, schedule, now, deviceNow.zone, mgr.getAppWidgetOptions(id)))

        val extraBoundaries = mutableListOf(deviceNow.toLocalDate().plusDays(1).atStartOfDay(deviceNow.zone).schoolTime())
        if (countdownIds.isNotEmpty()) {
            val cd = WidgetModels.countdown(schedule, now, deviceNow.zone)
            for (id in countdownIds) mgr.updateAppWidget(id, countdownViews(ctx, cd, mgr.getAppWidgetOptions(id)))
            // 离下一节还很久时只写“明天 08:00”，进入倒数窗口的那一刻要刷新一次换成走字
            if (cd.kind == WidgetModels.Countdown.Kind.NEXT && cd.targetAt == null) {
                schedule?.nextAfter(now)?.startAt?.minusHours(WidgetModels.TICK_WINDOW_HOURS)?.let { extraBoundaries += it }
            }
        }
        if (ringIds.isNotEmpty()) {
            val model = WidgetModels.dayProgress(schedule, now, deviceNow.zone)
            for (id in ringIds) mgr.updateAppWidget(id, ring(ctx, schedule, now, model, mgr.getAppWidgetOptions(id)))
        }
        if (examIds.isNotEmpty()) {
            val card = WidgetModels.examCard(schedule, now, deviceNow.zone)
            for (id in examIds) mgr.updateAppWidget(id, exam(ctx, card, mgr.getAppWidgetOptions(id)))
            schedule?.upcomingExams(now)?.forEach { e -> listOfNotNull(e.startAt, e.endAt).forEach { extraBoundaries += it } }
        }
        if (taskIds.isNotEmpty()) {
            val items = Agenda.load(ctx)
            for (id in taskIds) mgr.updateAppWidget(id, tasks(ctx, items, deviceNow.toLocalDateTime(), mgr.getAppWidgetOptions(id)))
            val today = deviceNow.toLocalDate()
            fun schoolTimeOf(local: LocalDateTime) = local.atZone(deviceNow.zone).schoolTime()
            Agenda.eventsOn(items, today).forEach {
                extraBoundaries += schoolTimeOf(it.startAt)
                extraBoundaries += schoolTimeOf(it.endAt)
            }
            Agenda.openTasks(items, today.plusDays(1).atStartOfDay()).forEach { extraBoundaries += schoolTimeOf(it.dueAt) }
        }

        if (schedule == null) cancelTicks(ctx) else scheduleTicks(ctx, schedule, now, extraBoundaries)
        KeepAliveService.refresh(ctx)
    }

    // ---- 1. 下一节课（全能自适应 4×1 / 4×2 / 4×3） ----

    private fun nextViews(ctx: Context, c: Content, options: Bundle?): RemoteViews {
        val widthDp = (options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) ?: 0).takeIf { it > 0 } ?: 340
        val ruler = c.ruler?.let { Ruler.draw(ctx, it, (widthDp - 2 * PAD_H).toFloat()) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return RemoteViews(
                mapOf(
                    SizeF(110f, 60f) to compact(ctx, c),
                    SizeF(180f, DAY_LAYOUT_MIN_HEIGHT.toFloat()) to day(ctx, c, ruler, maxRows = 1, rowsTitle = false),
                    SizeF(180f, DAY_LAYOUT_FULL_HEIGHT.toFloat()) to day(ctx, c, ruler, maxRows = 3, rowsTitle = true),
                ),
            )
        }
        val h = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT) ?: 0
        return when {
            h >= DAY_LAYOUT_FULL_HEIGHT -> day(ctx, c, ruler, maxRows = 3, rowsTitle = true)
            h >= DAY_LAYOUT_MIN_HEIGHT -> day(ctx, c, ruler, maxRows = 1, rowsTitle = false)
            else -> compact(ctx, c)
        }
    }

    /** 4×1：教室在左，几点在右 */
    internal fun compact(ctx: Context, c: Content): RemoteViews {
        val v = RemoteViews(ctx.packageName, R.layout.kb_widget_next)
        v.setTextViewText(R.id.kb_room, c.heroTitle)
        v.setTextViewTextSize(R.id.kb_room, TypedValue.COMPLEX_UNIT_SP, if (c.empty) 19f else 23f)
        val name = if (c.must == null) c.heroSubtitle else SpannableStringBuilder(c.heroSubtitle).apply {
            append(" · ")
            val from = length
            append("不得翘课")
            setSpan(ForegroundColorSpan(ctx.getColor(R.color.kb_negative)), from, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(StyleSpan(Typeface.BOLD), from, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        v.setTextViewText(R.id.kb_name, name)
        v.setTextColor(R.id.kb_name, ctx.getColor(if (c.empty) R.color.kb_muted else R.color.kb_text))
        v.setViewVisibility(R.id.kb_side, if (c.empty) View.GONE else View.VISIBLE)
        v.setTextViewText(R.id.kb_big, c.sideBig)
        v.setTextColor(R.id.kb_big, ctx.getColor(if (c.must != null) R.color.kb_negative else if (c.quiet) R.color.kb_text else R.color.kb_hue))
        v.setTextViewText(R.id.kb_small, c.sideSmall)
        v.setImageViewResource(R.id.kb_accent, accentBar(c))
        v.setInt(R.id.kb_root, "setBackgroundResource", surface(c))
        onClickOpen(ctx, v)
        return v
    }

    /** 小组件 2.0：左侧状态色条 */
    private fun accentBar(c: Content) = when {
        c.must != null -> R.drawable.kb_widget_bar_must
        c.empty -> R.drawable.kb_widget_bar_done
        c.quiet -> R.drawable.kb_widget_bar_upcoming
        else -> R.drawable.kb_widget_bar_live
    }

    /** 小组件 2.0：不得翘课时整张卡片换成红色微光底板 */
    private fun surface(c: Content) = if (c.must != null) R.drawable.kb_widget_bg_must else R.drawable.kb_widget_bg

    private fun stateChip(c: Content) = when {
        c.must != null -> R.drawable.kb_must_bg
        c.quiet || c.empty -> R.drawable.kb_widget_pill_muted
        else -> R.drawable.kb_widget_pill_accent
    }

    /** 4×2 / 4×3：状态 → 教室 → 课名和时间 → 接下来 → 精密节次尺 */
    internal fun day(ctx: Context, c: Content, ruler: Bitmap?, maxRows: Int, rowsTitle: Boolean): RemoteViews {
        val v = RemoteViews(ctx.packageName, R.layout.kb_widget_day)
        v.setTextViewText(R.id.kb_state, c.state)
        v.setTextColor(R.id.kb_state, ctx.getColor(if (c.must != null) R.color.kb_negative else if (c.quiet || c.empty) R.color.kb_muted else R.color.kb_hue))
        v.setInt(R.id.kb_state, "setBackgroundResource", stateChip(c))
        v.setInt(R.id.kb_root, "setBackgroundResource", surface(c))
        v.setTextViewText(R.id.kb_date_line, c.dateLine)
        v.setTextViewText(R.id.kb_room, c.heroTitle)
        v.setTextViewTextSize(R.id.kb_room, TypedValue.COMPLEX_UNIT_SP, if (c.empty) 22f else 29f)
        v.setTextViewText(R.id.kb_name, c.heroSubtitle)
        v.setTextColor(R.id.kb_name, ctx.getColor(if (c.empty) R.color.kb_muted else R.color.kb_text))
        v.setTextViewText(R.id.kb_time, c.time)
        v.setViewVisibility(R.id.kb_time, if (c.time.isEmpty()) View.GONE else View.VISIBLE)
        v.setTextViewText(R.id.kb_must, c.must.orEmpty())
        v.setViewVisibility(R.id.kb_must, if (c.must == null) View.GONE else View.VISIBLE)

        val rows = c.rows.take(maxRows)
        val title = when {
            !rowsTitle || c.rowsTitle.isEmpty() -> ""
            c.restCount > rows.size -> "${c.rowsTitle} ${c.restCount} 节"
            else -> c.rowsTitle
        }
        v.setViewVisibility(R.id.kb_rows, if (rows.isEmpty() && title.isEmpty()) View.GONE else View.VISIBLE)
        v.setTextViewText(R.id.kb_rows_title, title)
        v.setViewVisibility(R.id.kb_rows_title, if (title.isEmpty()) View.GONE else View.VISIBLE)
        NEXT_ROWS.forEachIndexed { i, (row, time, room, name) ->
            val r = rows.getOrNull(i)
            v.setViewVisibility(row, if (r == null) View.GONE else View.VISIBLE)
            if (r != null) {
                v.setTextViewText(time, r.time)
                v.setTextViewText(room, r.room)
                v.setTextViewText(name, r.name)
            }
        }

        if (ruler != null) v.setImageViewBitmap(R.id.kb_ruler, ruler)
        v.setViewVisibility(R.id.kb_ruler, if (ruler == null) View.GONE else View.VISIBLE)
        onClickOpen(ctx, v)
        return v
    }

    // ---- 2. 极简方块 (2×2) ----

    internal fun square(ctx: Context, c: Content): RemoteViews {
        val v = RemoteViews(ctx.packageName, R.layout.kb_widget_square)
        val isMust = c.must != null
        v.setTextViewText(R.id.kb_sq_state, "● ${c.shortState}")
        v.setTextColor(
            R.id.kb_sq_state,
            ctx.getColor(if (isMust) R.color.kb_negative else if (c.quiet || c.empty) R.color.kb_muted else R.color.kb_hue),
        )
        v.setInt(
            R.id.kb_sq_state,
            "setBackgroundResource",
            when {
                isMust -> R.drawable.kb_must_bg
                c.quiet || c.empty -> R.drawable.kb_widget_pill_muted
                else -> R.drawable.kb_widget_pill_accent
            },
        )
        v.setTextViewText(R.id.kb_sq_badge, if (c.empty) "" else c.shortBadge)
        v.setTextViewText(R.id.kb_sq_room, c.heroTitle)
        v.setTextViewTextSize(
            R.id.kb_sq_room,
            TypedValue.COMPLEX_UNIT_SP,
            when {
                c.empty -> 18f
                c.heroTitle.length >= 7 -> 20f
                else -> 25f
            },
        )
        v.setTextViewText(R.id.kb_sq_name, c.heroSubtitle)
        v.setTextColor(R.id.kb_sq_name, ctx.getColor(if (c.empty) R.color.kb_muted else R.color.kb_text))
        v.setTextViewText(R.id.kb_sq_must, c.must.orEmpty())
        v.setViewVisibility(R.id.kb_sq_must, if (isMust) View.VISIBLE else View.GONE)
        v.setTextViewText(R.id.kb_sq_time, c.time)
        v.setTextViewText(R.id.kb_sq_sec, c.sections)
        v.setInt(R.id.kb_root, "setBackgroundResource", surface(c))
        onClickOpen(ctx, v)
        return v
    }

    // ---- 3. 曜石微光 (4×2 永暗玻璃流光风格) ----

    internal fun obsidian(ctx: Context, c: Content, options: Bundle?): RemoteViews {
        val v = RemoteViews(ctx.packageName, R.layout.kb_widget_obsidian)
        val isMust = c.must != null
        v.setInt(
            R.id.kb_root,
            "setBackgroundResource",
            if (isMust) R.drawable.kb_widget_obsidian_must_bg else R.drawable.kb_widget_obsidian_bg,
        )
        v.setTextViewText(R.id.kb_ob_state, "● ${c.state}")
        v.setTextColor(
            R.id.kb_ob_state,
            ctx.getColor(if (isMust) R.color.kb_obsidian_must else if (c.quiet || c.empty) R.color.kb_obsidian_muted else R.color.kb_obsidian_accent),
        )
        v.setInt(
            R.id.kb_ob_state,
            "setBackgroundResource",
            if (isMust) R.drawable.kb_widget_obsidian_must_pill else R.drawable.kb_widget_obsidian_pill,
        )
        v.setTextViewText(R.id.kb_ob_must, c.must.orEmpty())
        v.setViewVisibility(R.id.kb_ob_must, if (isMust) View.VISIBLE else View.GONE)
        v.setTextViewText(R.id.kb_ob_date, c.dateLine)

        v.setTextViewText(R.id.kb_ob_room, c.heroTitle)
        v.setTextViewTextSize(R.id.kb_ob_room, TypedValue.COMPLEX_UNIT_SP, if (c.empty) 20f else 28f)
        val sub = if (c.empty) c.heroSubtitle else listOf(c.heroSubtitle, c.sections).filter { it.isNotBlank() }.joinToString(" · ")
        v.setTextViewText(R.id.kb_ob_name, sub)

        v.setViewVisibility(R.id.kb_ob_side, if (c.empty) View.GONE else View.VISIBLE)
        v.setTextViewText(R.id.kb_ob_time_big, c.sideBig)
        v.setTextViewText(R.id.kb_ob_time_sub, c.sideSmall)

        val widthDp = (options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) ?: 0).takeIf { it > 0 } ?: 340
        val ruler = c.ruler?.let { Ruler.draw(ctx, it, (widthDp - 2 * PAD_H).toFloat(), forceObsidian = true) }
        if (ruler != null) v.setImageViewBitmap(R.id.kb_ob_ruler, ruler)
        v.setViewVisibility(R.id.kb_ob_ruler, if (ruler == null) View.GONE else View.VISIBLE)
        onClickOpen(ctx, v)
        return v
    }

    // ---- 4. 今日日程 · 时间轴 ----

    internal fun agenda(ctx: Context, schedule: Schedule?, now: ZonedDateTime, options: Bundle?): RemoteViews {
        val v = RemoteViews(ctx.packageName, R.layout.kb_widget_agenda)
        val today = now.toLocalDate()
        val heightDp = (options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT) ?: 0).takeIf { it > 0 } ?: 240
        val maxItems = when {
            heightDp < 165 -> 2
            heightDp < 215 -> 3
            heightDp < 275 -> 4
            else -> 5
        }

        if (schedule == null) {
            v.setTextViewText(R.id.kb_ag_title, "上理助手")
            v.setTextViewText(R.id.kb_ag_badge, "未登录")
            v.setTextViewText(R.id.kb_ag_empty, "打开上理助手登录一次，桌面即可显示完整今日日程。")
            v.setViewVisibility(R.id.kb_ag_empty, View.VISIBLE)
            AGENDA_ROWS.forEach { v.setViewVisibility(it[0], View.GONE) }
            v.setViewVisibility(R.id.kb_ag_more, View.GONE)
            onClickOpen(ctx, v)
            return v
        }

        val instant = now.toInstant()
        val schoolDate = now.schoolTime().toLocalDate()
        val todaySlots = schedule.slotsOn(today, now.zone)
        val allDoneToday = todaySlots.isNotEmpty() && todaySlots.all { !instant.isBefore(it.endInstant) }
        // 今天没课或全上完了，自动贴心预告下一个上课日
        var displayDate = today
        var displaySlots = todaySlots
        var isPreview = false
        if (todaySlots.isEmpty() || allDoneToday) {
            val next = schedule.nextClassDay(today, now.zone)
            if (next != null) {
                displayDate = next.first
                displaySlots = next.second
                isPreview = true
            }
        }

        val rel = when (ChronoUnit.DAYS.between(today, displayDate)) {
            0L -> "${displayDate.monthValue}月${displayDate.dayOfMonth}日 ${Schedule.DAY_NAMES[displayDate.dayOfWeek.value]}"
            1L -> "明天 · ${Schedule.DAY_NAMES[displayDate.dayOfWeek.value]}"
            2L -> "后天 · ${Schedule.DAY_NAMES[displayDate.dayOfWeek.value]}"
            else -> "${displayDate.monthValue}月${displayDate.dayOfMonth}日 ${Schedule.DAY_NAMES[displayDate.dayOfWeek.value]}"
        }
        v.setTextViewText(R.id.kb_ag_title, rel)

        val displayWeek = displaySlots.firstOrNull()?.week
        val todayOff = schedule.dayInfo(schoolDate)?.takeIf { it.off && now.offset == SCHOOL_ZONE }
        val badgeText = buildString {
            if (isPreview && todayOff != null) append("今天${todayOff.name.ifBlank { "放假" }} · ")
            if (isPreview) append("预告 · ")
            if (displayWeek != null && displayWeek >= 1) append("第 $displayWeek 周 · ")
            append("${displaySlots.size} 门课")
        }
        v.setTextViewText(R.id.kb_ag_badge, badgeText)
        v.setInt(R.id.kb_ag_badge, "setBackgroundResource", if (isPreview) R.drawable.kb_widget_pill_muted else R.drawable.kb_widget_pill_accent)
        v.setTextColor(R.id.kb_ag_badge, ctx.getColor(if (isPreview) R.color.kb_muted else R.color.kb_hue))

        if (displaySlots.isEmpty()) {
            v.setTextViewText(R.id.kb_ag_empty, if (schedule.isAfterTerm(schoolDate)) "这学期的课已经全部上完了。" else "近期没有安排课程。")
            v.setViewVisibility(R.id.kb_ag_empty, View.VISIBLE)
            AGENDA_ROWS.forEach { v.setViewVisibility(it[0], View.GONE) }
            v.setViewVisibility(R.id.kb_ag_more, View.GONE)
            onClickOpen(ctx, v)
            return v
        }

        v.setViewVisibility(R.id.kb_ag_empty, View.GONE)
        val shown = displaySlots.take(maxItems)
        AGENDA_ROWS.forEachIndexed { i, (rowId, barId, nameId, subId, roomId) ->
            val slot = shown.getOrNull(i)
            v.setViewVisibility(rowId, if (slot == null) View.GONE else View.VISIBLE)
            if (slot != null) {
                val course = slot.course
                val isLive = !isPreview && !instant.isBefore(slot.startInstant) && instant.isBefore(slot.endInstant)
                val isDone = !isPreview && !instant.isBefore(slot.endInstant)
                val mustReason = schedule.mustReason(slot)
                val isMust = mustReason != null

                val barRes = when {
                    isLive -> R.drawable.kb_widget_bar_live
                    isMust -> R.drawable.kb_widget_bar_must
                    isDone -> R.drawable.kb_widget_bar_done
                    else -> R.drawable.kb_widget_bar_upcoming
                }
                v.setImageViewResource(barId, barRes)
                v.setTextViewText(nameId, course.name)
                v.setTextColor(
                    nameId,
                    ctx.getColor(if (isLive) R.color.kb_hue else if (isDone) R.color.kb_muted else R.color.kb_text),
                )
                val timeStr = clockRange(slot.startInstant, slot.endInstant, now.zone)
                val subStr = when {
                    isLive -> "正在上课 · $timeStr"
                    isMust -> "$timeStr · ${if (mustReason.isBlank()) "不得翘课" else "不得翘课 · $mustReason"}"
                    else -> "$timeStr · ${course.sectionsText()}"
                }
                v.setTextViewText(subId, subStr)
                v.setTextColor(
                    subId,
                    ctx.getColor(if (isLive) R.color.kb_hue else if (isMust) R.color.kb_negative else R.color.kb_muted),
                )
                v.setTextViewText(roomId, course.room.ifBlank { "未排地点" })
                v.setTextColor(roomId, ctx.getColor(if (isDone) R.color.kb_muted else R.color.kb_text))
            }
        }

        val overflow = displaySlots.size - shown.size
        v.setViewVisibility(R.id.kb_ag_more, if (overflow > 0) View.VISIBLE else View.GONE)
        if (overflow > 0) v.setTextViewText(R.id.kb_ag_more, "还有 $overflow 门课，点击查看完整课表")
        onClickOpen(ctx, v)
        return v
    }

    // ---- 5. 本周课表 · 迷你周视图 ----

    internal fun weekGrid(ctx: Context, schedule: Schedule?, now: LocalDateTime, options: Bundle?): RemoteViews {
        val v = RemoteViews(ctx.packageName, R.layout.kb_widget_week)
        if (schedule == null) {
            v.setTextViewText(R.id.kb_wk_title, "本周课表")
            v.setTextViewText(R.id.kb_wk_sub, "")
            v.setViewVisibility(R.id.kb_wk_grid, View.GONE)
            v.setViewVisibility(R.id.kb_wk_empty, View.VISIBLE)
            onClickOpen(ctx, v, openWeek = true)
            return v
        }

        val today = now.toLocalDate()
        val week = schedule.currentDisplayWeek(today)
        val curW = schedule.weekOf(today)
        val tag = when {
            curW != null && week == curW -> " · 本周"
            curW != null && week == curW + 1 -> " · 下周"
            else -> ""
        }
        val count = schedule.weekView(week).items.count { !it.cancelled }
        v.setTextViewText(R.id.kb_wk_title, "第 $week 周$tag")
        v.setTextViewText(R.id.kb_wk_sub, "$count 次课 · 北京时间")

        val widthDp = ((options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) ?: 0).takeIf { it > 0 } ?: 340) - 24
        val heightDp = ((options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT) ?: 0).takeIf { it > 0 } ?: 320) - 52
        val bmp = WeekWidgetRenderer.draw(
            ctx, schedule, week, now,
            widthDp = widthDp.coerceAtLeast(200).toFloat(),
            heightDp = heightDp.coerceAtLeast(160).toFloat(),
        )
        if (bmp != null) {
            v.setImageViewBitmap(R.id.kb_wk_grid, bmp)
            v.setViewVisibility(R.id.kb_wk_grid, View.VISIBLE)
            v.setViewVisibility(R.id.kb_wk_empty, View.GONE)
        } else {
            v.setViewVisibility(R.id.kb_wk_grid, View.GONE)
            v.setViewVisibility(R.id.kb_wk_empty, View.VISIBLE)
        }
        onClickOpen(ctx, v, openWeek = true)
        return v
    }

    // ---- 6. 倒计时 ----

    private const val COUNTDOWN_WIDE_DP = 170

    private fun countdownViews(ctx: Context, cd: WidgetModels.Countdown, options: Bundle?): RemoteViews {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return RemoteViews(
                mapOf(
                    SizeF(100f, 40f) to countdown(ctx, cd, wide = false),
                    SizeF(COUNTDOWN_WIDE_DP.toFloat(), 40f) to countdown(ctx, cd, wide = true),
                ),
            )
        }
        val w = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) ?: 0
        return countdown(ctx, cd, wide = w == 0 || w >= COUNTDOWN_WIDE_DP)
    }

    internal fun countdown(ctx: Context, cd: WidgetModels.Countdown, wide: Boolean): RemoteViews {
        val v = RemoteViews(ctx.packageName, R.layout.kb_widget_countdown)
        val live = cd.kind == WidgetModels.Countdown.Kind.LIVE
        v.setTextViewText(R.id.kb_cd_label, cd.label)
        v.setTextColor(
            R.id.kb_cd_label,
            ctx.getColor(if (cd.must) R.color.kb_negative else if (live) R.color.kb_hue else R.color.kb_muted),
        )
        val target = cd.targetAt
        if (target != null) {
            val base = SystemClock.elapsedRealtime() + (millis(target) - System.currentTimeMillis())
            v.setChronometerCountDown(R.id.kb_cd_timer, true)
            v.setChronometer(R.id.kb_cd_timer, base, null, true)
            v.setViewVisibility(R.id.kb_cd_timer, View.VISIBLE)
            v.setViewVisibility(R.id.kb_cd_static, View.GONE)
            v.setTextColor(R.id.kb_cd_timer, ctx.getColor(if (cd.must) R.color.kb_negative else R.color.kb_text))
        } else {
            v.setChronometer(R.id.kb_cd_timer, SystemClock.elapsedRealtime(), null, false)
            v.setViewVisibility(R.id.kb_cd_timer, View.GONE)
            v.setViewVisibility(R.id.kb_cd_static, View.VISIBLE)
            v.setTextViewText(R.id.kb_cd_static, cd.staticText)
        }
        v.setViewVisibility(R.id.kb_cd_side, if (wide) View.VISIBLE else View.GONE)
        v.setTextViewText(R.id.kb_cd_title, cd.title)
        v.setTextViewText(R.id.kb_cd_sub, cd.subtitle)
        v.setTextColor(R.id.kb_cd_sub, ctx.getColor(if (cd.must) R.color.kb_negative else R.color.kb_muted))
        v.setViewVisibility(R.id.kb_cd_progress, if (live) View.VISIBLE else View.GONE)
        if (live) v.setProgressBar(R.id.kb_cd_progress, 1000, cd.progress, false)
        v.setImageViewResource(
            R.id.kb_cd_accent,
            when {
                cd.must -> R.drawable.kb_widget_bar_must
                live -> R.drawable.kb_widget_bar_live
                cd.kind == WidgetModels.Countdown.Kind.NONE -> R.drawable.kb_widget_bar_done
                else -> R.drawable.kb_widget_bar_upcoming
            },
        )
        v.setInt(R.id.kb_root, "setBackgroundResource", if (cd.must) R.drawable.kb_widget_bg_must else R.drawable.kb_widget_bg)
        onClickOpen(ctx, v)
        return v
    }

    // ---- 7. 今日进度环 ----

    internal fun ring(
        ctx: Context,
        schedule: Schedule?,
        now: LocalDateTime,
        model: WidgetModels.DayProgress,
        options: Bundle?,
    ): RemoteViews {
        val v = RemoteViews(ctx.packageName, R.layout.kb_widget_ring)
        val w = (options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) ?: 0).takeIf { it > 0 } ?: 150
        val h = (options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT) ?: 0).takeIf { it > 0 } ?: 150
        // 去掉内边距、顶栏和底部一行文字后，圆环能占的最大正方形
        val size = minOf(w - 28, h - 70).coerceIn(56, 200)
        v.setImageViewBitmap(R.id.kb_pr_ring, ProgressRing.draw(ctx, model, size.toFloat()))
        v.setTextViewText(R.id.kb_pr_big, model.big)
        v.setTextViewTextSize(R.id.kb_pr_big, TypedValue.COMPLEX_UNIT_SP, if (model.big.length > 3) 20f else 24f)
        v.setTextViewText(R.id.kb_pr_small, model.small)
        v.setTextViewText(R.id.kb_pr_foot, model.foot)
        v.setTextColor(R.id.kb_pr_foot, ctx.getColor(if (model.accentLive) R.color.kb_hue else R.color.kb_muted))
        val week = schedule?.weekOf(now.toLocalDate())?.takeIf { it >= 1 && !schedule.isAfterTerm(now.toLocalDate()) }
        v.setTextViewText(R.id.kb_pr_badge, week?.let { "第 $it 周" } ?: Schedule.DAY_NAMES[now.dayOfWeek.value])
        onClickOpen(ctx, v)
        return v
    }

    // ---- 8. 考试倒计时 ----

    internal fun exam(ctx: Context, card: WidgetModels.ExamCard, options: Bundle?): RemoteViews {
        val v = RemoteViews(ctx.packageName, R.layout.kb_widget_exam)
        val h = (options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT) ?: 0).takeIf { it > 0 } ?: 150
        v.setTextViewText(R.id.kb_ex_badge, card.badge)
        v.setInt(R.id.kb_ex_badge, "setBackgroundResource", if (card.soon) R.drawable.kb_must_bg else R.drawable.kb_widget_pill_accent)
        v.setTextColor(R.id.kb_ex_badge, ctx.getColor(if (card.soon) R.color.kb_negative_ink else R.color.kb_hue))
        val showMain = !card.empty
        v.setViewVisibility(R.id.kb_ex_hero, if (showMain) View.VISIBLE else View.GONE)
        v.setViewVisibility(R.id.kb_ex_name, if (showMain) View.VISIBLE else View.GONE)
        v.setViewVisibility(R.id.kb_ex_meta, if (showMain && card.meta.isNotEmpty()) View.VISIBLE else View.GONE)
        v.setViewVisibility(R.id.kb_ex_empty, if (showMain) View.GONE else View.VISIBLE)
        v.setTextViewText(R.id.kb_ex_empty, card.note)
        v.setTextViewText(R.id.kb_ex_days, card.days)
        v.setTextViewTextSize(R.id.kb_ex_days, TypedValue.COMPLEX_UNIT_SP, if (card.days.length > 2) 26f else 34f)
        v.setTextColor(R.id.kb_ex_days, ctx.getColor(if (card.soon) R.color.kb_negative else R.color.kb_text))
        v.setTextViewText(R.id.kb_ex_unit, card.unit)
        v.setViewVisibility(R.id.kb_ex_unit, if (card.unit.isEmpty()) View.GONE else View.VISIBLE)
        v.setTextViewText(R.id.kb_ex_name, card.name)
        v.setTextViewText(R.id.kb_ex_meta, card.meta)
        val maxRows = when {
            h >= 230 -> 2
            h >= 180 -> 1
            else -> 0
        }
        val rows = card.rows.take(maxRows)
        v.setViewVisibility(R.id.kb_ex_rows, if (rows.isEmpty()) View.GONE else View.VISIBLE)
        listOf(
            Triple(R.id.kb_ex_row1, R.id.kb_ex_row1_date, R.id.kb_ex_row1_name),
            Triple(R.id.kb_ex_row2, R.id.kb_ex_row2_date, R.id.kb_ex_row2_name),
        ).forEachIndexed { i, (row, date, name) ->
            val r = rows.getOrNull(i)
            v.setViewVisibility(row, if (r == null) View.GONE else View.VISIBLE)
            if (r != null) {
                v.setTextViewText(date, r.date)
                v.setTextViewText(name, r.name)
            }
        }
        onClickOpen(ctx, v)
        return v
    }

    // ---- 9. 待办与日程 ----

    internal fun tasks(ctx: Context, items: List<AgendaItem>, now: LocalDateTime, options: Bundle?): RemoteViews {
        val v = RemoteViews(ctx.packageName, R.layout.kb_widget_tasks)
        val h = (options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT) ?: 0).takeIf { it > 0 } ?: 180
        val maxRows = when {
            h < 150 -> 2
            h < 205 -> 3
            else -> 4
        }
        val list = WidgetModels.taskList(items, now, maxRows)
        v.setTextViewText(R.id.kb_tk_badge, list.badge)
        val anyOverdue = list.rows.any { it.overdue }
        v.setInt(R.id.kb_tk_badge, "setBackgroundResource", if (anyOverdue) R.drawable.kb_must_bg else R.drawable.kb_widget_pill_accent)
        v.setTextColor(R.id.kb_tk_badge, ctx.getColor(if (anyOverdue) R.color.kb_negative_ink else R.color.kb_hue))
        v.setViewVisibility(R.id.kb_tk_empty, if (list.rows.isEmpty()) View.VISIBLE else View.GONE)
        TASK_ROWS.forEachIndexed { i, (row, check, name, sub) ->
            val r = list.rows.getOrNull(i)
            v.setViewVisibility(row, if (r == null) View.GONE else View.VISIBLE)
            if (r == null) return@forEachIndexed
            v.setTextViewText(name, r.title)
            v.setTextViewText(sub, r.sub)
            v.setTextColor(
                sub,
                ctx.getColor(if (r.overdue) R.color.kb_negative else if (r.urgent) R.color.kb_hue else R.color.kb_muted),
            )
            val id = r.taskId
            if (id != null) {
                v.setImageViewResource(check, if (r.overdue) R.drawable.kb_widget_check_overdue else R.drawable.kb_widget_check)
                val done = Intent(ctx, TaskToggleReceiver::class.java)
                    .setAction(TaskToggleReceiver.ACTION_DONE)
                    // 每一行用自己的地址，系统才会把它们当成不同的点击，不会互相覆盖
                    .setData(Uri.parse("kb://task/" + Uri.encode(id)))
                    .putExtra(TaskToggleReceiver.EXTRA_ID, id)
                v.setOnClickPendingIntent(
                    check,
                    PendingIntent.getBroadcast(ctx, 0, done, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
                )
            } else {
                v.setImageViewResource(check, R.drawable.kb_widget_event_dot)
                // 日程不能打勾，点它和点卡片其他地方一样打开 App
                v.setOnClickPendingIntent(check, openAppIntent(ctx, openWeek = false))
            }
        }
        val more = list.total - list.rows.size
        v.setViewVisibility(R.id.kb_tk_more, if (more > 0) View.VISIBLE else View.GONE)
        if (more > 0) v.setTextViewText(R.id.kb_tk_more, "还有 $more 项，点击查看全部")
        onClickOpen(ctx, v)
        return v
    }

    // ---- 10. 今明课表 · 双栏 (4×2) ----

    private fun twoDayViews(ctx: Context, schedule: Schedule?, now: LocalDateTime, zone: java.time.ZoneId, options: Bundle?): RemoteViews {
        // 标题和上下留白 50dp，另留一行余量提示。Android 12 起由桌面按实际可用高度选版。
        val scale = ctx.resources.configuration.fontScale.coerceAtLeast(1f)
        val width = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) ?: 0
        val compact = width > 0 && width < 300 * scale
        val rowHeight = 9f + 31f * scale
        val twoRows = 54f + 16f * scale + 2 * rowHeight
        val threeRows = twoRows + rowHeight
        fun views(limit: Int) = twoDay(ctx, WidgetModels.twoDay(schedule, now, zone, limit), compact)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return RemoteViews(
                mapOf(
                    SizeF(250f, 110f) to views(1),
                    SizeF(250f, twoRows) to views(2),
                    SizeF(250f, threeRows) to views(3),
                ),
            )
        }
        val h = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT) ?: 0
        return views(when {
            h >= threeRows -> 3
            h >= twoRows || h <= 0 -> 2
            else -> 1
        })
    }

    internal fun twoDay(ctx: Context, m: WidgetModels.TwoDay, compact: Boolean = false): RemoteViews {
        val v = RemoteViews(ctx.packageName, R.layout.kb_widget_two_day)
        // 两侧同步调整留白，让同一行始终对齐；有余量提示时给底部留出文字高度。
        fun dp(value: Int) = (value * ctx.resources.displayMetrics.density + 0.5f).toInt()
        val overflow = m.today.total > m.today.rows.size || m.tomorrow.total > m.tomorrow.rows.size
        val side = dp(if (compact) 10 else 14)
        v.setViewPadding(R.id.kb_root, side, dp(if (overflow) 10 else 16), side, dp(8))
        val gap = if (overflow) 0 else dp(2)
        for (ids in TWO_DAY_TODAY_ROWS + TWO_DAY_TOMORROW_ROWS) v.setViewPadding(ids[0], 0, gap, 0, 0)
        v.setTextViewText(R.id.kb_tw_day, m.dayNumber)
        v.setTextViewTextSize(R.id.kb_tw_day, TypedValue.COMPLEX_UNIT_SP, if (compact) 22f else 26f)
        v.setTextViewText(R.id.kb_tw_week, if (compact) m.weekTop + m.weekBottom else m.weekLabel)
        v.setTextViewText(R.id.kb_tw_weekday, m.weekday)
        v.setTextViewText(R.id.kb_tw_status, m.dayStatus)
        v.setViewVisibility(R.id.kb_tw_status, if (m.dayStatus.isEmpty()) View.GONE else View.VISIBLE)
        v.setTextViewText(R.id.kb_tw_m_title, m.tomorrowTitle)
        v.setTextViewText(R.id.kb_tw_m_badge, m.tomorrowBadge)
        v.setViewVisibility(R.id.kb_tw_m_badge, if (m.tomorrowBadge.isEmpty()) View.GONE else View.VISIBLE)
        fillTwoDayColumn(ctx, v, m.today, TWO_DAY_TODAY_ROWS, R.id.kb_tw_t_foot, compact)
        fillTwoDayColumn(ctx, v, m.tomorrow, TWO_DAY_TOMORROW_ROWS, R.id.kb_tw_m_foot, compact)
        onClickOpen(ctx, v)
        return v
    }

    private fun fillTwoDayColumn(
        ctx: Context, v: RemoteViews, col: WidgetModels.TwoDayColumn,
        ids: List<IntArray>, footId: Int, compact: Boolean,
    ) {
        ids.forEachIndexed { i, (row, bar, name, sub, must) ->
            val r = col.rows.getOrNull(i)
            v.setViewVisibility(row, if (r == null) View.GONE else View.VISIBLE)
            if (r == null) return@forEachIndexed
            // 和日程时间轴一致，进行中的课优先用品牌蓝；不得翘课的标签始终保留。
            val barColor = when {
                r.live -> R.color.kb_hue
                r.must -> R.color.kb_negative
                else -> TWO_DAY_TONES[r.tone]
            }
            val nameColor = when {
                r.live -> R.color.kb_hue
                r.must -> R.color.kb_negative_ink
                else -> R.color.kb_text
            }
            v.setInt(bar, "setColorFilter", ctx.getColor(barColor))
            v.setTextViewText(name, r.name)
            v.setTextColor(name, ctx.getColor(nameColor))
            v.setViewVisibility(must, if (r.must) View.VISIBLE else View.GONE)
            v.setTextViewText(sub, r.subtitle(compact))
            v.setContentDescription(sub, r.sub)
        }
        v.setTextViewText(footId, col.foot)
        v.setViewVisibility(footId, if (col.foot.isEmpty()) View.GONE else View.VISIBLE)
    }

    private fun openAppIntent(ctx: Context, openWeek: Boolean): PendingIntent {
        val open = ScheduleNavigation.intent(ctx, openWeek)
        val reqCode = if (openWeek) 2 else 0
        return PendingIntent.getActivity(ctx, reqCode, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun onClickOpen(ctx: Context, v: RemoteViews, openWeek: Boolean = false) {
        v.setOnClickPendingIntent(R.id.kb_root, openAppIntent(ctx, openWeek))
    }

    // ---- 定时刷新（全部小组件共享两条闹钟） ----

    private const val PROGRESS_MINUTES = 5L
    private const val CODE_BOUNDARY = 0
    private const val CODE_PROGRESS = 1

    private fun tickIntent(ctx: Context, code: Int) = PendingIntent.getBroadcast(
        ctx, code,
        Intent(ctx, NextClassWidget::class.java).setAction(ACTION_TICK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun scheduleTicks(ctx: Context, schedule: Schedule, now: LocalDateTime, extra: List<LocalDateTime> = emptyList()) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()

        val base = schedule.nextChangeAfter(now)
        // 新组件关心的时刻（考试开始/结束、日程开始/结束、作业截止）也算作刷新点
        val boundary = (extra.filter { it.isAfter(now) } + base).min()
        val boundaryMs = millis(boundary) + 1_000
        val bpi = tickIntent(ctx, CODE_BOUNDARY)
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, boundaryMs, bpi)
        else am.setWindow(AlarmManager.RTC_WAKEUP, boundaryMs, 60_000, bpi)
        WidgetHealth.expectTick(ctx, boundaryMs)

        val today = schedule.slotsOn(now.toLocalDate())
        val ppi = tickIntent(ctx, CODE_PROGRESS)
        val next = now.plusMinutes(PROGRESS_MINUTES - now.minute % PROGRESS_MINUTES)
        val inSpan = today.isNotEmpty() && !now.isBefore(today.first().startAt) && now.isBefore(today.maxOf { it.endAt })
        if (inSpan && next.isBefore(boundary)) {
            if (exact) am.setExact(AlarmManager.RTC, millis(next) + 1_000, ppi)
            else am.setWindow(AlarmManager.RTC, millis(next) + 1_000, 60_000, ppi)
        } else {
            am.cancel(ppi)
        }
    }

    private fun cancelTicks(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        am.cancel(tickIntent(ctx, CODE_BOUNDARY))
        am.cancel(tickIntent(ctx, CODE_PROGRESS))
        WidgetHealth.expectTick(ctx, 0)
    }

    private fun millis(t: LocalDateTime) = t.toInstant(SCHOOL_ZONE).toEpochMilli()

    private fun hm(t: LocalTime) = "%02d:%02d".format(t.hour, t.minute)

    // ---- 公共数据模型 ----

    data class Row(val time: String, val room: String, val name: String)

    data class Content(
        val empty: Boolean = false,
        val state: String,
        val shortState: String = state,
        val shortBadge: String = "",
        val quiet: Boolean,
        val heroTitle: String,          // 大字：有效教室；若未排地点则自动让给课名
        val heroSubtitle: String,       // 副标题：课名（若未排地点则写“未排地点”）
        val time: String = "",
        val sections: String = "",
        val must: String? = null,
        val dateLine: String = "",
        val sideBig: String = "",
        val sideSmall: String = "",
        val rowsTitle: String = "",
        val rows: List<Row> = emptyList(),
        val restCount: Int = 0,
        val ruler: Ruler.Spec? = null,
    ) {
        companion object {
            fun of(s: Schedule?, now: ZonedDateTime): Content {
                val today = now.toLocalDate()
                val schoolNow = now.schoolTime()
                val schoolDay = schoolNow.toLocalDate()
                if (s == null) return Content(
                    empty = true,
                    state = "上理助手",
                    shortState = "未登录",
                    quiet = true,
                    heroTitle = "还没有课表",
                    heroSubtitle = "打开上理助手登录一次即可显示",
                )
                val week = s.weekOf(schoolDay)
                val dayName = Schedule.DAY_NAMES[today.dayOfWeek.value]
                val dateLine = week?.takeIf { it >= 1 && !s.isAfterTerm(schoolDay) }?.let { "$dayName · 第 $it 周" }
                    ?: "${today.monthValue}月${today.dayOfMonth}日 $dayName"

                val live = s.liveAt(now.toInstant())
                val focus = live ?: s.nextAfter(now.toInstant()) ?: return Content(
                    empty = true,
                    state = "没有课了",
                    shortState = "已结束",
                    quiet = true,
                    dateLine = dateLine,
                    heroTitle = if (s.isAfterTerm(schoolDay)) "本学期已结束" else "后面没有排课",
                    heroSubtitle = "调课或换学期后在 App 内更新",
                )
                val localStart = focus.startInstant.atZone(now.zone)
                val startDate = localStart.toLocalDate()
                val displayDate = if (live != null) today else startDate
                val offset = ChronoUnit.DAYS.between(today, displayDate)
                val start = hm(localStart.toLocalTime())
                val end = hm(focus.endInstant.atZone(now.zone).toLocalTime())
                val whenText = "${whenLabel(today, displayDate)} ${Schedule.DAY_NAMES[displayDate.dayOfWeek.value]}"
                val reason = s.mustReason(focus)
                val rest = s.slotsOn(displayDate, now.zone).filter { it.startInstant.isAfter(focus.startInstant) }

                val validRoom = hasValidRoom(focus.course.room)
                val heroTitle = if (validRoom) focus.course.room else focus.course.name
                val heroSubtitle = if (validRoom) focus.course.name else focus.course.room.ifBlank { "未排地点" }

                return Content(
                    state = when {
                        live != null -> "正在上课 · $end 下课"
                        offset == 0L -> "下一节 · $start 上课"
                        else -> "$whenText · $start 上课"
                    },
                    shortState = when {
                        live != null -> "正在上课"
                        offset == 0L -> "下一节"
                        else -> whenLabel(today, displayDate)
                    },
                    shortBadge = if (live != null) "${end}下课" else start,
                    quiet = live == null && offset > 0,
                    heroTitle = heroTitle,
                    heroSubtitle = heroSubtitle,
                    time = clockRange(focus.startInstant, focus.endInstant, now.zone),
                    sections = focus.course.sectionsText(),
                    must = reason?.let { if (it.isEmpty()) "不得翘课" else "不得翘课 · $it" },
                    dateLine = dateLine,
                    sideBig = if (live != null) "正在上" else start,
                    sideSmall = when {
                        live != null -> "$end 下课"
                        offset == 0L -> "$end 下课"
                        offset <= 2L -> "${whenLabel(today, displayDate)}上课"
                        else -> "${Schedule.DAY_NAMES[displayDate.dayOfWeek.value]}上课"
                    },
                    rowsTitle = when {
                        rest.isEmpty() -> if (offset == 0L) "今天后面没有课了" else ""
                        offset == 0L -> "今天接下来"
                        else -> "${whenLabel(today, displayDate)}还有"
                    },
                    restCount = rest.size,
                    rows = rest.take(3).map { Row(hm(it.startInstant.atZone(now.zone).toLocalTime()), it.course.room.ifBlank { "未排地点" }, it.course.name) },
                    ruler = Ruler.Spec(
                        periods = s.periodList(),
                        slots = s.slotsOn(focus.date),
                        focus = focus,
                        focusMust = reason != null,
                        now = schoolNow.toLocalTime().takeIf { schoolDay == focus.date },
                        schoolDate = focus.date,
                        deviceZone = now.zone,
                    ),
                )
            }

            private fun whenLabel(today: LocalDate, d: LocalDate) = when (ChronoUnit.DAYS.between(today, d)) {
                0L -> "今天"
                1L -> "明天"
                2L -> "后天"
                else -> "${d.monthValue}月${d.dayOfMonth}日"
            }
        }
    }
}
