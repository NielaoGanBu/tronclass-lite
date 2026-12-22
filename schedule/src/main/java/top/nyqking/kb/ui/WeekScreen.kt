package top.nyqking.kb.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import top.nyqking.kb.CourseDraft
import top.nyqking.kb.CourseEditor
import top.nyqking.kb.CourseSlot
import top.nyqking.kb.Schedule

private val SHORT_DAYS = listOf("", "一", "二", "三", "四", "五", "六", "日")

private data class SessionSegment(
    val title: String,
    val startHint: String,
    val periods: List<Pair<Int, Schedule.Period>>,
)

private data class PlacedTile(
    val course: Schedule.Course,
    val lane: Int,
    val laneCount: Int,
)

/** 网格里的“草稿虚线块”：长按拖选的范围，或者正在编辑的课要落的位置 */
private data class GhostSlot(
    val slot: CourseSlot,
    val label: String,
    val time: String,
    val active: Boolean,
    val bad: Boolean,
    val faint: Boolean,
)

private fun buildGhosts(schedule: Schedule, week: Int, selection: CourseSlot?, draft: CourseDraft?): List<GhostSlot> {
    fun time(s: CourseSlot) = "${schedule.period(s.start).start.hm()}–${schedule.period(s.end).end.hm()}"
    if (selection != null) {
        return listOf(
            GhostSlot(
                slot = selection,
                label = CourseEditor.sectionLabel(selection),
                time = time(selection),
                active = true,
                bad = !CourseEditor.isFree(schedule, selection, setOf(week), draft?.groupId),
                faint = false,
            ),
        )
    }
    if (draft == null) return emptyList()
    val thisWeek = week in draft.weeks
    return draft.slots.mapIndexed { i, s ->
        GhostSlot(
            slot = s,
            label = draft.name.trim().ifEmpty { "新课程" },
            time = if (thisWeek) time(s) else "本周不上",
            active = i == draft.activeIndex,
            bad = thisWeek && !CourseEditor.isFree(schedule, s, setOf(week), draft.groupId),
            faint = !thisWeek,
        )
    }
}

internal fun visibleWeekDays(view: Schedule.WeekView, showAll: Boolean = false): List<Int> =
    (1..7).filter { day -> showAll || day <= 5 || view.items.any { it.column == day && !it.cancelled } }

internal fun Schedule.WeekItem.isNextLesson(next: Schedule.Slot?): Boolean =
    !cancelled && next != null && column == next.date.dayOfWeek.value && week == next.week && course == next.originalCourse

@Composable
fun WeekScreen(
    schedule: Schedule,
    week: Int,
    now: LocalDateTime,
    onChangeWeek: (Int) -> Unit,
    onOpenCourse: (Schedule.Course, Int) -> Unit,
    agenda: List<top.nyqking.kb.AgendaItem> = emptyList(),
    draft: CourseDraft? = null,
    onAddAt: (CourseSlot) -> Unit = {},
    onQuickAdd: () -> Unit = {},
    obscuredFromY: Float? = null,
    freshGroup: String? = null,
    weekRange: IntRange = 1..schedule.maxWeek,
    addLabel: String = "手动加课",
) {
    val colors = LocalKbColors.current
    val density = LocalDensity.current
    // 长按拖选中的范围（松手后交给 onAddAt）
    var selection by remember { mutableStateOf<CourseSlot?>(null) }
    // 正在编辑的虚线块在屏幕上的上下边，以及课表滚动区的顶边（都是窗口坐标）
    var ghostBounds by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    var viewportTop by remember { mutableFloatStateOf(0f) }
    val today = now.toLocalDate()
    val currentWeek = schedule.weekOf(today)
    val currentTermWeek = currentWeek?.takeIf { it in 1..schedule.maxWeek }
    val view = remember(schedule, week) { schedule.weekView(week) }
    var showWeekend by remember(week) { mutableStateOf(false) }
    val compactDays = remember(view) { visibleWeekDays(view) }
    val days = if (showWeekend || draft != null) (1..7).toList() else compactDays
    val firstDate = schedule.dateOf(week, 1)
    val weekCourses = remember(view, days) { view.displayCourses.filter { it.day in days } }
    val todayColumn = now.dayOfWeek.value.takeIf { it in days && currentWeek == week }

    // 按午休 / 晚饭自动把全天拆成独立呼吸的「上午 / 下午 / 晚间」三张悬浮玻璃卡片
    val sessions = remember(schedule, weekCourses) {
        buildSessions(schedule.periodList(), weekCourses)
    }

    val weekTag = when {
        currentWeek != null && week == currentWeek -> "本周"
        currentWeek != null && week == currentWeek + 1 -> "下周"
        currentWeek != null && week == currentWeek - 1 -> "上周"
        else -> null
    }

    // 精简副标题：日期数字已在星期条里呈现，避免重复堆叠
    val subtitle = buildString {
        if (firstDate != null) append("${firstDate.monthValue}月 · ")
        append("${view.items.count { !it.cancelled }} 节课")
    }

    val absent = remember(schedule, week) {
        val present = view.items.mapTo(mutableSetOf()) { it.course.groupKey.ifBlank { it.course.name } }
        schedule.courses.filter { week !in it.weeks && it.groupKey.ifBlank { it.name } !in present }
            .distinctBy { it.groupKey.ifBlank { it.name } }
    }

    // 本周放假 / 调休补课的说明
    val holidayNote = remember(schedule, view) {
        val parts = mutableListOf<String>()
        view.offDays.entries.groupBy { it.value }.forEach { (name, entries) ->
            val ds = entries.mapNotNull { schedule.dateOf(week, it.key) }.sorted()
            if (ds.isNotEmpty()) {
                val range = if (ds.size == 1) ds.first().md() else "${ds.first().md()}–${ds.last().dayOfMonth}日"
                parts += "$range $name 停课"
            }
        }
        view.makeupDays.forEach { (col, src) ->
            val d = schedule.dateOf(week, col) ?: return@forEach
            parts += "${d.md()}（${Schedule.DAY_NAMES[col]}）补 ${src.md()}（${Schedule.DAY_NAMES[src.dayOfWeek.value]}）的课"
        }
        parts.joinToString("；")
    }

    // 本周的考试、自己的日程和作业截止
    val plannerNote = remember(schedule, week, agenda) {
        val from = firstDate ?: return@remember ""
        val to = from.plusDays(6)
        val exams = schedule.exams.filter { e -> e.date != null && !e.date.isBefore(from) && !e.date.isAfter(to) }
            .map { "${shortCourseName(it.name)} ${it.date!!.md()}${it.start?.let { t -> " ${t.hm()}" }.orEmpty()}" }
        val mine = top.nyqking.kb.Agenda.inRange(agenda, from, to).map { (d, it) ->
            (if (it.kind == top.nyqking.kb.AgendaItem.Kind.TASK) "交「${it.title}」" else it.title) + " ${Schedule.DAY_NAMES[d.dayOfWeek.value]} ${it.start.hm()}"
        }
        listOfNotNull(
            exams.takeIf { it.isNotEmpty() }?.joinToString("、", prefix = "本周考试（北京时间）："),
            mine.takeIf { it.isNotEmpty() }?.joinToString("、", prefix = "我的日程（本地时间）："),
        ).joinToString("\n")
    }

    val hasNotes = absent.isNotEmpty() || schedule.extra.isNotEmpty() || holidayNote.isNotEmpty() || plannerNote.isNotEmpty()
    val totalBlocks = sessions.size + (if (hasNotes) 1 else 0)
    val verticalScroll = rememberScrollState()
    val sharedHScroll = rememberScrollState()

    // 加课面板挡住了虚线块时，把课表往上滚，让正在加的课露在面板上方
    // 但最多滚到虚线块顶边贴着滚动区顶部为止：键盘弹起时面板很高，不夹住的话虚线块会被滚到星期条后面
    LaunchedEffect(ghostBounds, obscuredFromY, draft != null) {
        if (draft == null) {
            ghostBounds = null
            return@LaunchedEffect
        }
        val (ghostTop, ghostBottom) = ghostBounds ?: return@LaunchedEffect
        val panelTop = obscuredFromY ?: return@LaunchedEffect
        val margin = with(density) { 16.dp.toPx() }
        val wanted = ghostBottom + margin - panelTop
        val room = ghostTop - viewportTop - margin
        val delta = minOf(wanted, room)
        if (delta > 1f) verticalScroll.animateScrollBy(delta, spring(dampingRatio = 0.86f, stiffness = 300f))
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
        ) {
            Spacer(Modifier.height(8.dp))

            // 加课和翻周放在固定栏内，避免悬浮按钮遮住周五的晚课和空白选课区域。
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "第 $week 周",
                    fontSize = 22.sp, lineHeight = 29.sp, fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp, maxLines = 1, color = colors.text, style = TabNumStyle,
                    modifier = Modifier.weight(1f),
                )
                CirclePagerButton(
                    left = true, enabled = week > weekRange.first,
                    onClick = { onChangeWeek((week - 1).coerceAtLeast(weekRange.first)) },
                )
                CirclePagerButton(
                    left = false, enabled = week < weekRange.last,
                    onClick = { onChangeWeek((week + 1).coerceAtMost(weekRange.last)) },
                )
                if (draft == null) {
                    Box(
                        Modifier.size(42.dp).clip(CircleShape).background(colors.accent)
                            .bouncyClick(pressedScale = 0.94f, role = Role.Button, onClick = onQuickAdd)
                            .semantics { contentDescription = addLabel },
                        contentAlignment = Alignment.Center,
                    ) {
                        Canvas(Modifier.size(17.dp)) {
                            val w = 2.dp.toPx()
                            drawLine(colors.onAccent, Offset(center.x, 0f), Offset(center.x, size.height), w, StrokeCap.Round)
                            drawLine(colors.onAccent, Offset(0f, center.y), Offset(size.width, center.y), w, StrokeCap.Round)
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    listOfNotNull(weekTag, subtitle).joinToString(" · "),
                    fontSize = 13.sp, color = colors.muted, style = TabNumStyle,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                if (currentTermWeek != null && week != currentTermWeek) {
                    Text(
                        "回本周", color = colors.accent, fontSize = 13.sp,
                        modifier = Modifier.bouncyClick(role = Role.Button) { onChangeWeek(currentTermWeek) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                }
                if (compactDays.size < 7 && draft == null) {
                    Text(
                        text = if (showWeekend) "隐藏空列" else "展开周末",
                        modifier = Modifier.bouncyClick(role = Role.Button) { showWeekend = !showWeekend }
                            .padding(start = 10.dp, top = 8.dp, bottom = 8.dp),
                        fontSize = 13.sp, color = colors.accent,
                    )
                }
            }
            Spacer(Modifier.height(4.dp))

            // 用 BoxWithConstraints 统一计算列宽：固定星期日期条 + 下方弹性滚动三时段玻璃卡
            BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val railWidthDp = 24f
                val maxLanes = remember(weekCourses) {
                    weekCourses.groupBy { it.day }.values
                        .flatMap(::layoutDayLanes)
                        .maxOfOrNull { it.laneCount } ?: 1
                }
                val minColW = maxOf(54f, maxLanes * 48f)
                val availPerDay = (maxWidth.value - railWidthDp) / days.size
                val needsHScroll = availPerDay < minColW
                val colWidthDp = if (needsHScroll) minColW else availPerDay
                val totalW = railWidthDp + colWidthDp * days.size

                Column(modifier = Modifier.fillMaxSize()) {
                    // 固定置顶星期条（滚到晚课时依然清晰对应周一..周五，不与状态栏重叠）
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (needsHScroll) Modifier.horizontalScroll(sharedHScroll) else Modifier),
                    ) {
                        DayHeaderStrip(
                            schedule = schedule,
                            week = week,
                            view = view,
                            days = days,
                            todayColumn = todayColumn,
                            railWidthDp = railWidthDp,
                            colWidthDp = colWidthDp,
                            totalWidthDp = totalW,
                        )
                    }

                    Spacer(Modifier.height(8.dp))

                    // 上午 / 下午 / 晚间三张独立玻璃卡片：级联惯性弹性滚动
                    ElasticOverscrollBox(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .onGloballyPositioned { viewportTop = it.boundsInWindow().top },
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(verticalScroll),
                        ) {
                            AnimatedContent(
                                targetState = week,
                                transitionSpec = {
                                    val forward = targetState > initialState
                                    (slideInHorizontally(spring(dampingRatio = 0.78f, stiffness = 400f)) { if (forward) it / 5 else -it / 5 } +
                                        fadeIn(tween(190))) togetherWith
                                        (slideOutHorizontally(tween(160)) { if (forward) -it / 6 else it / 6 } + fadeOut(tween(140)))
                                },
                                label = "weekBodyFlip",
                            ) { shownWeek ->
                                val shownTodayCol = now.dayOfWeek.value.takeIf { it in days && currentWeek == shownWeek }
                                val shownView = remember(schedule, shownWeek) { schedule.weekView(shownWeek) }
                                // 正在编辑的自定义课先从网格里拿掉，由虚线块表示它的新位置
                                val editingGroup = draft?.groupId
                                val shownCourses = remember(shownView, editingGroup, days) {
                                    shownView.displayCourses.filter { it.day in days && !(editingGroup != null && it.isCustom && it.groupKey == editingGroup) }
                                }
                                val ghosts = remember(schedule, shownWeek, selection, draft) {
                                    buildGhosts(schedule, shownWeek, selection, draft)
                                }
                                val shownSessions = remember(schedule, shownCourses, ghosts) {
                                    // 虚线块也参与切分，这样往晚上加课时“晚间”卡片会出现
                                    val pseudo = ghosts.map { g ->
                                        Schedule.Course(name = "", room = "", teacher = "", day = g.slot.day, startSection = g.slot.start, endSection = g.slot.end, weeks = emptySet())
                                    }
                                    buildSessions(schedule.periodList(), shownCourses + pseudo)
                                }
                                val nextTodayCourse = remember(schedule, shownWeek, now) {
                                    schedule.nextAfter(now)?.takeIf { currentWeek == shownWeek && it.date == today }
                                }

                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    shownSessions.forEachIndexed { sIdx, segment ->
                                        ElasticCard(index = sIdx, totalCount = totalBlocks.coerceAtLeast(1)) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .then(if (needsHScroll) Modifier.horizontalScroll(sharedHScroll) else Modifier),
                                            ) {
                                                SessionGridCard(
                                                    segment = segment,
                                                    schedule = schedule,
                                                    week = shownWeek,
                                                    view = shownView,
                                                    weekCourses = shownCourses,
                                                    days = days,
                                                    todayColumn = shownTodayCol,
                                                    nextTodayCourse = nextTodayCourse,
                                                    now = now,
                                                    railWidthDp = railWidthDp,
                                                    colWidthDp = colWidthDp,
                                                    totalWidthDp = totalW,
                                                    onOpenCourse = onOpenCourse,
                                                    ghosts = ghosts,
                                                    freshGroup = freshGroup,
                                                    onTapCell = { d, s ->
                                                        val pair = CourseEditor.pairFor(schedule, s)
                                                        onAddAt(CourseSlot(d, pair.first, pair.last))
                                                    },
                                                    onSelect = { selection = it },
                                                    onSelectEnd = { slot ->
                                                        selection = null
                                                        onAddAt(slot)
                                                    },
                                                    onActiveGhostBounds = { ghostBounds = it },
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            if (hasNotes) {
                                Spacer(Modifier.height(10.dp))
                                ElasticCard(index = (totalBlocks - 1).coerceAtLeast(0), totalCount = totalBlocks.coerceAtLeast(1)) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(colors.surface.copy(alpha = 0.78f))
                                            .border(1.dp, colors.border, RoundedCornerShape(14.dp))
                                            .padding(horizontal = 13.dp, vertical = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        if (holidayNote.isNotEmpty()) {
                                            Text(
                                                text = holidayNote,
                                                fontSize = 11.5.sp,
                                                lineHeight = 16.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = colors.must,
                                            )
                                        }
                                        if (plannerNote.isNotEmpty()) {
                                            Text(
                                                text = plannerNote,
                                                fontSize = 11.5.sp,
                                                lineHeight = 16.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = colors.accent,
                                            )
                                        }
                                        if (absent.isNotEmpty()) {
                                            val text = absent.joinToString(" · ") { c ->
                                                val w = formatWeeksText(c.weeksText)
                                                val short = shortCourseName(c.name)
                                                if (w.isNotBlank()) "$short（$w）" else short
                                            }
                                            Text(
                                                text = "本周不上：$text",
                                                fontSize = 11.5.sp,
                                                lineHeight = 16.5.sp,
                                                color = colors.muted,
                                            )
                                        }
                                        if (schedule.extra.isNotEmpty()) {
                                            Text(
                                                text = "无固定时间：${schedule.extra.joinToString(" · ")}",
                                                fontSize = 11.5.sp,
                                                lineHeight = 16.5.sp,
                                                color = colors.muted,
                                            )
                                        }
                                    }
                                }
                            }

                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = "点空白处加课 · 长按后上下拖动可以选多节",
                                fontSize = 11.5.sp,
                                color = colors.muted.copy(alpha = 0.8f),
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Center,
                            )
                            // 加课面板打开时多留出空间，才能把下面的节次滚到面板上方
                            Spacer(Modifier.height(if (draft != null) 370.dp else 16.dp))
                        }
                    }
                }
            }
        }

    }
}

@Composable
private fun CirclePagerButton(left: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = LocalKbColors.current
    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(CircleShape)
            .background(colors.surface)
            .border(1.dp, colors.border, CircleShape)
            .alpha(if (enabled) 1f else 0.34f)
            .bouncyClick(enabled = enabled, role = Role.Button, pressedScale = 0.94f, onClick = onClick)
            .semantics { contentDescription = if (left) "上一周" else "下一周" },
        contentAlignment = Alignment.Center,
    ) {
        IconChevron(left = left, color = colors.text, size = 14.dp)
    }
}

@Composable
private fun DayHeaderStrip(
    schedule: Schedule,
    week: Int,
    view: Schedule.WeekView,
    days: List<Int>,
    todayColumn: Int?,
    railWidthDp: Float,
    colWidthDp: Float,
    totalWidthDp: Float,
) {
    val colors = LocalKbColors.current
    Row(
        modifier = Modifier
            .width(totalWidthDp.dp)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.width(railWidthDp.dp))
        for (d in days) {
            val date = schedule.dateOf(week, d)
            val isToday = d == todayColumn
            Column(
                modifier = Modifier.width(colWidthDp.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = if (date == null) Schedule.DAY_NAMES[d] else SHORT_DAYS[d],
                    fontSize = 11.sp,
                    fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium,
                    color = if (isToday) colors.accent else colors.muted,
                )
                if (date != null) Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(if (isToday) colors.accent else Color.Transparent),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = date.dayOfMonth.toString(),
                        fontSize = 13.sp,
                        fontWeight = if (isToday) FontWeight.Bold else FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        color = if (isToday) colors.onAccent else colors.text,
                        style = TabNumStyle,
                    )
                }
                if (view.offDays.isNotEmpty() || view.makeupDays.isNotEmpty()) {
                    val off = view.offDays.containsKey(d)
                    val makeup = view.makeupDays[d]
                    Text(
                        text = when {
                            off -> "休"
                            makeup != null -> "补${SHORT_DAYS[makeup.dayOfWeek.value]}"
                            else -> " "
                        },
                        fontSize = 9.5.sp,
                        lineHeight = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (off) colors.must else colors.accent,
                    )
                }
            }
        }
    }
}

@Composable
private fun SessionGridCard(
    segment: SessionSegment,
    schedule: Schedule,
    week: Int,
    view: Schedule.WeekView,
    weekCourses: List<Schedule.Course>,
    days: List<Int>,
    todayColumn: Int?,
    nextTodayCourse: Schedule.Slot?,
    now: LocalDateTime,
    railWidthDp: Float,
    colWidthDp: Float,
    totalWidthDp: Float,
    onOpenCourse: (Schedule.Course, Int) -> Unit,
    ghosts: List<GhostSlot> = emptyList(),
    freshGroup: String? = null,
    onTapCell: (day: Int, section: Int) -> Unit = { _, _ -> },
    onSelect: (CourseSlot?) -> Unit = {},
    onSelectEnd: (CourseSlot) -> Unit = {},
    onActiveGhostBounds: (Pair<Float, Float>) -> Unit = {},
) {
    val colors = LocalKbColors.current
    val haptic = LocalHapticFeedback.current
    val periodNums = segment.periods.map { it.first }
    val minSec = periodNums.first()
    val maxSec = periodNums.last()
    val rowHeightDp = 46f
    val topBarHeightDp = 24f
    val gridH = segment.periods.size * rowHeightDp
    val cardShape = RoundedCornerShape(18.dp)

    val rowIndexOf = remember(segment) {
        segment.periods.mapIndexed { idx, (num, _) -> num to idx }.toMap()
    }

    // 只筛选落在这个时段内的课程
    val segCourses = remember(weekCourses, minSec, maxSec) {
        weekCourses.filter { it.startSection <= maxSec && it.endSection >= minSec }
    }
    val tiles = remember(segCourses) {
        segCourses.groupBy { it.day }.values.flatMap(::layoutDayLanes)
    }

    val nowYInGridDp = remember(segment, todayColumn, now) {
        if (todayColumn == null) null else yInSegment(segment.periods, rowHeightDp, now.toLocalTime())
    }

    Column(
        modifier = Modifier
            .width(totalWidthDp.dp)
            .clip(cardShape)
            .background(colors.surface)
            .border(1.dp, colors.border, cardShape),
    ) {
        // 极轻盈时段微标头（如：上午 · 08:00），替代密密麻麻的 13 个时间标签
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(topBarHeightDp.dp)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = segment.title,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.muted,
                )
                Text(
                    text = segment.startHint,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = colors.muted.copy(alpha = 0.72f),
                    style = TabNumStyle,
                )
            }
            if (segCourses.isEmpty()) {
                Text(
                    text = "无课",
                    fontSize = 10.sp,
                    color = colors.muted.copy(alpha = 0.55f),
                )
            }
        }

        // 空白格子：点一下按这一大节加课；长按后上下拖动选多节（不能从已有课程上开始）
        val currentTiles by rememberUpdatedState(tiles)
        val cellAt: androidx.compose.ui.unit.Density.(Offset) -> Pair<Int, Int>? = { off ->
            val railPx = railWidthDp.dp.toPx()
            val colPx = colWidthDp.dp.toPx()
            val rowPx = rowHeightDp.dp.toPx()
            val day = if (off.x < railPx) null else days.getOrNull(((off.x - railPx) / colPx).toInt())
            val idx = (off.y / rowPx).toInt()
            if (day != null && idx in segment.periods.indices) day to segment.periods[idx].first else null
        }
        val isOccupied: (Int, Int) -> Boolean = { d, s ->
            currentTiles.any { it.course.day == d && s in it.course.startSection..it.course.endSection }
        }

        // 时段内容网格（无厚重表格边框，仅极淡呼吸引导线 + 今日列轻底色）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(gridH.dp)
                .pointerInput(segment, days, colWidthDp) {
                    detectTapGestures(onTap = { off ->
                        cellAt(off)?.let { (d, s) -> if (!isOccupied(d, s)) onTapCell(d, s) }
                    })
                }
                .pointerInput(segment, days, colWidthDp) {
                    var anchor: Pair<Int, Int>? = null
                    var current: CourseSlot? = null
                    detectDragGesturesAfterLongPress(
                        onDragStart = { off ->
                            val cell = cellAt(off)
                            if (cell != null && !isOccupied(cell.first, cell.second)) {
                                anchor = cell
                                current = CourseSlot(cell.first, cell.second, cell.second)
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onSelect(current)
                            }
                        },
                        onDrag = { change, _ ->
                            val a = anchor ?: return@detectDragGesturesAfterLongPress
                            change.consume()
                            val rowPx = rowHeightDp.dp.toPx()
                            val idx = (change.position.y / rowPx).toInt().coerceIn(0, segment.periods.lastIndex)
                            val s = segment.periods[idx].first
                            val next = CourseSlot(a.first, minOf(a.second, s), maxOf(a.second, s))
                            if (next != current) {
                                current = next
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(next)
                            }
                        },
                        onDragEnd = {
                            current?.let(onSelectEnd)
                            anchor = null
                            current = null
                        },
                        onDragCancel = {
                            if (anchor != null) onSelect(null)
                            anchor = null
                            current = null
                        },
                    )
                },
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val railPx = railWidthDp.dp.toPx()
                val colPx = colWidthDp.dp.toPx()
                val rowPx = rowHeightDp.dp.toPx()

                // 今日列柔和底带
                if (todayColumn != null) {
                    val left = railPx + days.indexOf(todayColumn) * colPx
                    drawRect(
                        color = colors.accentSoft.copy(alpha = if (colors.dark) 0.34f else 0.42f),
                        topLeft = Offset(left, 0f),
                        size = Size(colPx, size.height),
                    )
                }

                // 顶部极淡分隔线
                val hairline = colors.divider.copy(alpha = if (colors.dark) 0.55f else 0.75f)
                drawLine(hairline, Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = 0.6.dp.toPx())

                // 仅保留极轻盈水平节次导引线（去掉密密麻麻的竖线格子，视野瞬间清爽！）
                val softLine = colors.divider.copy(alpha = if (colors.dark) 0.35f else 0.5f)
                for (i in 1 until segment.periods.size) {
                    val y = i * rowPx
                    drawLine(softLine, Offset(railPx, y), Offset(size.width, y), strokeWidth = 0.5.dp.toPx())
                }
            }

            // 左侧极窄节次号（仅显示简洁数字 1..5 / 6..10 / 11..13）
            segment.periods.forEachIndexed { idx, (num, _) ->
                Box(
                    modifier = Modifier
                        .offset(x = 0.dp, y = (idx * rowHeightDp).dp)
                        .width(railWidthDp.dp)
                        .height(rowHeightDp.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = num.toString(),
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Medium,
                        color = colors.muted.copy(alpha = 0.65f),
                        style = TabNumStyle,
                    )
                }
            }

            // 课程浮块
            for (tile in tiles) {
                val course = tile.course
                val startIdx = rowIndexOf[course.startSection.coerceIn(minSec, maxSec)] ?: continue
                val endIdx = rowIndexOf[course.endSection.coerceIn(minSec, maxSec)] ?: continue
                val times = schedule.timesOf(course)

                // 补课的块显示在补课那天的列里，但打开详情、看标记都用原课程和原周次
                val item = view.itemFor(course)
                val origin = item?.course ?: course
                val originWeek = item?.week ?: week
                val cancelled = item?.cancelled == true
                val isLive = !cancelled && course.day == todayColumn &&
                    !now.toLocalTime().isBefore(times.start) &&
                    now.toLocalTime().isBefore(times.end)
                val isDone = !cancelled && (schedule.dateOf(week, course.day)
                    ?.atTime(times.end)
                    ?.let { !now.isBefore(it) } ?: false)
                val isNext = !isLive && item?.isNextLesson(nextTodayCourse) == true
                val isMust = !cancelled && schedule.markFor(origin, originWeek) != null

                val padH = 2.5.dp
                val padV = 2.5.dp
                val laneW = colWidthDp / tile.laneCount
                val leftDp = railWidthDp + days.indexOf(course.day) * colWidthDp + laneW * tile.lane
                val blockHeight = ((endIdx - startIdx + 1) * rowHeightDp).dp - padV * 2
                val blockWidth = laneW.dp - padH * 2

                AiryWeekCourseTile(
                    course = course,
                    spanCount = endIdx - startIdx + 1,
                    isLive = isLive,
                    isNext = isNext,
                    isDone = isDone,
                    isMust = isMust,
                    cancelled = cancelled,
                    makeup = item?.makeup == true,
                    fresh = freshGroup != null && course.isCustom && course.groupKey == freshGroup,
                    modifier = Modifier
                        .offset(x = leftDp.dp + padH, y = (startIdx * rowHeightDp).dp + padV)
                        .width(blockWidth)
                        .height(blockHeight),
                    onClick = { onOpenCourse(origin, originWeek) },
                )
            }

            // 草稿虚线块：和已有课程重叠时放在右半边，别把原来的课挡住
            for (g in ghosts) {
                if (g.slot.day !in days) continue
                val s0 = maxOf(g.slot.start, minSec)
                val s1 = minOf(g.slot.end, maxSec)
                if (s0 > s1) continue
                val startIdx = rowIndexOf[s0] ?: continue
                val endIdx = rowIndexOf[s1] ?: continue
                val overlapsTile = tiles.any { it.course.day == g.slot.day && it.course.startSection <= g.slot.end && g.slot.start <= it.course.endSection }
                val laneW = if (overlapsTile) colWidthDp / 2 else colWidthDp
                val leftDp = railWidthDp + days.indexOf(g.slot.day) * colWidthDp + if (overlapsTile) laneW else 0f
                GhostTile(
                    ghost = g,
                    modifier = Modifier
                        .offset(x = leftDp.dp + 2.5.dp, y = (startIdx * rowHeightDp).dp + 2.5.dp)
                        .width(laneW.dp - 5.dp)
                        .height(((endIdx - startIdx + 1) * rowHeightDp).dp - 5.dp)
                        .then(
                            if (g.active) {
                                Modifier.onGloballyPositioned { c ->
                                    val r = c.boundsInWindow()
                                    onActiveGhostBounds(r.top to r.bottom)
                                }
                            } else {
                                Modifier
                            },
                        ),
                )
            }

            // 「现在」时间线：仅出现在包含当前时间的那个时段卡片里
            if (todayColumn != null && nowYInGridDp != null) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val yPx = nowYInGridDp.dp.toPx()
                    val railPx = railWidthDp.dp.toPx()
                    val colPx = colWidthDp.dp.toPx()
                    val todayLeft = railPx + days.indexOf(todayColumn) * colPx
                    val todayRight = todayLeft + colPx

                    drawLine(
                        color = colors.accent.copy(alpha = 0.24f),
                        start = Offset(railPx, yPx),
                        end = Offset(size.width, yPx),
                        strokeWidth = 0.9.dp.toPx(),
                    )
                    drawLine(
                        color = colors.accent,
                        start = Offset(todayLeft, yPx),
                        end = Offset(todayRight, yPx),
                        strokeWidth = 2.dp.toPx(),
                    )
                    val dotPos = Offset(todayLeft, yPx)
                    drawCircle(color = colors.surface, radius = 4.2.dp.toPx(), center = dotPos)
                    drawCircle(color = colors.accent, radius = 2.8.dp.toPx(), center = dotPos)
                }
            }
        }
    }
}

@Composable
private fun AiryWeekCourseTile(
    course: Schedule.Course,
    spanCount: Int,
    isLive: Boolean,
    isNext: Boolean,
    isDone: Boolean,
    isMust: Boolean,
    cancelled: Boolean = false,
    makeup: Boolean = false,
    fresh: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = LocalKbColors.current
    val colorOverrides = LocalCourseColorOverrides.current
    // 刚加进来的课：从虚线块的位置“落下”，带一点回弹
    val land = remember(course) { Animatable(1f) }
    LaunchedEffect(fresh, course) {
        if (fresh) {
            land.snapTo(0.72f)
            land.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 420f))
        }
    }
    val tint = colors.tintForCourse(course.name, colorOverrides)
    val shape = RoundedCornerShape(11.dp)

    val bg = when {
        isLive -> colors.accent
        isNext -> if (isMust) colors.mustSoft else colors.accentSoft
        cancelled || isDone -> if (colors.dark) Color(0xFF1A2232) else Color(0xFFF3F5F8)
        else -> tint.bg
    }
    val borderColor = when {
        isNext && isMust -> colors.must
        isNext -> colors.accent
        isLive -> Color.Transparent
        cancelled -> colors.border
        isDone -> Color.Transparent
        else -> tint.ink.copy(alpha = if (colors.dark) 0.16f else 0.10f)
    }
    val titleColor = when {
        isLive -> colors.onAccent
        isNext -> colors.text
        cancelled || isDone -> colors.muted
        else -> tint.ink
    }
    val roomColor = when {
        isLive -> colors.onAccent.copy(alpha = 0.84f)
        cancelled || isDone -> colors.muted.copy(alpha = 0.72f)
        else -> tint.ink.copy(alpha = 0.68f)
    }

    val displayName = compactWeekName(course.name)
    val showRoom = hasValidRoom(course.room)

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = land.value
                scaleY = land.value
            }
            .then(
                if (isLive || isNext) {
                    Modifier.shadow(
                        elevation = if (isLive) 7.dp else 4.dp,
                        shape = shape,
                        ambientColor = (if (isNext && isMust) colors.must else colors.accent).copy(alpha = 0.35f),
                        spotColor = (if (isNext && isMust) colors.must else colors.accent).copy(alpha = 0.35f),
                    )
                } else {
                    Modifier
                }
            )
            .clip(shape)
            .background(bg)
            .then(
                if (borderColor != Color.Transparent) {
                    Modifier.border(if (isNext) 1.5.dp else 0.75.dp, borderColor, shape)
                } else {
                    Modifier
                }
            )
            .bouncyClick(pressedScale = 0.93f, onClick = onClick),
    ) {
        // 不得翘课：非下一节时用左侧内嵌圆角朱红指示条；若是下一节则整圈朱红细描边，避免双红线堆叠
        val showLeftMustBar = isMust && !isNext
        if (showLeftMustBar) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 3.dp, top = 5.dp, bottom = 5.dp)
                    .width(2.8.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(99.dp))
                    .background(if (isLive) Color(0xFFFFB4B9) else colors.must),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = if (showLeftMustBar) 8.dp else 6.dp,
                    end = 5.dp,
                    top = 5.dp,
                    bottom = 5.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (cancelled || makeup || (isNext && spanCount >= 2)) {
                Text(
                    text = when {
                        cancelled -> "停课"
                        makeup -> "调休补课"
                        else -> "下一节"
                    },
                    fontSize = 8.5.sp,
                    lineHeight = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (cancelled) colors.must else colors.accent,
                    maxLines = 1,
                )
            }
            Text(
                text = displayName,
                fontSize = 11.sp,
                lineHeight = 13.5.sp,
                fontWeight = if (isDone || cancelled) FontWeight.Normal else FontWeight.SemiBold,
                textDecoration = if (cancelled) TextDecoration.LineThrough else null,
                color = titleColor,
                maxLines = if (spanCount >= 3) 4 else if (showRoom) 2 else 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (showRoom) {
                Text(
                    text = compactWeekRoom(course.room),
                    fontSize = 10.sp,
                    lineHeight = 11.5.sp,
                    color = roomColor,
                    maxLines = if (spanCount >= 2) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 把节次列表按 >=30 分钟的大课间（午休/晚饭）切成独立时段卡片。
 * 若某时段没有任何课程且是晚间（18:00 后），自动隐藏该空卡节省手机屏幕空间！
 * 若有课程跨越时段边界，则自动合并对应时段避免截断。
 */
private fun buildSessions(
    periods: List<Pair<Int, Schedule.Period>>,
    weekCourses: List<Schedule.Course>,
): List<SessionSegment> {
    if (periods.isEmpty()) return emptyList()
    val groups = mutableListOf<MutableList<Pair<Int, Schedule.Period>>>()
    groups += mutableListOf(periods.first())

    for (i in 1 until periods.size) {
        val prev = periods[i - 1]
        val cur = periods[i]
        val gap = ChronoUnit.MINUTES.between(prev.second.end, cur.second.start)
        val crossesCourse = weekCourses.any { it.startSection <= prev.first && it.endSection >= cur.first }
        if (gap >= 30L && !crossesCourse) {
            groups += mutableListOf(cur)
        } else {
            groups.last() += cur
        }
    }

    val segments = groups.map { list ->
        val start = list.first().second.start
        val title = when {
            start.hour < 12 -> "上午"
            start.hour < 17 -> "下午"
            else -> "晚间"
        }
        SessionSegment(title = title, startHint = "${start.hm()} 起", periods = list)
    }

    // 晚间如果本周没有任何晚课，直接省略晚间空卡，让上午+下午干净铺满手机一屏
    return segments.filterIndexed { idx, seg ->
        val isTrailingEvening = idx == segments.lastIndex && seg.title == "晚间"
        if (!isTrailingEvening) true
        else {
            val minS = seg.periods.first().first
            val maxS = seg.periods.last().first
            weekCourses.any { it.startSection <= maxS && it.endSection >= minS }
        }
    }
}

private fun layoutDayLanes(courses: List<Schedule.Course>): List<PlacedTile> {
    val result = mutableListOf<PlacedTile>()
    val group = mutableListOf<Pair<Schedule.Course, Int>>()
    val laneEnds = mutableListOf<Int>()
    var groupMaxEnd = 0

    fun flush() {
        val count = laneEnds.size.coerceAtLeast(1)
        for ((c, lane) in group) result += PlacedTile(c, lane, count)
        group.clear()
        laneEnds.clear()
        groupMaxEnd = 0
    }

    for (course in courses.sortedBy { it.startSection }) {
        if (course.startSection > groupMaxEnd && group.isNotEmpty()) flush()
        val lane = laneEnds.indexOfFirst { it < course.startSection }.takeIf { it >= 0 } ?: laneEnds.size
        if (lane == laneEnds.size) laneEnds += course.endSection else laneEnds[lane] = course.endSection
        group += course to lane
        groupMaxEnd = maxOf(groupMaxEnd, course.endSection)
    }
    if (group.isNotEmpty()) flush()
    return result
}

private fun yInSegment(
    periods: List<Pair<Int, Schedule.Period>>,
    rowHeightDp: Float,
    time: LocalTime,
): Float? {
    if (periods.isEmpty()) return null
    val firstStart = periods.first().second.start
    val lastEnd = periods.last().second.end
    if (time < firstStart || time > lastEnd) return null
    for (i in periods.indices) {
        val p = periods[i].second
        val top = i * rowHeightDp
        val bot = (i + 1) * rowHeightDp
        if (!time.isBefore(p.start) && !time.isAfter(p.end)) {
            val dur = ChronoUnit.SECONDS.between(p.start, p.end).coerceAtLeast(1L)
            val elapsed = ChronoUnit.SECONDS.between(p.start, time)
            return top + (bot - top) * (elapsed.toFloat() / dur)
        }
        val next = periods.getOrNull(i + 1)?.second
        if (next != null && time.isAfter(p.end) && time.isBefore(next.start)) {
            return bot
        }
    }
    return null
}

@Composable
private fun GhostTile(ghost: GhostSlot, modifier: Modifier = Modifier) {
    val colors = LocalKbColors.current
    val ink = if (ghost.bad) colors.must else colors.accent
    val appear = remember { Animatable(0.82f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = 500f)) }
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = appear.value
                scaleY = appear.value
                alpha = if (ghost.faint) 0.5f else 1f
            }
            .clip(RoundedCornerShape(11.dp))
            .background(if (ghost.bad) colors.mustSoft else colors.accentSoft)
            .drawBehind {
                drawRoundRect(
                    color = ink,
                    cornerRadius = CornerRadius(11.dp.toPx()),
                    style = Stroke(
                        width = 1.5.dp.toPx(),
                        pathEffect = if (ghost.active) null else PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
                    ),
                )
            }
            .padding(horizontal = 6.dp, vertical = 5.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(ghost.label, fontSize = 11.sp, lineHeight = 13.5.sp, fontWeight = FontWeight.Bold, color = ink, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(ghost.time, fontSize = 9.5.sp, lineHeight = 11.5.sp, color = ink.copy(alpha = 0.8f), maxLines = 1, style = TabNumStyle)
        }
    }
}
