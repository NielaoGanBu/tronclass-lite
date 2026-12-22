package top.nyqking.kb.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.nyqking.kb.Candidate
import top.nyqking.kb.CourseEditor
import top.nyqking.kb.CoursePart
import top.nyqking.kb.CourseSlot
import top.nyqking.kb.Schedule
import top.nyqking.kb.SelectionCategory
import top.nyqking.kb.SelectionPlan
import top.nyqking.kb.TeachingClass
import top.nyqking.kb.WeekPattern

@Composable
internal fun SelectionEditor(
    initial: SelectionDraft, plan: SelectionPlan,
    onCancel: () -> Unit, onSave: (Candidate) -> Unit, onDelete: (Candidate) -> Unit,
) {
    val c = LocalKbColors.current
    var draft by remember(initial) { mutableStateOf(initial) }
    var active by remember { mutableIntStateOf(0) }
    var tried by remember { mutableStateOf(false) }
    val error = draft.error()
    val preview = remember(draft, plan) { if (error == null) plan.conflicts(draft.candidate()) else emptyList() }
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onCancel) { Text("取消") }
        Text(if (initial.original == null) "添加教学班" else "编辑教学班", fontSize = 18.sp,
            fontWeight = FontWeight.Bold, color = c.text)
        TextButton(onClick = {
            tried = true
            if (error == null) onSave(draft.candidate())
        }) { Text("保存", fontWeight = FontWeight.Bold) }
    }
    if (tried && error != null) Text(error, Modifier.fillMaxWidth().background(c.mustSoft).padding(12.dp),
        fontSize = 14.sp, color = c.mustInk)
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.fillMaxWidth().background(c.surface, RoundedCornerShape(18.dp)).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)) {
            EntryField("课程名称", draft.name, "name", 100) { draft = draft.copy(name = it) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EntryField("课程代码", draft.code, "code", 48, Modifier.weight(1f)) { draft = draft.copy(code = it) }
                EntryField("教学班", draft.section, "section", 80, Modifier.weight(1f)) { draft = draft.copy(section = it) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EntryField("教师", draft.teacher, "teacher", 80, Modifier.weight(1.4f)) { draft = draft.copy(teacher = it) }
                EntryField("学分", draft.credits, "credits", 8, Modifier.weight(1f), numeric = true) {
                    draft = draft.copy(credits = it)
                }
            }
            Text("仅课程名称必填。不同教学班请填同一课程代码。", fontSize = 12.sp, lineHeight = 17.sp, color = c.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SelectionCategory.entries.forEach { kind ->
                    SelectionChip(kind.label, kind == draft.category) { draft = draft.copy(category = kind) }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("加入预排", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = c.text)
                    Text("仅保存到本机，不提交选课", fontSize = 12.sp, color = c.muted)
                }
                Switch(draft.planned, { draft = draft.copy(planned = it) },
                    Modifier.semantics { contentDescription = "同时加入预排" })
            }
        }
        ConflictHints(preview)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CoursePart.entries.forEach { value ->
                SelectionChip(value.label + " " + value.weeks.first + "–" + value.weeks.last + " 周",
                    draft.part == value, Modifier.weight(1f)) { draft = draft.switchPart(value) }
            }
        }
        Column(Modifier.fillMaxWidth().background(c.surface, RoundedCornerShape(18.dp)).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("上课时间", Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = c.text)
                if (draft.times.size < TeachingClass.MAX_MEETINGS) TextButton(onClick = {
                    val day = (1..7).firstOrNull { d -> draft.times.none { it.slot.day == d } } ?: 1
                    active = draft.times.size
                    draft = draft.copy(times = draft.times + DraftTime(CourseSlot(day, 1, 2), draft.part.weeks.toSet()))
                }) { Text("添加时段") }
            }
            if (draft.times.isEmpty()) {
                Text("未确定时可以留空，暂不参与时间冲突检查。", color = c.muted, fontSize = 13.sp, lineHeight = 19.sp)
            } else {
                Text("每个时段可分别选周次，切换长短学期会重设周次。", fontSize = 12.sp, lineHeight = 17.sp, color = c.muted)
                draft.times.forEachIndexed { index, time ->
                    val description = "${Schedule.DAY_NAMES[time.slot.day]} · ${CourseEditor.sectionLabel(time.slot)} · ${CourseEditor.weeksLabel(time.weeks)}"
                    SelectionChip(description, active == index, Modifier.fillMaxWidth()) { active = index }
                }
                val time = draft.times[active]
                TimeEditor(time, active, draft.part, onChange = { changed ->
                    draft = draft.copy(times = draft.times.toMutableList().also { it[active] = changed })
                })
                TextButton(onClick = {
                    draft = draft.copy(times = draft.times.toMutableList().also { it.removeAt(active) })
                    active = active.coerceAtMost(draft.times.lastIndex).coerceAtLeast(0)
                }) { Text("移除当前时段", color = c.mustInk) }
            }
        }
        initial.original?.let { existing ->
            TextButton(onClick = { onDelete(existing) }, modifier = Modifier.fillMaxWidth()) {
                Text("删除教学班", color = c.mustInk, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun EntryField(
    label: String, value: String, tag: String, limit: Int,
    modifier: Modifier = Modifier, numeric: Boolean = false, onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value, onValueChange = { if (it.length <= limit) onChange(it.replace("\n", " ")) },
        modifier = modifier.fillMaxWidth().testTag("entry-$tag"), label = { Text(label, fontSize = 13.sp) },
        singleLine = true, shape = RoundedCornerShape(12.dp),
        keyboardOptions = if (numeric) KeyboardOptions(keyboardType = KeyboardType.Decimal) else KeyboardOptions.Default,
    )
}

@Composable
private fun TimeEditor(time: DraftTime, index: Int, part: CoursePart, onChange: (DraftTime) -> Unit) {
    val c = LocalKbColors.current
    var pickingEnd by remember(index, time.slot.day, part) { mutableStateOf(false) }
    val slot = time.slot
    Text("星期", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.text)
    PickerRow((1..7).toList(), slot.day..slot.day, day = true) { onChange(time.copy(slot = slot.copy(day = it))) }
    Text(if (pickingEnd) "再点结束节次，单节可点同一节" else "先点开始节次，再点结束节次",
        fontSize = 13.sp, color = c.muted)
    (1..13).chunked(7).forEach { sections ->
        PickerRow(sections, slot.start..slot.end) { selected ->
            val changed = if (pickingEnd) slot.copy(start = minOf(slot.start, selected), end = maxOf(slot.start, selected))
                else slot.copy(start = selected, end = selected)
            pickingEnd = !pickingEnd
            onChange(time.copy(slot = changed))
        }
    }
    Text("周次", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.text)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        WeekPattern.entries.forEach { pattern ->
            val weeks = pattern.filter(part.weeks)
            SelectionChip(pattern.label, weeks == time.weeks, Modifier.weight(1f)) { onChange(time.copy(weeks = weeks)) }
        }
    }
    WeekPainter(part.weeks.last, time.weeks, nowWeek = null, first = part.weeks.first) { week, checked ->
        onChange(time.copy(weeks = if (checked) time.weeks + week else time.weeks - week))
    }
    EntryField("教室（选填）", time.room, "room", 60) { onChange(time.copy(room = it)) }
}

@Composable
private fun PickerRow(values: List<Int>, selection: IntRange, day: Boolean = false, onPick: (Int) -> Unit) {
    val c = LocalKbColors.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        values.forEach { n ->
            val active = n in selection
            Box(
                Modifier.weight(1f).heightIn(min = 39.dp).clip(RoundedCornerShape(9.dp))
                    .background(if (active) c.accent else c.surfaceSubtle)
                    .bouncyClick(role = Role.Button) { onPick(n) }.semantics {
                        selected = active
                        contentDescription = if (day) Schedule.DAY_NAMES[n] else "第 $n 节"
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(if (day) Schedule.DAY_NAMES[n].removePrefix("周") else n.toString(),
                    color = if (active) c.onAccent else c.text, fontSize = 13.sp)
            }
        }
        repeat(7 - values.size) { Spacer(Modifier.weight(1f).height(1.dp)) }
    }
}
