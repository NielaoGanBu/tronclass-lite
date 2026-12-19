package top.nyqking.kb.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import top.nyqking.kb.Agenda
import top.nyqking.kb.AgendaItem
import top.nyqking.kb.SCHOOL_ZONE
import top.nyqking.kb.Schedule
import top.nyqking.kb.ScheduleStore
import top.nyqking.kb.TimelineRow
import top.nyqking.kb.TimelineRow.Event
import top.nyqking.kb.TodayDay
import top.nyqking.kb.nextExamOutsideDay
import top.nyqking.kb.schoolTime
import top.nyqking.kb.todayTimeline
import top.nyqking.kb.todayWeek

@Composable
fun TodayScreen(
    saved: ScheduleStore.Saved,
    now: ZonedDateTime,
    classroomSummary: @Composable () -> Unit,
    onOpenSlot: (Schedule.Slot) -> Unit,
    onRefresh: () -> Unit,
    agenda: List<AgendaItem> = emptyList(),
    onOpenExams: () -> Unit = {},
    onOpenAgenda: (AgendaItem?) -> Unit = {},
    onToggleDone: (AgendaItem) -> Unit = {},
) {
    val colors = LocalKbColors.current
    val schedule = saved.schedule
    val today = now.toLocalDate()
    val schoolDate = now.schoolTime().toLocalDate()
    val notice = remember(schedule, saved.savedAt, schoolDate) { termNotice(schedule, saved.savedAt, schoolDate) }
    val week = remember(schedule, today, now.zone) { todayWeek(schedule, today, now.zone) }
    var selectedDate by rememberSaveable(today, now.zone) { mutableStateOf(today) }
    val day = week.firstOrNull { it.date == selectedDate } ?: week[today.dayOfWeek.value - 1]
    val rows = remember(day, agenda, now) { todayTimeline(day, agenda, now) }
    val isToday = day.date == today
    val focus = remember(schedule, day, now) {
        if (isToday) schedule.liveAt(now.toInstant()) ?: schedule.nextAfter(now.toInstant())
        else day.slots.firstOrNull()
    }
    val reason = focus?.let(schedule::mustReason)
    val scroll = rememberScrollState()
    var focusBottom by remember { mutableFloatStateOf(Float.MAX_VALUE) }
    var top by remember { mutableFloatStateOf(0f) }
    val showMini by remember { derivedStateOf { scroll.value > 0 && focusBottom <= top } }

    Box(Modifier.fillMaxSize().onGloballyPositioned { top = it.positionInWindow().y }) {
        ElasticOverscrollBox(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 16.dp),
            ) {
                ElasticCard(index = 0, totalCount = 4) {
                    Column {
                        WeekStrip(week, day.date, today) { selectedDate = it }
                        if (!isToday) {
                            Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(day.date.withWeekday(), color = colors.text, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                Text("回今天", color = colors.accent, fontSize = 13.sp,
                                    modifier = Modifier.clip(CircleShape).background(colors.accentSoft)
                                        .bouncyClick(role = Role.Button) { selectedDate = today }
                                        .padding(horizontal = 12.dp, vertical = 8.dp))
                            }
                        }
                        if (schedule.periodSource == Schedule.PeriodSource.UNCONFIRMED) {
                            Text(
                                "作息待确认 · 缺失节次按估算时间显示，提醒和日历也将使用估算时间。",
                                color = colors.mustInk, fontSize = 13.sp, modifier = Modifier.padding(bottom = 12.dp),
                            )
                        }
                        if (notice != null) {
                            TermNoticeCard(text = notice, onClick = onRefresh)
                            Spacer(Modifier.height(12.dp))
                        }
                    }
                }
                ElasticCard(index = 1, totalCount = 4) {
                    if (focus != null) {
                        Box(Modifier.onGloballyPositioned { focusBottom = it.positionInWindow().y + it.size.height }) {
                            FocusCard(focus, reason, now, day, onClick = { onOpenSlot(focus) })
                        }
                    } else if (day.slots.isNotEmpty()) {
                        EmptyDayCard("今天已上完 · 暂无后续课程")
                    }
                }
                // Keep the entire axis in one elastic block so its vertical line stays continuous.
                ElasticCard(index = 2, totalCount = 4) {
                    Column {
                        if (isToday) classroomSummary()
                        TimelineHeading(day, now)
                        if (day.slots.isEmpty()) {
                            val off = schedule.dayInfo(day.date)?.takeIf { it.off && now.offset == SCHOOL_ZONE }
                            val label = if (isToday) "今天" else Schedule.DAY_NAMES[day.date.dayOfWeek.value]
                            EmptyDayCard(
                                if (off != null) "${off.name.ifBlank { "放假" }}，${label}停课，好好休息。"
                                else "${label}没有安排课程。"
                            )
                        }
                        Timeline(rows, now, schedule, onOpenSlot, onOpenExams, onOpenAgenda, onToggleDone)
                    }
                }
                ElasticCard(index = 3, totalCount = 4) {
                    Column {
                        PlannerSummary(schedule, day, agenda, now, onOpenExams, onOpenAgenda)
                        saved.savedAt?.atZone(now.zone)?.let { savedAt ->
                            Text(
                                if (saved.username.isBlank()) "演示课表 · 仅使用本机示例数据"
                                else "课表更新于 ${savedAt.toLocalDate().md()} ${savedAt.toLocalTime().hm()} · 已离线缓存",
                                fontSize = 11.5.sp, color = colors.muted, style = TabNumStyle,
                                modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 18.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
        Box(
            Modifier.fillMaxWidth()
                .background(Brush.verticalGradient(listOf(colors.bg, colors.bg.copy(alpha = 0.85f), Color.Transparent)))
                .height(6.dp),
        )
        AnimatedVisibility(
            visible = showMini && focus != null,
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter).padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            if (focus != null) {
                MiniFloatNextCard(focus, reason, now, day) { onOpenSlot(focus) }
            }
        }
    }
}

@Composable
private fun WeekStrip(week: List<TodayDay>, selectedDate: LocalDate, today: LocalDate, onSelect: (LocalDate) -> Unit) {
    val colors = LocalKbColors.current
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        for (day in week) {
            val active = day.date == selectedDate
            val label = buildString {
                append(day.date.withWeekday())
                if (day.date == today) append("，今天")
                if (day.slots.isNotEmpty()) append("，${day.slots.size} 门课")
                if (day.exams.isNotEmpty()) append("，${day.exams.size} 门考试")
            }
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(13.dp))
                    .background(if (active) colors.accent else Color.Transparent)
                    .bouncyClick(role = Role.Tab) { onSelect(day.date) }
                    .clearAndSetSemantics {
                        contentDescription = label
                        selected = active
                    }
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(Schedule.DAY_NAMES[day.date.dayOfWeek.value].last().toString(), fontSize = 11.sp,
                    lineHeight = 15.sp, color = if (active) colors.onAccent else colors.muted)
                Text(day.date.dayOfMonth.toString(), style = TabNumStyle, fontSize = 18.sp, lineHeight = 24.sp,
                    fontWeight = FontWeight.SemiBold, color = when {
                        active -> colors.onAccent
                        day.date == today -> colors.accent
                        else -> colors.text
                    })
                Row(Modifier.height(5.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    if (day.slots.isNotEmpty()) {
                        Box(Modifier.size(4.dp).background(if (active) colors.onAccent else colors.accent, CircleShape))
                    }
                    if (day.exams.isNotEmpty()) Box(Modifier.size(4.dp).background(colors.must, CircleShape))
                }
            }
        }
    }
}

private class FocusState(slot: Schedule.Slot, day: TodayDay, now: ZonedDateTime) {
    val live = now.toInstant() >= slot.startInstant && now.toInstant() < slot.endInstant
    val start = slot.startInstant.atZone(now.zone)
    val preview = day.date != now.toLocalDate()
    val countdown = !preview && (live || start.toLocalDate() == day.date)
    val minutes = Duration.between(now.toInstant(), if (live) slot.endInstant else slot.startInstant).toMinutes()
    val label = when {
        preview -> "${Schedule.DAY_NAMES[day.date.dayOfWeek.value]}第一节"
        live -> "正在上课"
        countdown -> "下一节"
        day.slots.isEmpty() -> "今天没课"
        else -> "今天已上完"
    }
    val caption = when {
        preview -> "上课时间"
        live -> "距离下课"
        countdown -> "距离上课"
        else -> "${relativeDayLabel(day.date, start.toLocalDate())}第一节"
    }
}

@Composable
private fun FocusCard(
    slot: Schedule.Slot,
    reason: String?,
    now: ZonedDateTime,
    day: TodayDay,
    onClick: () -> Unit,
) {
    val colors = LocalKbColors.current
    val state = FocusState(slot, day, now)
    val course = slot.course
    val room = hasValidRoom(course.room)
    val shape = RoundedCornerShape(17.dp)
    val ink = if (state.countdown) colors.accent else colors.muted
    Column(
        Modifier.fillMaxWidth().clip(shape).background(colors.surface)
            .border(1.dp, if (reason != null) colors.mustBorder else colors.border, shape)
            .bouncyClick(pressedScale = 0.98f, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp).padding(top = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).background(ink, CircleShape))
            Text(state.label, Modifier.padding(start = 6.dp), color = ink, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
            if (reason != null) {
                Text("不得翘课", color = colors.must, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 8.dp).background(colors.mustSoft, CircleShape)
                        .padding(horizontal = 7.dp, vertical = 2.dp))
            }
            Spacer(Modifier.weight(1f))
            Text(state.caption, color = ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            val primary = if (room) course.room else course.name
            Text(
                primary, modifier = Modifier.weight(1f).padding(end = 10.dp), color = colors.text,
                fontSize = if (primary.length <= 8) 31.sp else 22.sp, lineHeight = 35.sp,
                fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (state.countdown) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        if (state.minutes < 1) "<1" else state.minutes.toString(), color = colors.accent,
                        fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight.Bold, style = TabNumStyle,
                    )
                    Text("分钟", Modifier.padding(start = 3.dp, bottom = 5.dp), fontSize = 12.sp, color = colors.accent)
                }
            } else {
                Text(state.start.toLocalTime().hm(), color = colors.accent, fontSize = 29.sp,
                    fontWeight = FontWeight.Bold, style = TabNumStyle)
            }
        }
        val time = clockRange(slot.startInstant, slot.endInstant, now.zone)
        val meta = listOf(course.sectionsText(), shortTeachers(course.teacher)).filter { it.isNotBlank() }
        Text(
            if (room) course.name else course.room.ifBlank { "未排地点" },
            color = colors.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 19.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Text((listOf(time) + meta).joinToString(" · "), color = colors.muted, style = TabNumStyle,
            fontSize = 12.sp, lineHeight = 17.sp)
        if (!reason.isNullOrBlank()) {
            Text(reason, Modifier.padding(top = 4.dp), color = colors.mustInk, fontSize = 12.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(12.dp))
        if (state.live && !state.preview) {
            val elapsed = Duration.between(slot.startInstant, now.toInstant()).toMillis()
            val length = Duration.between(slot.startInstant, slot.endInstant).toMillis().coerceAtLeast(1)
            Box(Modifier.fillMaxWidth().height(3.dp).background(colors.accentSoft)) {
                Box(Modifier.fillMaxWidth((elapsed.toFloat() / length).coerceIn(0f, 1f)).height(3.dp).background(colors.accent))
            }
        }
    }
}

@Composable
private fun MiniFloatNextCard(
    slot: Schedule.Slot,
    reason: String?,
    now: ZonedDateTime,
    day: TodayDay,
    onClick: () -> Unit,
) {
    val colors = LocalKbColors.current
    val state = FocusState(slot, day, now)
    val shape = RoundedCornerShape(14.dp)
    val detail = when {
        state.countdown -> "${state.caption} ${formatDuration(state.minutes)}"
        state.preview -> state.start.toLocalTime().hm()
        else -> "${state.caption} ${state.start.toLocalTime().hm()}"
    }
    Row(
        Modifier.fillMaxWidth().clip(shape).background(colors.surfaceElevated)
            .border(1.dp, if (reason == null) colors.border else colors.mustBorder, shape)
            .bouncyClick(pressedScale = 0.98f, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            val label = if (reason == null) state.label else "不得翘课"
            Text("$label · $detail", color = if (reason == null) colors.accent else colors.must,
                fontSize = 12.sp, style = TabNumStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(slot.course.name, fontSize = 14.sp, color = colors.text, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (hasValidRoom(slot.course.room)) {
            Box(Modifier.fillMaxWidth(0.4f), contentAlignment = Alignment.CenterEnd) {
                Text(slot.course.room, color = colors.text, fontWeight = FontWeight.Bold, fontSize = 18.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun EmptyDayCard(message: String) {
    val colors = LocalKbColors.current
    val shape = RoundedCornerShape(13.dp)
    Text(
        message, color = colors.muted, fontSize = 13.sp,
        modifier = Modifier.fillMaxWidth().background(colors.surface, shape).border(1.dp, colors.border, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    )
}

@Composable
private fun TimelineHeading(day: TodayDay, now: ZonedDateTime) {
    val colors = LocalKbColors.current
    val today = now.toLocalDate() == day.date
    val done = day.slots.count { it.endInstant <= now.toInstant() }
    Row(Modifier.fillMaxWidth().padding(top = 17.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (today) "今日日程" else day.date.withWeekday(), Modifier.weight(1f),
            color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, style = TabNumStyle)
        if (day.slots.isNotEmpty()) {
            Text(if (today) "已完成 $done/${day.slots.size} 门课" else "${day.slots.size} 门课",
                fontSize = 12.sp, color = colors.muted, style = TabNumStyle)
        }
    }
}

@Composable
private fun Timeline(
    rows: List<TimelineRow>,
    now: ZonedDateTime,
    schedule: Schedule,
    onOpenSlot: (Schedule.Slot) -> Unit,
    onOpenExams: () -> Unit,
    onOpenAgenda: (AgendaItem?) -> Unit,
    onToggleDone: (AgendaItem) -> Unit,
) {
    val colors = LocalKbColors.current
    val gutter = with(LocalDensity.current) { 58.sp.toDp() }
    val axis = gutter + 12.dp
    Column(
        Modifier.fillMaxWidth().drawBehind {
            val x = axis.toPx()
            val top = if (rows.firstOrNull() == TimelineRow.Now) 12.dp else 21.dp
            val bottom = if (rows.lastOrNull() == TimelineRow.Now) 12.dp else 26.dp
            if (rows.size > 1) {
                drawLine(colors.tickMinor, Offset(x, top.toPx()), Offset(x, size.height - bottom.toPx()), 1.dp.toPx())
            }
        },
    ) {
        for (row in rows) {
            when (row) {
                TimelineRow.Now -> Row(
                    Modifier.fillMaxWidth().height(24.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(Modifier.width(gutter), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                        Text("现在 ", color = colors.accent, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                        Text(now.toLocalTime().hm(), color = colors.accent, fontSize = 11.sp,
                            fontWeight = FontWeight.Bold, style = TabNumStyle)
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.size(8.dp).background(colors.accent, CircleShape))
                    Spacer(Modifier.weight(1f).height(1.dp).background(colors.accent))
                }
                is TimelineRow.Gap -> Row(
                    Modifier.fillMaxWidth().padding(start = axis + 12.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("空档 ${row.label}  ·  ${clockRange(row.start, row.end, now.zone)}",
                        color = colors.muted, fontSize = 11.5.sp, style = TabNumStyle)
                    Spacer(Modifier.weight(1f).padding(start = 10.dp).height(1.dp).drawBehind {
                        drawLine(colors.tickMinor, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
                    })
                }
                is Event -> TimelineEvent(
                    row, now, schedule, gutter, onOpenSlot, onOpenExams, onOpenAgenda, onToggleDone,
                )
            }
        }
    }
}

@Composable
private fun TimelineEvent(
    event: Event,
    now: ZonedDateTime,
    schedule: Schedule,
    gutter: Dp,
    onOpenSlot: (Schedule.Slot) -> Unit,
    onOpenExams: () -> Unit,
    onOpenAgenda: (AgendaItem?) -> Unit,
    onToggleDone: (AgendaItem) -> Unit,
) {
    val colors = LocalKbColors.current
    val task = (event as? Event.Personal)?.item?.takeIf { it.kind == AgendaItem.Kind.TASK }
    val must = (event as? Event.Class)?.let { schedule.mustReason(it.slot) }
    val instant = now.toInstant()
    val live = instant >= event.start && instant < event.end
    val ended = task?.done ?: (instant >= event.end)
    val alert = event is Event.Exam || must != null || (task != null && !task.done && instant > event.start)
    val title: String
    val details: String
    val click: () -> Unit
    when (event) {
        is Event.Class -> {
            val course = event.slot.course
            title = course.name
            details = listOf(course.room.ifBlank { "未排地点" }, course.sectionsText(), shortTeachers(course.teacher))
                .filter { it.isNotBlank() }.joinToString(" · ")
            click = { onOpenSlot(event.slot) }
        }
        is Event.Exam -> {
            val exam = event.exam
            title = exam.name
            details = listOf("考试", exam.room.ifBlank { "考场待定" }, exam.seat.takeIf { it.isNotBlank() }?.let { "座位 $it" })
                .filterNotNull().joinToString(" · ")
            click = onOpenExams
        }
        is Event.Personal -> {
            val item = event.item
            title = item.title
            val kind = when {
                task == null -> "日程"
                task.done -> "作业已完成"
                instant > event.start -> "作业已逾期"
                else -> "作业截止"
            }
            details = listOf(kind, item.place, item.course).filter { it.isNotBlank() }.joinToString(" · ")
            click = { onOpenAgenda(item) }
        }
    }
    val node = when {
        live -> colors.accent
        alert -> colors.must
        else -> colors.tickMajor
    }
    val shape = RoundedCornerShape(13.dp)
    val border = when {
        ended -> Color.Transparent
        live -> colors.accent.copy(alpha = 0.28f)
        alert -> colors.mustBorder
        else -> colors.border
    }
    val background = when {
        ended -> Color.Transparent
        live -> colors.accentSoft
        else -> colors.surface
    }
    val start = event.start.atZone(now.zone)
    val end = event.end.atZone(now.zone)
    val extendedRange = start.toLocalDate() != end.toLocalDate() || start.offset != end.offset
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.width(gutter).padding(top = 7.dp), horizontalAlignment = Alignment.End) {
            Text(start.toLocalTime().hm(), style = TabNumStyle, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                lineHeight = 18.sp, color = if (live) colors.accent else if (ended) colors.muted else colors.text)
            if (event.end > event.start) {
                Text(end.toLocalTime().hm(), fontSize = 12.sp, lineHeight = 17.sp,
                    color = colors.muted, style = TabNumStyle)
            }
        }
        Box(Modifier.width(24.dp).padding(top = 10.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(15.dp).background(colors.bg, CircleShape), contentAlignment = Alignment.Center) {
                Box(Modifier.size(9.dp).border(2.dp, node, CircleShape)
                    .background(if (live || ended) node else colors.bg, CircleShape))
            }
        }
        Row(
            Modifier.weight(1f).alpha(if (ended) 0.68f else 1f).clip(shape).background(background)
                .border(1.dp, border, shape).bouncyClick(pressedScale = 0.98f, role = Role.Button, onClick = click)
                .padding(start = 12.dp, end = if (task != null) 1.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(vertical = 9.dp)) {
                Text(title, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold,
                    color = if (live) colors.accent else if (ended) colors.muted else colors.text,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(details, fontSize = 12.sp, lineHeight = 18.sp, style = TabNumStyle,
                    color = when {
                        alert && must == null -> colors.mustInk
                        live -> colors.accent
                        else -> colors.muted
                    }, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (extendedRange) {
                    Text(clockRange(event.start, event.end, now.zone), color = colors.muted, style = TabNumStyle, fontSize = 11.sp)
                }
                if (must != null) {
                    Text(if (must.isBlank()) "不得翘课" else "不得翘课 · $must", fontWeight = FontWeight.SemiBold,
                        color = colors.must, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (task != null) {
                Checkbox(
                    checked = task.done, onCheckedChange = { onToggleDone(task) },
                    colors = CheckboxDefaults.colors(checkedColor = colors.accent, uncheckedColor = colors.tickMajor),
                    modifier = Modifier.semantics { contentDescription = "作业完成状态，${task.title}" },
                )
            }
        }
    }
}

@Composable
private fun PlannerSummary(
    schedule: Schedule,
    day: TodayDay,
    agenda: List<AgendaItem>,
    now: ZonedDateTime,
    onOpenExams: () -> Unit,
    onOpenAgenda: (AgendaItem?) -> Unit,
) {
    val colors = LocalKbColors.current
    val exam = nextExamOutsideDay(schedule, day, now)
    val unpublished = schedule.unpublishedExams.size
    val tasks = Agenda.openTasks(agenda, now.toLocalDate().plusDays(7).atTime(LocalTime.MAX))
        .filter { it.date != day.date }
    val shape = RoundedCornerShape(13.dp)
    Column(Modifier.padding(top = 10.dp).fillMaxWidth().background(colors.surface, shape).border(1.dp, colors.border, shape)) {
        if (exam != null || unpublished > 0) {
            val start = exam?.startInstant?.atZone(now.zone)
            Row(
                Modifier.fillMaxWidth().bouncyClick(role = Role.Button, onClick = onOpenExams)
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("考试", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = colors.must)
                Text(
                    if (start != null) "${start.toLocalDate().md()} ${start.toLocalTime().hm()} · ${exam.name}"
                    else "${unpublished} 门待公布时间",
                    modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                    fontSize = 12.sp, color = colors.text, style = TabNumStyle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (start != null && unpublished > 0) {
                    Text("${unpublished} 门待公布", color = colors.muted, fontSize = 11.sp)
                }
                IconChevron(left = false, color = colors.tickMajor)
            }
            Spacer(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(1.dp).background(colors.divider))
        }
        Row(
            Modifier.fillMaxWidth().bouncyClick(role = Role.Button) { onOpenAgenda(null) }.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("个人待办", color = colors.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            val overdue = tasks.count { it.dueAt.atZone(now.zone).toInstant() < now.toInstant() }
            val summary = when {
                overdue > 0 -> "$overdue 项已逾期"
                tasks.isNotEmpty() -> "7 天内 ${tasks.size} 项待交"
                else -> ""
            }
            Text(summary, Modifier.weight(1f).padding(horizontal = 10.dp), color = if (overdue > 0) colors.must else colors.muted,
                fontSize = 12.sp)
            Text("＋ 添加", fontSize = 12.sp, color = colors.accent, fontWeight = FontWeight.SemiBold)
        }
    }
}
