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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import top.nyqking.kb.Schedule
import top.nyqking.kb.SchoolCalendar

private fun LocalDate.label() = "${md()}（${Schedule.DAY_NAMES[dayOfWeek.value]}）"

/** 放假与调休：查看学校校历，自己加停课 / 调休上课，或者不按学校的某一条 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HolidaySheet(
    schedule: Schedule,
    today: LocalDate,
    onChanged: () -> Unit,
    onShowToast: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext
    val colors = LocalKbColors.current

    var version by remember { mutableIntStateOf(0) }
    val termStart = schedule.dateOf(1, 1)
    val termEnd = schedule.dateOf(schedule.maxWeek, 7)
    val entries = remember(version) {
        SchoolCalendar.entries(app).filter { e ->
            (termStart == null || !e.date.isBefore(termStart)) && (termEnd == null || !e.date.isAfter(termEnd))
        }
    }

    // 新增 / 编辑表单
    var formOpen by remember { mutableStateOf(false) }
    var date by remember { mutableStateOf<LocalDate?>(null) }
    var makeup by remember { mutableIntStateOf(0) } // 0 停课，1 调休上课
    var source by remember { mutableStateOf<LocalDate?>(null) }
    var name by remember { mutableStateOf("") }
    var picking by remember { mutableStateOf<String?>(null) } // "date" / "source"
    var showPast by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(setOf<LocalDate>()) }

    fun openForm(e: SchoolCalendar.Entry?) {
        val day = e?.effective
        date = e?.date
        makeup = if (day?.asDate != null) 1 else 0
        source = day?.asDate
        name = day?.name.orEmpty()
        formOpen = true
    }

    fun change(msg: String, block: () -> Unit) {
        runCatching(block)
            .onSuccess {
                version++
                onChanged()
                onShowToast(msg)
            }
            .onFailure { onShowToast("没能保存：${it.message ?: "未知错误"}") }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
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
        ) {
            Text("放假与调休", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = colors.text)
            Spacer(Modifier.height(3.dp))
            Text(
                "以学校教务通知为准。你在这里设的只存在这台手机上，同一天会优先于自动下载的校历。",
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = colors.muted,
            )
            Spacer(Modifier.height(14.dp))

            if (entries.isEmpty()) {
                Text(
                    "这学期还没有放假或调休安排。",
                    fontSize = 13.sp,
                    color = colors.muted,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
            // 连着几天同样的安排（比如国庆 7 天）合成一行，点开再逐天改；已经过去的默认收起
            val groups = remember(entries) { groupEntries(entries) }
            val pastGroups = groups.filter { it.last().date.isBefore(today) }
            val upcoming = groups - pastGroups.toSet()
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (pastGroups.isNotEmpty()) {
                    Text(
                        text = if (showPast) "收起已经过去的安排" else "已经过去的安排（${pastGroups.sumOf { it.size }} 天）›",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.muted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .bouncyClick(pressedScale = 0.97f) { showPast = !showPast }
                            .padding(vertical = 4.dp, horizontal = 2.dp),
                    )
                }
                (if (showPast) pastGroups + upcoming else upcoming).forEach { group ->
                    val key = group.first().date
                    if (group.size > 1 && key !in expanded) {
                        HolidayRangeRow(group = group, past = group.last().date.isBefore(today)) { expanded = expanded + key }
                    } else {
                        group.forEach { e ->
                            HolidayRow(
                                entry = e,
                                past = e.date.isBefore(today),
                                onEdit = { openForm(e) },
                                onRemoveMine = {
                                    change(if (e.school != null) "已恢复成学校的安排" else "已删除你设的这一天") {
                                        SchoolCalendar.removeMine(app, e.date)
                                    }
                                },
                                onIgnoreSchool = { change("${e.date.label()} 改为照常上课") { SchoolCalendar.ignoreSchool(app, e.date) } },
                            )
                        }
                    }
                }
                if (upcoming.isEmpty() && pastGroups.isNotEmpty() && !showPast) {
                    Text("接下来没有放假或调休安排。", fontSize = 13.sp, color = colors.muted, modifier = Modifier.padding(vertical = 4.dp))
                }
            }

            Spacer(Modifier.height(14.dp))
            AnimatedVisibility(
                visible = !formOpen,
                enter = fadeIn(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                SheetButton(text = "＋ 添加停课或调休", primary = true, onClick = { openForm(null) })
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
                    PickerField(label = "日期", value = date?.label() ?: "选择日期") { picking = "date" }
                    JellySegmentedControl(
                        options = listOf("这天停课", "这天调休上课"),
                        selectedIndex = makeup,
                        onSelect = { makeup = it },
                        accentActive = true,
                    )
                    if (makeup == 1) {
                        PickerField(label = "上哪天的课", value = source?.label() ?: "选择被替代的那天") { picking = "source" }
                        val src = source
                        Text(
                            text = if (src == null) {
                                "比如通知说「10月10日（周六）上10月7日（周三）的课」，就选 10月7日。"
                            } else {
                                val names = schedule.plannedSlots(src).map { shortCourseName(it.course.name) }.distinct()
                                if (names.isEmpty()) "${src.label()} 原本没有课，这天会是空的。" else "这天会上：${names.joinToString("、")}"
                            },
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            color = colors.muted,
                        )
                    }
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(12) },
                        singleLine = true,
                        placeholder = { Text(if (makeup == 1) "备注，如：国庆调休" else "备注，如：运动会", fontSize = 13.sp) },
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp, color = colors.text),
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.accent,
                            unfocusedBorderColor = colors.border,
                            focusedContainerColor = colors.surface,
                            unfocusedContainerColor = colors.surface,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.weight(1f)) {
                            SheetButton(text = "取消", primary = false, onClick = { formOpen = false })
                        }
                        Box(Modifier.weight(1f)) {
                            SheetButton(text = "保存", primary = true, onClick = {
                                val d = date
                                val src = source
                                when {
                                    d == null -> onShowToast("先选日期")
                                    makeup == 1 && src == null -> onShowToast("选一下这天要上哪一天的课")
                                    makeup == 1 && src == d -> onShowToast("上课日期不能选同一天")
                                    makeup == 1 && SchoolCalendar.get(app)[src!!]?.asDate != null ->
                                        onShowToast("${src.label()} 自己也是调休日，换一天")
                                    else -> change("已保存 ${d.label()}") {
                                        SchoolCalendar.setMine(app, d, if (makeup == 1) src else null, name)
                                        formOpen = false
                                    }
                                }
                            })
                        }
                    }
                }
            }
        }
    }

    picking?.let { which ->
        val initial = (if (which == "date") date else source) ?: date ?: today
        val state = rememberDatePickerState(initialSelectedDateMillis = initial.toEpochDay() * 86_400_000L)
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
            onDismissRequest = { picking = null },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms ->
                        val picked = LocalDate.ofEpochDay(Math.floorDiv(ms, 86_400_000L))
                        if (which == "date") date = picked else source = picked
                    }
                    picking = null
                }) { Text("确定", color = colors.accent) }
            },
            dismissButton = { TextButton(onClick = { picking = null }) { Text("取消", color = colors.muted) } },
            colors = pickerColors,
        ) {
            DatePicker(state = state, showModeToggle = false, colors = pickerColors)
        }
    }
}

/** 相邻日期、同一来源、同样安排的合成一组 */
private fun groupEntries(entries: List<SchoolCalendar.Entry>): List<List<SchoolCalendar.Entry>> {
    fun sig(e: SchoolCalendar.Entry) = listOf(e.mine != null || e.ignoresSchool, e.ignoresSchool, e.effective?.off, e.effective?.asDate, e.effective?.name)
    val out = mutableListOf<MutableList<SchoolCalendar.Entry>>()
    for (e in entries) {
        val last = out.lastOrNull()?.last()
        if (last != null && last.date.plusDays(1) == e.date && sig(last) == sig(e) && e.effective?.asDate == null) {
            out.last() += e
        } else {
            out += mutableListOf(e)
        }
    }
    return out
}

@Composable
private fun HolidayRangeRow(group: List<SchoolCalendar.Entry>, past: Boolean, onExpand: () -> Unit) {
    val colors = LocalKbColors.current
    val first = group.first()
    val last = group.last()
    val day = first.effective
    val mine = first.mine != null || first.ignoresSchool
    val range = if (first.date.month == last.date.month) "${first.date.md()}–${last.date.dayOfMonth}日" else "${first.date.md()}–${last.date.md()}"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surfaceSubtle.copy(alpha = if (past) 0.5f else 1f))
            .border(1.dp, colors.border, RoundedCornerShape(14.dp))
            .bouncyClick(pressedScale = 0.98f, onClick = onExpand)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "$range · ${group.size} 天",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (past) colors.muted else colors.text,
                    style = TabNumStyle,
                )
                Spacer(Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (mine) colors.accentSoft else colors.surface)
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Text(if (mine) "我设的" else "学校", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = if (mine) colors.accent else colors.muted)
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = when {
                    first.ignoresSchool -> "照常上课（不按学校的安排）"
                    else -> listOfNotNull(day?.name?.takeIf { it.isNotBlank() }, "停课").joinToString(" · ")
                },
                fontSize = 12.sp,
                color = if (day?.off == true) colors.must else colors.muted,
            )
        }
        Text("逐天修改 ›", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = colors.accent)
    }
}

@Composable
private fun PickerField(label: String, value: String, onClick: () -> Unit) {
    val colors = LocalKbColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surface)
            .border(1.dp, colors.border, RoundedCornerShape(12.dp))
            .bouncyClick(pressedScale = 0.98f, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 13.sp, color = colors.muted, modifier = Modifier.width(76.dp))
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.text, modifier = Modifier.weight(1f), style = TabNumStyle)
        Text("›", fontSize = 18.sp, color = colors.muted)
    }
}

@Composable
private fun HolidayRow(
    entry: SchoolCalendar.Entry,
    past: Boolean,
    onEdit: () -> Unit,
    onRemoveMine: () -> Unit,
    onIgnoreSchool: () -> Unit,
) {
    val colors = LocalKbColors.current
    val day = entry.effective
    val school = entry.school
    val summary = when {
        entry.ignoresSchool -> "照常上课（不按学校的「${school?.name?.ifBlank { null } ?: if (school?.asDate != null) "调休" else "停课"}」）"
        day?.asDate != null -> "上 ${day.asDate.label()} 的课"
        day != null -> "停课"
        else -> "照常上课"
    }
    val tagMine = entry.mine != null || entry.ignoresSchool
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surfaceSubtle.copy(alpha = if (past) 0.5f else 1f))
            .border(1.dp, colors.border, RoundedCornerShape(14.dp))
            .bouncyClick(pressedScale = 0.98f, onClick = onEdit)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .heightIn(min = 36.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    entry.date.label(),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (past) colors.muted else colors.text,
                    style = TabNumStyle,
                )
                Spacer(Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (tagMine) colors.accentSoft else colors.surface)
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Text(if (tagMine) "我设的" else "学校", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = if (tagMine) colors.accent else colors.muted)
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = listOfNotNull(day?.name?.takeIf { it.isNotBlank() }, summary).joinToString(" · "),
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = when {
                    day?.off == true -> colors.must
                    day?.asDate != null -> colors.accent
                    else -> colors.muted
                },
            )
        }
        Spacer(Modifier.width(8.dp))
        val action = when {
            tagMine -> if (entry.school != null) "恢复学校" else "删除"
            else -> "不按这条"
        }
        Text(
            text = action,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (action == "删除") colors.must else colors.accent,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .bouncyClick(onClick = if (tagMine) onRemoveMine else onIgnoreSchool)
                .padding(horizontal = 8.dp, vertical = 6.dp),
        )
    }
}
