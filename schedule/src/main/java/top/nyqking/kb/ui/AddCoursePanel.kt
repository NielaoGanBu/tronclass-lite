package top.nyqking.kb.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import top.nyqking.kb.ClashFix
import top.nyqking.kb.CourseDraft
import top.nyqking.kb.CourseEditor
import top.nyqking.kb.CourseSlot
import top.nyqking.kb.Schedule

private val PANEL_SPRING = spring<androidx.compose.ui.unit.Dp>(dampingRatio = 0.86f, stiffness = 300f)

/**
 * 加课面板：默认是贴底的快速表单（名称、教室、周次），点「更多选项」或时间、周次展开成整页编辑器。
 * 不是模态弹层：打开时仍可以点、长按周课表的空白格子来改时间。
 */
@Composable
fun AddCoursePanel(
    draft: CourseDraft,
    schedule: Schedule,
    roomSuggestions: List<String>,
    autoColorIndex: Int,
    /** 基于当前草稿做变换（不要拿闭包里的旧草稿 copy，快速输入时会丢字） */
    update: ((CourseDraft) -> CourseDraft) -> Unit,
    onSave: () -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalKbColors.current
    val expanded = draft.expanded
    // 系统栏和键盘的高度直接读数值再当普通 padding 用。
    // 不能在这里串 statusBarsPadding()/imePadding()：放在会变高度的面板里会让 insets 的消费状态来回更新，主线程卡死（实测 ANR）。
    val density = LocalDensity.current
    val statusTop = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
    val bottomInset = with(density) { maxOf(WindowInsets.ime.getBottom(this), WindowInsets.navigationBars.getBottom(this)).toDp() }
    val radius by animateDpAsState(if (expanded) 0.dp else 28.dp, PANEL_SPRING, label = "panelRadius")
    // 弹簧会略微冲过 0，负的圆角会直接崩溃（实测），所以夹到 0 以上
    val shape = RoundedCornerShape(topStart = radius.coerceAtLeast(0.dp), topEnd = radius.coerceAtLeast(0.dp))
    // 正在点结束节次时先不判断冲突：半选的状态常常会撞课，提示一冒出来整个表单往下跳，第二下就点歪了
    val clashes = remember(schedule, draft.slots, draft.weeks, draft.groupId, draft.pickingEnd) {
        if (draft.pickingEnd) emptyList() else CourseEditor.clashes(schedule, draft)
    }
    val fixes = remember(clashes) { CourseEditor.fixes(schedule, draft, clashes) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(if (expanded) Modifier.fillMaxHeight() else Modifier)
            .animateContentSize(spring(dampingRatio = 0.86f, stiffness = 300f))
            .shadow(24.dp, shape, ambientColor = Color.Black.copy(alpha = 0.2f), spotColor = Color.Black.copy(alpha = 0.2f))
            .clip(shape)
            .background(colors.surface)
            // 吃掉面板空白处的点按，免得点穿到下面的课表
            .pointerInput(Unit) { detectTapGestures { } }
            .padding(top = if (expanded) statusTop else 0.dp),
    ) {
        // ---------- 顶栏 ----------
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 12.dp, top = if (expanded) 10.dp else 14.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.weight(1f)) {
                if (expanded) {
                    Text(if (draft.groupId == null) "添加课程" else "编辑课程", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = colors.text)
                } else {
                    val first = draft.slots.first()
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(colors.accentSoft)
                            .bouncyClick(pressedScale = 0.95f) { update { it.copy(expanded = true) } }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${Schedule.DAY_NAMES[first.day]} ${CourseEditor.sectionLabel(first).removePrefix("第 ")} · ${timeRange(schedule, first)}" +
                                if (draft.slots.size > 1) " 等 ${draft.slots.size} 个" else "",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = TabNumStyle,
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceSubtle)
                    .bouncyClick(pressedScale = 0.88f, onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) { IconClose(color = colors.muted, size = 14.dp) }
        }

        // ---------- 表单 ----------
        Column(
            modifier = Modifier
                .weight(1f, fill = expanded)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp),
        ) {
            NameField(
                value = draft.name,
                shake = draft.shake,
                maxLength = 40,
                onValueChange = { v -> update { it.copy(name = v) } },
            )
            Spacer(Modifier.height(10.dp))
            PanelField(
                value = draft.room,
                placeholder = "教室 / 地点",
                maxLength = 24,
                onValueChange = { v -> update { it.copy(room = v) } },
            )
            if (roomSuggestions.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    roomSuggestions.forEach { r ->
                        PanelChip(r, selected = draft.room == r) { update { it.copy(room = r) } }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surfaceSubtle)
                    .bouncyClick(pressedScale = 0.98f) { update { it.copy(expanded = true) } }
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("周次", fontSize = 13.sp, color = colors.muted)
                Spacer(Modifier.width(10.dp))
                Text(CourseEditor.weeksLabel(draft.weeks), fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = colors.text, modifier = Modifier.weight(1f), style = TabNumStyle)
                Text("共 ${draft.weeks.size * draft.slots.distinct().size} 次", fontSize = 12.5.sp, color = colors.muted, style = TabNumStyle)
                Spacer(Modifier.width(6.dp))
                IconChevron(left = false, color = colors.muted, size = 12.dp)
            }

            AnimatedVisibility(
                visible = clashes.isNotEmpty(),
                enter = fadeIn(tween(160)) + expandVertically(spring(dampingRatio = 0.8f, stiffness = 420f)),
                exit = fadeOut(tween(120)) + shrinkVertically(tween(180)),
            ) {
                val names = clashes.map { it.course.name }.distinct()
                val first = clashes.firstOrNull()
                Column(
                    modifier = Modifier
                        .padding(top = 10.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.mustSoft)
                        .border(1.dp, colors.mustBorder, RoundedCornerShape(14.dp))
                        .padding(horizontal = 13.dp, vertical = 11.dp),
                ) {
                    Text(
                        if (names.size == 1) "和「${names[0]}」时间重叠" else "和 ${names.size} 门课时间重叠",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.must,
                    )
                    if (first != null) {
                        Text(
                            "${Schedule.DAY_NAMES[first.course.day]} ${CourseEditor.sectionLabel(CourseSlot(first.course.day, first.course.startSection, first.course.endSection))} · " +
                                "${CourseEditor.weeksLabel(first.weeks)}都有课。也可以直接添加，两门课会并排显示。",
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = colors.mustInk.copy(alpha = 0.85f),
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    if (fixes.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            fixes.forEach { fix ->
                                PanelChip(fix.label, selected = false) {
                                    update { d ->
                                        when (fix) {
                                            is ClashFix.Weeks -> d.copy(weeks = fix.weeks)
                                            is ClashFix.Move -> d.copy(
                                                slots = d.slots.toMutableList().also { it[fix.slotIndex] = fix.slot },
                                                active = fix.slotIndex,
                                                pickingEnd = false,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn(tween(220, delayMillis = 80)) + expandVertically(spring(dampingRatio = 0.86f, stiffness = 300f)),
                exit = fadeOut(tween(120)) + shrinkVertically(tween(200)),
            ) {
                Column {
                    FullEditor(
                        draft = draft,
                        schedule = schedule,
                        clashSlots = clashes.map { it.slotIndex }.toSet(),
                        autoColorIndex = autoColorIndex,
                        update = update,
                    )
                    if (onDelete != null) {
                        Spacer(Modifier.height(20.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(colors.mustSoft)
                                .bouncyClick(pressedScale = 0.97f, onClick = onDelete)
                                .padding(vertical = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("删除这门课", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.must)
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        // ---------- 底栏 ----------
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.divider))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 14.dp + bottomInset),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(112.dp)
                    .height(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surfaceSubtle)
                    .bouncyClick(pressedScale = 0.95f) { update { it.copy(expanded = !it.expanded) } },
                contentAlignment = Alignment.Center,
            ) {
                Text(if (expanded) "收起" else "更多选项", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.text)
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.accent)
                    .bouncyClick(pressedScale = 0.96f, onClick = onSave),
                contentAlignment = Alignment.Center,
            ) {
                Text(if (draft.groupId == null) "添加到课表" else "保存修改", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.onAccent)
            }
        }
    }
}

private fun timeRange(schedule: Schedule, slot: CourseSlot): String =
    "${schedule.period(slot.start).start.hm()}–${schedule.period(slot.end).end.hm()}"

@Composable
private fun ColumnScope.FullEditor(
    draft: CourseDraft,
    schedule: Schedule,
    clashSlots: Set<Int>,
    autoColorIndex: Int,
    update: ((CourseDraft) -> CourseDraft) -> Unit,
) {
    val colors = LocalKbColors.current
    val act = draft.activeSlot

    // ---- 上课时间 ----
    SectionTitle("上课时间")
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        draft.slots.forEachIndexed { i, s ->
            val on = i == draft.activeIndex
            val border by animateColorAsState(if (on) colors.accent else Color.Transparent, label = "slotBorder")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (on) colors.accentSoft else colors.surfaceSubtle)
                        .border(1.5.dp, border, RoundedCornerShape(14.dp))
                        .bouncyClick(pressedScale = 0.98f) { update { it.copy(active = i, pickingEnd = false) } }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${Schedule.DAY_NAMES[s.day]} · ${CourseEditor.sectionLabel(s)}",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (i in clashSlots) colors.must else if (on) colors.accent else colors.text,
                        modifier = Modifier.weight(1f),
                    )
                    Text(timeRange(schedule, s), fontSize = 12.5.sp, color = colors.muted, style = TabNumStyle)
                }
                if (draft.slots.size > 1) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.surfaceSubtle)
                            .bouncyClick(pressedScale = 0.9f) {
                                update { d ->
                                    val next = d.slots.filterIndexed { j, _ -> j != i }
                                    if (next.isEmpty()) d else d.copy(slots = next, active = d.activeIndex.coerceAtMost(next.lastIndex), pickingEnd = false)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) { Text("－", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = colors.muted) }
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .border(1.5.dp, colors.border, RoundedCornerShape(12.dp))
                .bouncyClick(pressedScale = 0.98f) {
                    update { d ->
                        val a = d.activeSlot
                        val day = when {
                            a.day + 2 <= 5 -> a.day + 2
                            a.day - 2 >= 1 -> a.day - 2
                            else -> (a.day % 7) + 1
                        }
                        val next = d.slots + CourseSlot(day, a.start, a.end)
                        d.copy(slots = next, active = next.lastIndex, pickingEnd = false)
                    }
                }
                .padding(vertical = 11.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("＋ 再加一个上课时间", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = colors.accent)
        }
    }

    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        for (d in 1..7) {
            val on = act.day == d
            val bg by animateColorAsState(if (on) colors.accent else colors.surfaceSubtle, label = "dayBg")
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(bg)
                    .bouncyClick(pressedScale = 0.9f) { update { it.withActive(it.activeSlot.copy(day = d)) } },
                contentAlignment = Alignment.Center,
            ) {
                Text(Schedule.DAY_NAMES[d].removePrefix("周"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (on) colors.onAccent else colors.text)
            }
        }
    }

    // 节次条：先点开始节次，再点结束节次；带圆点的节次这天已经有课
    val busy = remember(schedule, act.day, draft.weeks, draft.groupId) {
        schedule.courses
            .filter { !(draft.groupId != null && it.isCustom && it.groupKey == draft.groupId) }
            .filter { it.day == act.day && (it.weeks intersect draft.weeks).isNotEmpty() }
            .flatMap { it.startSection..it.endSection }
            .toSet()
    }
    val segments = remember(schedule) { CourseEditor.segments(schedule) }
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        segments.forEach { seg ->
            Column(Modifier.weight(seg.count().toFloat())) {
                val startHour = schedule.period(seg.first).start.hour
                Text(
                    when {
                        startHour < 12 -> "上午"
                        startHour < 17 -> "下午"
                        else -> "晚上"
                    },
                    fontSize = 11.sp,
                    color = colors.muted,
                    modifier = Modifier.padding(start = 2.dp, bottom = 4.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (n in seg) {
                        val on = n in act.start..act.end
                        val isBusy = n in busy
                        val bg by animateColorAsState(
                            when {
                                on && isBusy -> colors.must
                                on -> colors.accent
                                else -> colors.surfaceSubtle
                            },
                            tween(140),
                            label = "secBg",
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(bg)
                                .bouncyClick(pressedScale = 0.88f) {
                                    update { d ->
                                        val a = d.activeSlot
                                        if (!d.pickingEnd) {
                                            d.withActive(a.copy(start = n, end = n)).copy(pickingEnd = true)
                                        } else {
                                            d.withActive(a.copy(start = minOf(a.start, n), end = maxOf(a.start, n)))
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("$n", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = if (on) colors.onAccent else if (isBusy) colors.muted else colors.text, style = TabNumStyle)
                            if (isBusy) {
                                Box(
                                    Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(bottom = 5.dp)
                                        .size(4.dp)
                                        .clip(CircleShape)
                                        .background(if (on) colors.onAccent else colors.muted),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    Text(
        if (draft.pickingEnd) "再点一下，选结束节次" else "${timeRange(schedule, act)} · ${act.end - act.start + 1} 节 · 带圆点的节次已经有课",
        fontSize = 12.5.sp,
        color = if (draft.pickingEnd) colors.accent else colors.muted,
        modifier = Modifier.padding(start = 2.dp, top = 8.dp),
        style = TabNumStyle,
    )

    // ---- 周次 ----
    SectionTitle("周次")
    val total = maxOf(schedule.maxWeek, draft.weeks.maxOrNull() ?: 0, 16).coerceAtMost(30)
    val nowWeek = remember(schedule) { schedule.weekOf(java.time.LocalDate.now(top.nyqking.kb.SCHOOL_ZONE)) }
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val from = (nowWeek ?: 1).coerceIn(1, total)
        val range: (CourseDraft) -> IntRange = { d ->
            if (d.weeks.isEmpty()) 1..schedule.maxWeek.coerceAtLeast(1) else d.weeks.min()..d.weeks.max()
        }
        PanelChip("从本周起", false) { update { it.copy(weeks = (from..schedule.maxWeek.coerceAtLeast(from)).toSet()) } }
        PanelChip("整个学期", false) { update { it.copy(weeks = (1..schedule.maxWeek.coerceAtLeast(1)).toSet()) } }
        PanelChip("单周", false) { update { d -> d.copy(weeks = range(d).filter { it % 2 == 1 }.toSet()) } }
        PanelChip("双周", false) { update { d -> d.copy(weeks = range(d).filter { it % 2 == 0 }.toSet()) } }
        PanelChip("只有本周", false) { update { it.copy(weeks = setOf(from)) } }
        PanelChip("清空", false) { update { it.copy(weeks = emptySet()) } }
    }
    Spacer(Modifier.height(10.dp))
    WeekPainter(
        total = total,
        selected = draft.weeks,
        nowWeek = nowWeek,
        onSet = { w, on ->
            update { d -> d.copy(weeks = if (on) d.weeks + w else d.weeks - w) }
        },
    )
    Text(
        "按住拖过多个格子可以一次选上或取消 · 圆点是本周",
        fontSize = 12.5.sp,
        color = colors.muted,
        modifier = Modifier.padding(start = 2.dp, top = 8.dp),
    )

    // ---- 颜色 ----
    SectionTitle("颜色")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        colors.courseTints.forEachIndexed { i, tint ->
            val on = (draft.colorIndex ?: autoColorIndex) == i
            val ring by animateColorAsState(if (on) colors.accent else Color.Transparent, label = "tintRing")
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .border(2.dp, ring, CircleShape)
                    .padding(4.dp)
                    .clip(CircleShape)
                    .background(tint.bg)
                    .bouncyClick(pressedScale = 0.86f) { update { it.copy(colorIndex = i) } },
                contentAlignment = Alignment.Center,
            ) {
                Text("课", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = tint.ink)
            }
        }
    }

    // ---- 教师、备注 ----
    SectionTitle("教师（选填）")
    PanelField(value = draft.teacher, placeholder = "比如：王老师", maxLength = 20, onValueChange = { v -> update { it.copy(teacher = v) } })
    SectionTitle("备注")
    PanelField(
        value = draft.note,
        placeholder = "比如：带实验报告、组会会议号",
        singleLine = false,
        minHeight = 84,
        maxLength = 200,
        onValueChange = { v -> update { it.copy(note = v) } },
    )
}

/** 周次格子：点按切换；按住拖动时按第一下的方向（选上或取消）连续刷过去 */
@Composable
internal fun WeekPainter(total: Int, selected: Set<Int>, nowWeek: Int?, first: Int = 1, onSet: (Int, Boolean) -> Unit) {
    val colors = LocalKbColors.current
    val haptic = LocalHapticFeedback.current
    val bounds = remember(first, total) { mutableStateMapOf<Int, Rect>() }
    val currentSelected by rememberUpdatedState(selected)
    val currentOnSet by rememberUpdatedState(onSet)
    val cols = 6
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(first, total) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    fun weekAt(x: Float, y: Float) = bounds.entries.firstOrNull { it.value.contains(androidx.compose.ui.geometry.Offset(x, y)) }?.key
                    val first = weekAt(down.position.x, down.position.y) ?: return@awaitEachGesture
                    val on = first !in currentSelected
                    currentOnSet(first, on)
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    down.consume()
                    var last = first
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        val w = weekAt(change.position.x, change.position.y)
                        if (w != null && w != last) {
                            last = w
                            if ((w in currentSelected) != on) {
                                currentOnSet(w, on)
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        }
                        change.consume()
                    }
                }
            },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        (first..total).chunked(cols).forEach { rowWeeks ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rowWeeks.forEach { w ->
                    val on = w in selected
                    val bg by animateColorAsState(if (on) colors.accent else colors.surfaceSubtle, tween(140), label = "weekBg")
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                            .semantics {
                                contentDescription = "第 $w 周"
                                this.selected = on
                                onClick { currentOnSet(w, !on); true }
                            }
                            .onGloballyPositioned { coords ->
                                // 相对整个格子区域的位置：行的偏移 + 格子在行里的偏移
                                val rowTop = coords.parentCoordinates?.boundsInParent()?.top ?: 0f
                                val b = coords.boundsInParent()
                                bounds[w] = Rect(b.left, b.top + rowTop, b.right, b.bottom + rowTop)
                            }
                            .clip(RoundedCornerShape(10.dp))
                            .background(bg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "$w",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = when {
                                on -> colors.onAccent
                                nowWeek != null && w < nowWeek -> colors.muted
                                else -> colors.text
                            },
                            style = TabNumStyle,
                        )
                        if (w == nowWeek) {
                            Box(
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = 4.dp)
                                    .size(4.dp)
                                    .clip(CircleShape)
                                    .background(if (on) colors.onAccent else colors.accent),
                            )
                        }
                    }
                }
                repeat(cols - rowWeeks.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    val colors = LocalKbColors.current
    Text(
        text,
        fontSize = 12.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = colors.muted,
        modifier = Modifier.padding(start = 2.dp, top = 22.dp, bottom = 8.dp),
    )
}

@Composable
private fun PanelChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val colors = LocalKbColors.current
    val bg by animateColorAsState(if (selected) colors.text else colors.surface, label = "chipBg")
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(1.dp, if (selected) colors.text else colors.border, RoundedCornerShape(999.dp))
            .bouncyClick(pressedScale = 0.92f, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(text, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = if (selected) colors.surface else colors.muted, maxLines = 1)
    }
}

/**
 * 输入框自己持有编辑状态（TextFieldState），再把文字同步给草稿。
 * 直接用 value/onValueChange 时，每敲一个字都要等整张周课表重组完才回填，慢一点的手机上输入法会丢字（实测）。
 * 外部改了值（比如点了教室推荐）才写回输入框；自己刚同步出去的值不会反过来覆盖正在输入的内容。
 */
@Composable
private fun rememberSyncedFieldState(value: String, onValueChange: (String) -> Unit): TextFieldState {
    val state = remember { TextFieldState(value) }
    val pushed = remember { mutableSetOf(value) }
    val currentOnChange by rememberUpdatedState(onValueChange)
    LaunchedEffect(value) {
        if (value !in pushed && state.text.toString() != value) {
            pushed.clear()
            pushed += value
            state.setTextAndPlaceCursorAtEnd(value)
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect { text ->
            if (pushed.size > 64) pushed.clear()
            pushed += text
            currentOnChange(text)
        }
    }
    return state
}

@Composable
private fun NameField(value: String, shake: Int, maxLength: Int, onValueChange: (String) -> Unit) {
    val colors = LocalKbColors.current
    val state = rememberSyncedFieldState(value, onValueChange)
    val offset = remember { Animatable(0f) }
    LaunchedEffect(shake) {
        if (shake == 0) return@LaunchedEffect
        for (x in listOf(-14f, 12f, -8f, 5f, -2f, 0f)) offset.animateTo(x, tween(45))
    }
    val border by animateColorAsState(if (shake > 0 && value.isBlank()) colors.must else Color.Transparent, label = "nameBorder")
    Box(
        modifier = Modifier
            .offset { IntOffset(offset.value.roundToInt(), 0) }
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surfaceSubtle)
            .border(1.5.dp, border, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 14.dp),
    ) {
        if (state.text.isEmpty()) {
            Text("课程名称，比如：考研数学、实验室组会", fontSize = 18.sp, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        BasicTextField(
            state = state,
            lineLimits = TextFieldLineLimits.SingleLine,
            inputTransformation = InputTransformation.maxLength(maxLength),
            textStyle = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = colors.text),
            cursorBrush = SolidColor(colors.accent),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun PanelField(
    value: String,
    placeholder: String,
    maxLength: Int,
    onValueChange: (String) -> Unit,
    singleLine: Boolean = true,
    minHeight: Int = 0,
) {
    val colors = LocalKbColors.current
    val state = rememberSyncedFieldState(value, onValueChange)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surfaceSubtle)
            .padding(horizontal = 14.dp, vertical = 13.dp)
            .then(if (minHeight > 0) Modifier.height(minHeight.dp) else Modifier),
    ) {
        if (state.text.isEmpty()) {
            Text(placeholder, fontSize = 15.sp, color = colors.muted, textAlign = TextAlign.Start)
        }
        BasicTextField(
            state = state,
            lineLimits = if (singleLine) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(),
            inputTransformation = InputTransformation.maxLength(maxLength),
            textStyle = TextStyle(fontSize = 15.sp, color = colors.text),
            cursorBrush = SolidColor(colors.accent),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
