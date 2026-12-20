package top.nyqking.kb.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import top.nyqking.kb.Agenda
import top.nyqking.kb.AgendaItem
import top.nyqking.kb.ClassReminders
import top.nyqking.kb.Schedule

internal fun LocalDate.withWeekday() = "${md()} ${Schedule.DAY_NAMES[dayOfWeek.value]}"

/** “还有 3 天” / “明天” / “今天 14:00” */
internal fun countdownLabel(now: LocalDateTime, at: LocalDateTime): String {
    val days = ChronoUnit.DAYS.between(now.toLocalDate(), at.toLocalDate())
    return when {
        days <= 0L -> "今天 ${at.toLocalTime().hm()}"
        days == 1L -> "明天 ${at.toLocalTime().hm()}"
        days == 2L -> "后天 ${at.toLocalTime().hm()}"
        else -> "还有 $days 天"
    }
}

/** 考试按实际经过的时间倒计时，避免夏令时回拨时把第二个 01:15 当成第一个。 */
internal fun countdownLabel(now: ZonedDateTime, at: ZonedDateTime): String {
    val remaining = Duration.between(now.toInstant(), at.toInstant())
    return when {
        remaining <= Duration.ZERO -> "已开考"
        remaining <= Duration.ofHours(1) -> "还有 ${remaining.minusNanos(1).toMinutes() + 1} 分钟"
        else -> countdownLabel(now.toLocalDateTime(), at.withZoneSameInstant(now.zone).toLocalDateTime())
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun KbSheet(onDismiss: () -> Unit, secure: Boolean = false, content: @Composable () -> Unit) {
    val colors = LocalKbColors.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        properties = androidx.compose.material3.ModalBottomSheetProperties(
            securePolicy = if (secure) androidx.compose.ui.window.SecureFlagPolicy.SecureOn
                else androidx.compose.ui.window.SecureFlagPolicy.Inherit,
        ),
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface,
        contentColor = colors.text,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.border, width = 38.dp, height = 4.dp) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .imePadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 20.dp)
                .animateContentSize(spring(dampingRatio = 0.8f, stiffness = 380f)),
        ) { content() }
    }
}

// ---------------- 考试安排 ----------------

/**
 * 考试安排。区分四种情况，避免“没读到”和“还没排”看起来一样：
 * 1. 上次更新时没读到考试信息 → 说明原因 + 重新读取；
 * 2. 这学期还没排考试 → 说明会在哪里出现 + 上次检查时间；
 * 3. 已排但时间、考场没公布 → 单独一组“待公布”，不显示倒计时；
 * 4. 已公布 → 按时间排，带倒计时。
 */
@Composable
fun ExamsSheet(
    schedule: Schedule,
    now: ZonedDateTime,
    checkedAt: java.time.Instant? = null,
    onRefresh: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val colors = LocalKbColors.current
    val checkedText = checkedAt?.atZone(now.zone)?.let { "${it.toLocalDate().md()} ${it.toLocalTime().hm()}" }
    KbSheet(onDismiss) {
        Text("考试安排", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = colors.text)
        Spacer(Modifier.height(3.dp))
        Text(
            "来自教务系统，跟课表一起更新${checkedText?.let { "（上次更新 $it）" }.orEmpty()}。考试时间按本机时区显示。开启提醒后，考试前一天北京时间 21:00 提醒一次，开考前 1 小时强提醒。",
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = colors.muted,
        )
        Spacer(Modifier.height(14.dp))
        val upcoming = schedule.upcomingExams(now.toInstant())
        val published = upcoming.filter { it.startAt != null }
        val pending = upcoming.filter { it.startAt == null }
        val past = schedule.exams.filter { it !in upcoming }.sortedByDescending { it.startAt }

        when {
            !schedule.examsKnown -> ExamEmptyState(
                title = "上次没读到考试信息",
                body = "可能是教务系统当时出错了。重新更新一次课表试试，课表和标记都不会丢。",
                actionText = onRefresh?.let { "重新读取" },
                onAction = onRefresh,
            )
            schedule.exams.isEmpty() -> ExamEmptyState(
                title = "这学期还没有排考试",
                body = "教务排好考试后，课程会先出现在这里，时间和考场公布后自动显示倒计时并提醒。期末前记得更新一次课表。",
                actionText = onRefresh?.let { "现在更新课表" },
                onAction = onRefresh,
            )
            published.isEmpty() && pending.isNotEmpty() -> ExamEmptyState(
                title = "${pending.size} 门考试已排，时间还没公布",
                body = "教务目前显示“未放开不可查”。公布后更新一次课表就能看到时间、考场和座位号。",
                actionText = onRefresh?.let { "更新课表" },
                onAction = onRefresh,
            )
        }

        if (published.isNotEmpty()) {
            ExamGroupTitle("即将开始 · ${published.size}")
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                published.forEach { e -> ExamRow(e, now, past = false) }
            }
        }
        if (pending.isNotEmpty()) {
            ExamGroupTitle("待公布 · ${pending.size}")
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                pending.forEach { e -> ExamRow(e, now, past = false) }
            }
        }
        if (past.isNotEmpty()) {
            ExamGroupTitle("已结束 · ${past.size}")
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                past.forEach { e -> ExamRow(e, now, past = true) }
            }
        }
    }
}

@Composable
private fun ExamGroupTitle(text: String) {
    val colors = LocalKbColors.current
    Spacer(Modifier.height(14.dp))
    Text(text, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = colors.muted, modifier = Modifier.padding(start = 2.dp, bottom = 8.dp))
}

@Composable
private fun ExamEmptyState(title: String, body: String, actionText: String?, onAction: (() -> Unit)?) {
    val colors = LocalKbColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(colors.surfaceSubtle)
            .border(1.dp, colors.border, RoundedCornerShape(18.dp))
            .padding(horizontal = 16.dp, vertical = 15.dp),
    ) {
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = colors.text)
        Spacer(Modifier.height(4.dp))
        Text(body, fontSize = 12.5.sp, lineHeight = 18.sp, color = colors.muted)
        if (actionText != null && onAction != null) {
            Spacer(Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(colors.accentSoft)
                    .bouncyClick(pressedScale = 0.94f, onClick = onAction)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Text(actionText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = colors.accent)
            }
        }
    }
}

@Composable
private fun ExamRow(e: Schedule.Exam, now: ZonedDateTime, past: Boolean) {
    val colors = LocalKbColors.current
    val start = e.startInstant?.atZone(now.zone)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surfaceSubtle.copy(alpha = if (past) 0.5f else 1f))
            .border(1.dp, colors.border, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(e.name, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = if (past) colors.muted else colors.text)
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (start == null) {
                    "时间、考场还没公布"
                } else {
                    listOfNotNull(
                        "${start.toLocalDate().withWeekday()} " + if (e.end != null) {
                            clockRange(start.toInstant(), checkNotNull(e.endInstant), now.zone)
                        } else start.toLocalTime().hm(),
                        e.room.takeIf { it.isNotBlank() },
                        e.seat.takeIf { it.isNotBlank() }?.let { "座位 $it" },
                    ).joinToString(" · ")
                },
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = colors.muted,
                style = TabNumStyle,
            )
            if (e.title.isNotBlank()) Text(e.title, fontSize = 11.sp, color = colors.muted.copy(alpha = 0.8f))
        }
        if (start != null && !past) {
            Spacer(Modifier.width(8.dp))
            Pill(countdownLabel(now, start), colors.must, colors.mustSoft)
        }
    }
}

@Composable
private fun Pill(text: String, fg: Color, bg: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(text, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = fg, style = TabNumStyle)
    }
}

@Composable
private fun AgendaRow(item: AgendaItem, whenText: String, overdue: Boolean, onClick: () -> Unit, onToggle: (() -> Unit)?) {
    val colors = LocalKbColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surface)
            .border(1.dp, colors.border, RoundedCornerShape(16.dp))
            .bouncyClick(pressedScale = 0.98f, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onToggle != null) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .border(1.6.dp, if (item.done) colors.accent else colors.border, CircleShape)
                    .background(if (item.done) colors.accent else Color.Transparent)
                    .bouncyClick(pressedScale = 0.85f, onClick = onToggle),
                contentAlignment = Alignment.Center,
            ) {
                if (item.done) Text("✓", fontSize = 12.sp, color = colors.onAccent, fontWeight = FontWeight.Bold)
            }
        } else {
            Box(Modifier.size(8.dp).clip(CircleShape).background(colors.accent))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.title,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (item.done) colors.muted else colors.text,
                textDecoration = if (item.done) TextDecoration.LineThrough else null,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOf(item.course, item.place).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { if (item.kind == AgendaItem.Kind.TASK) "作业" else "日程" },
                fontSize = 12.sp,
                color = colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(whenText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (overdue) colors.must else colors.accent, style = TabNumStyle)
    }
}

// ---------------- 日程与作业：列表 + 编辑 ----------------

private val REMIND_TASK = listOf(-1 to "不提醒", 120 to "2 小时", 1440 to "1 天", 2880 to "2 天")
private val REMIND_EVENT = listOf(-1 to "不提醒", 5 to "5 分", 15 to "15 分", 30 to "30 分", 60 to "1 小时")

/**
 * 日程与作业。[editing] 非空时直接打开编辑表单；[prefillCourse] 用于从课程详情里“添加作业”。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgendaSheet(
    schedule: Schedule,
    now: LocalDateTime,
    editing: AgendaItem?,
    prefillCourse: String?,
    onChanged: () -> Unit,
    onShowToast: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext
    val colors = LocalKbColors.current
    var version by remember { mutableIntStateOf(0) }
    val items = remember(version) { Agenda.load(app) }

    var formOpen by remember { mutableStateOf(editing != null || prefillCourse != null) }
    var id by remember { mutableStateOf(editing?.id) }
    var kind by remember { mutableIntStateOf(if (editing?.kind == AgendaItem.Kind.EVENT) 1 else 0) } // 0 作业 1 日程
    var title by remember { mutableStateOf(editing?.title.orEmpty()) }
    var course by remember { mutableStateOf(editing?.course ?: prefillCourse.orEmpty()) }
    var place by remember { mutableStateOf(editing?.place.orEmpty()) }
    var note by remember { mutableStateOf(editing?.note.orEmpty()) }
    var date by remember { mutableStateOf(editing?.date ?: now.toLocalDate().plusDays(if (prefillCourse != null) 7 else 0)) }
    var start by remember { mutableStateOf(editing?.start ?: if (prefillCourse != null) LocalTime.of(23, 59) else LocalTime.of(19, 0)) }
    var end by remember { mutableStateOf(editing?.end ?: LocalTime.of(21, 0)) }
    var weekly by remember { mutableStateOf(editing?.weekly ?: false) }
    var remind by remember { mutableIntStateOf(editing?.remind ?: 1440) }
    var picking by remember { mutableStateOf<String?>(null) }

    fun reset(item: AgendaItem?) {
        id = item?.id
        kind = if (item?.kind == AgendaItem.Kind.EVENT) 1 else 0
        title = item?.title.orEmpty()
        course = item?.course.orEmpty()
        place = item?.place.orEmpty()
        note = item?.note.orEmpty()
        date = item?.date ?: now.toLocalDate()
        start = item?.start ?: if (kind == 0) LocalTime.of(23, 59) else LocalTime.of(19, 0)
        end = item?.end ?: LocalTime.of(21, 0)
        weekly = item?.weekly ?: false
        remind = item?.remind ?: if (kind == 0) 1440 else 15
        formOpen = true
    }

    fun commit(msg: String, block: () -> Unit) {
        runCatching(block)
            .onSuccess {
                version++
                onChanged()
                onShowToast(msg)
            }
            .onFailure { onShowToast("没能保存：${it.message ?: "未知错误"}") }
    }

    KbSheet(onDismiss) {
        Text("日程与作业", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = colors.text)
        Spacer(Modifier.height(3.dp))
        Text("只存在这台手机上。会出现在今天页和周课表下方，并按你设的时间提醒（需开启上课提醒）。", fontSize = 12.sp, lineHeight = 17.sp, color = colors.muted)
        Spacer(Modifier.height(14.dp))

        val upcoming = items.filter { it.kind == AgendaItem.Kind.EVENT && (it.weekly && (it.until == null || !it.until.isBefore(now.toLocalDate())) || !it.date.isBefore(now.toLocalDate())) } +
            items.filter { it.kind == AgendaItem.Kind.TASK && (!it.done || !it.date.isBefore(now.toLocalDate().minusDays(7))) }
        if (upcoming.isEmpty() && !formOpen) {
            Text("还没有添加任何日程或作业。", fontSize = 13.sp, color = colors.muted, modifier = Modifier.padding(vertical = 6.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            upcoming.sortedWith(compareBy({ it.done }, { it.dueAt })).forEach { item ->
                AgendaRow(
                    item = item,
                    whenText = when {
                        item.kind == AgendaItem.Kind.EVENT && item.weekly -> "每${Schedule.DAY_NAMES[item.date.dayOfWeek.value]} ${item.start.hm()}"
                        else -> "${item.date.md()} ${item.start.hm()}"
                    },
                    overdue = item.kind == AgendaItem.Kind.TASK && !item.done && item.dueAt.isBefore(now),
                    onClick = { reset(item) },
                    onToggle = if (item.kind == AgendaItem.Kind.TASK) {
                        { commit(if (item.done) "已标为未完成" else "已完成 ✓") { Agenda.setDone(app, item.id, !item.done) } }
                    } else {
                        null
                    },
                )
            }
        }
        Spacer(Modifier.height(14.dp))

        AnimatedVisibility(visible = !formOpen, enter = fadeIn(), exit = fadeOut() + shrinkVertically()) {
            SheetButton(text = "＋ 添加作业或日程", primary = true, onClick = { reset(null) })
        }

        AnimatedVisibility(
            visible = formOpen,
            enter = fadeIn() + expandVertically(spring(dampingRatio = 0.8f, stiffness = 380f)),
            exit = fadeOut() + shrinkVertically(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(colors.surfaceSubtle)
                    .border(1.dp, colors.border, RoundedCornerShape(18.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                JellySegmentedControl(
                    options = listOf("作业 / DDL", "日程"),
                    selectedIndex = kind,
                    onSelect = {
                        if (it != kind) {
                            kind = it
                            remind = if (it == 0) 1440 else 15
                            if (it == 0 && id == null) start = LocalTime.of(23, 59)
                            if (it == 1 && id == null) start = LocalTime.of(19, 0)
                        }
                    },
                    accentActive = true,
                )
                KbField(title, { title = it.take(30) }, if (kind == 0) "作业名称，如：第 5 章习题" else "日程名称，如：社团例会")
                // 关联课程：横向滑动的课程小标签
                val names = remember(schedule) { schedule.courses.map { it.name }.distinct() }
                if (names.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        (listOf("") + names).forEach { n ->
                            val selected = course == n
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (selected) colors.accent else colors.surface)
                                    .border(1.dp, if (selected) colors.accent else colors.border, RoundedCornerShape(999.dp))
                                    .bouncyClick(pressedScale = 0.95f) { course = n }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            ) {
                                Text(if (n.isEmpty()) "不关联课程" else shortCourseName(n), fontSize = 12.sp, color = if (selected) colors.onAccent else colors.text)
                            }
                        }
                    }
                }
                FormPicker(if (kind == 0) "截止日期" else if (weekly) "从哪天开始" else "日期", date.withWeekday()) { picking = "date" }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) { FormPicker(if (kind == 0) "截止时间" else "开始", start.hm()) { picking = "start" } }
                    if (kind == 1) Box(Modifier.weight(1f)) { FormPicker("结束", end.hm()) { picking = "end" } }
                }
                if (kind == 1) {
                    KbField(place, { place = it.take(20) }, "地点（可不填）")
                    SettingSwitchRow(
                        title = "每周重复",
                        subtitle = "每${Schedule.DAY_NAMES[date.dayOfWeek.value]}同一时间，直到学期结束",
                        checked = weekly,
                        onChange = { weekly = it },
                        accent = colors.accent,
                        track = colors.border,
                    )
                }
                Text("提前提醒", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = colors.text)
                val opts = if (kind == 0) REMIND_TASK else REMIND_EVENT
                JellySegmentedControl(
                    options = opts.map { it.second },
                    selectedIndex = opts.indexOfFirst { it.first == remind }.coerceAtLeast(0),
                    onSelect = { remind = opts[it].first },
                    accentActive = true,
                )
                KbField(note, { note = it.take(80) }, "备注（可不填）")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (id != null) {
                        Box(Modifier.weight(1f)) {
                            SheetButton("删除", primary = false) {
                                val target = id!!
                                commit("已删除") { Agenda.delete(app, target); formOpen = false }
                            }
                        }
                    } else {
                        Box(Modifier.weight(1f)) { SheetButton("取消", primary = false) { formOpen = false } }
                    }
                    Box(Modifier.weight(1f)) {
                        SheetButton("保存", primary = true) {
                            when {
                                title.isBlank() -> onShowToast("写个名称吧")
                                kind == 1 && !end.isAfter(start) -> onShowToast("结束时间要晚于开始时间")
                                else -> commit("已保存") {
                                    val old = items.firstOrNull { it.id == id }
                                    Agenda.upsert(
                                        app,
                                        AgendaItem(
                                            id = id ?: java.util.UUID.randomUUID().toString(),
                                            kind = if (kind == 0) AgendaItem.Kind.TASK else AgendaItem.Kind.EVENT,
                                            title = title.trim(),
                                            note = note.trim(),
                                            course = course,
                                            place = if (kind == 1) place.trim() else "",
                                            date = date,
                                            start = start,
                                            end = if (kind == 1) end else null,
                                            weekly = kind == 1 && weekly,
                                            until = if (kind == 1 && weekly) schedule.dateOf(schedule.maxWeek, 7) else null,
                                            done = old?.done ?: false,
                                            remind = remind,
                                        ),
                                    )
                                    formOpen = false
                                }
                            }
                        }
                    }
                }
                if (remind >= 0 && !ClassReminders.readSettings(app).enabled) {
                    Text("提示：上课提醒总开关还没开，开了才会按时提醒。", fontSize = 11.5.sp, color = colors.must)
                }
            }
        }
    }

    when (picking) {
        "date" -> KbDatePicker(date, onPick = { date = it; picking = null }, onDismiss = { picking = null })
        "start" -> KbTimePicker(start, onPick = { start = it; picking = null }, onDismiss = { picking = null })
        "end" -> KbTimePicker(end, onPick = { end = it; picking = null }, onDismiss = { picking = null })
    }
}

@Composable
internal fun KbField(value: String, onChange: (String) -> Unit, placeholder: String) {
    val colors = LocalKbColors.current
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        placeholder = { Text(placeholder, fontSize = 13.sp) },
        textStyle = TextStyle(fontSize = 14.sp, color = colors.text),
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = colors.accent,
            unfocusedBorderColor = colors.border,
            focusedContainerColor = colors.surface,
            unfocusedContainerColor = colors.surface,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun FormPicker(label: String, value: String, onClick: () -> Unit) {
    val colors = LocalKbColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surface)
            .border(1.dp, colors.border, RoundedCornerShape(12.dp))
            .bouncyClick(pressedScale = 0.98f, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 12.5.sp, color = colors.muted)
        Spacer(Modifier.width(8.dp))
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.text, modifier = Modifier.weight(1f), style = TabNumStyle, maxLines = 1)
        Text("›", fontSize = 17.sp, color = colors.muted)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun KbDatePicker(initial: LocalDate, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit, minDate: LocalDate? = null) {
    val colors = LocalKbColors.current
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initial.toEpochDay() * 86_400_000L,
        selectableDates = object : androidx.compose.material3.SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long): Boolean =
                minDate == null || utcTimeMillis / 86_400_000L >= minDate.toEpochDay()
        },
    )
    val pickerColors = DatePickerDefaults.colors(
        containerColor = colors.surface,
        selectedDayContainerColor = colors.accent,
        selectedDayContentColor = colors.onAccent,
        todayDateBorderColor = colors.accent,
        todayContentColor = colors.accent,
        selectedYearContainerColor = colors.accent,
        selectedYearContentColor = colors.onAccent,
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { onPick(LocalDate.ofEpochDay(Math.floorDiv(it, 86_400_000L))) } ?: onDismiss()
            }) { Text("确定", color = colors.accent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = colors.muted) } },
        colors = pickerColors,
    ) {
        DatePicker(state = state, showModeToggle = false, colors = pickerColors)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun KbTimePicker(initial: LocalTime, onPick: (LocalTime) -> Unit, onDismiss: () -> Unit) {
    val colors = LocalKbColors.current
    val state = rememberTimePickerState(initialHour = initial.hour, initialMinute = initial.minute, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        confirmButton = { TextButton(onClick = { onPick(LocalTime.of(state.hour, state.minute)) }) { Text("确定", color = colors.accent) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = colors.muted) } },
        text = {
            TimePicker(
                state = state,
                colors = TimePickerDefaults.colors(
                    clockDialColor = colors.surfaceSubtle,
                    selectorColor = colors.accent,
                    timeSelectorSelectedContainerColor = colors.accentSoft,
                    timeSelectorSelectedContentColor = colors.accent,
                ),
            )
        },
    )
}
