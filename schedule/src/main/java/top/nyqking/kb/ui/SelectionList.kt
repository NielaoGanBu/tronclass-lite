package top.nyqking.kb.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin
import top.nyqking.kb.Candidate
import top.nyqking.kb.PlanConflict
import top.nyqking.kb.SelectionCategory
import top.nyqking.kb.SelectionCredits
import top.nyqking.kb.SelectionPlan

@Composable
internal fun SelectionSummary(plan: SelectionPlan, pairs: Int, modifier: Modifier = Modifier, onDetails: (() -> Unit)? = null) {
    val c = LocalKbColors.current
    val remaining = SelectionCredits.LIMIT - plan.credits
    val alert = remaining <= 0 || pairs > 0
    val hints = listOfNotNull(
        if (remaining < 0) "超出 ${SelectionCredits.format(-remaining)} 学分" else if (remaining == 0) "已达上限" else null,
        if (pairs > 0) "$pairs 组时间冲突" else null,
        if (plan.unknownCredits > 0) "${plan.unknownCredits} 门学分待补" else null,
        if (plan.unknownTimes > 0) "${plan.unknownTimes} 门时间待核" else null,
    )
    if (onDetails != null) {
        // 周视图优先保留网格高度，点摘要可直达已预排条目和冲突明细。
        Column(
            modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (alert) c.mustSoft else c.surface)
                .bouncyClick(role = Role.Button, onClick = onDetails).padding(horizontal = 12.dp, vertical = 7.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("预排 ${plan.planned.size} 门 · ${SelectionCredits.format(plan.credits)} / 36 学分",
                    Modifier.weight(1f), color = c.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                IconChevron(false, c.muted)
            }
            Text(hints.joinToString(" · ").ifEmpty { "含短学期，预排不等于选课成功" },
                color = if (hints.isEmpty()) c.muted else c.mustInk, fontSize = 12.sp, lineHeight = 16.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        return
    }
    Column(
        modifier.fillMaxWidth().background(if (alert) c.mustSoft else c.surface, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically) {
            Text("预排 ${plan.planned.size} 门", color = c.text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text("${SelectionCredits.format(plan.credits)} / 36 学分", color = if (remaining <= 0) c.mustInk else c.accent,
                fontWeight = FontWeight.Bold, style = TabNumStyle, fontSize = 16.sp)
        }
        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(c.surfaceSubtle)) {
            Box(Modifier.fillMaxWidth((plan.credits.toFloat() / SelectionCredits.LIMIT).coerceIn(0f, 1f))
                .height(4.dp).clip(CircleShape).background(if (remaining <= 0) c.must else c.accent))
        }
        if (hints.isNotEmpty()) Text(hints.joinToString(" · "), fontSize = 13.sp, lineHeight = 18.sp,
            color = c.mustInk, fontWeight = FontWeight.SemiBold)
        Text("含短学期，仅统计本机预排。预排不等于选课成功。", fontSize = 12.sp, lineHeight = 17.sp, color = c.muted)
    }
}

@Composable
internal fun SelectionList(
    plan: SelectionPlan, editable: Boolean, favorites: Boolean, state: LazyListState,
    query: String, category: SelectionCategory?, plannedOnly: Boolean,
    onQuery: (String) -> Unit, onCategory: (SelectionCategory?) -> Unit, onPlanned: () -> Unit, onClear: () -> Unit,
    conflicts: Map<String, List<PlanConflict>>, pairs: Int, onAdd: () -> Unit,
    onChange: (Candidate) -> Unit, onEdit: (Candidate) -> Unit, round: @Composable () -> Unit,
) {
    val c = LocalKbColors.current
    val results = remember(plan, favorites, query, category, plannedOnly) {
        plan.candidates.filter {
            (!favorites || it.favorite) && (!plannedOnly || it.planned) && it.course.matches(query, category)
        }
    }
    val filtered = query.isNotBlank() || category != null || plannedOnly
    LazyColumn(
        state = state, modifier = Modifier.fillMaxWidth().testTag("selection-list"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!favorites) item("round") { Column { round() } }
        if (editable) {
            item("summary") { SelectionSummary(plan, pairs) }
            item("toolbar") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text((if (favorites) "我的收藏" else "候选教学班") + " · ${results.size}",
                            Modifier.weight(1f), color = c.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Row(
                            Modifier.clip(RoundedCornerShape(12.dp)).background(c.accentSoft)
                                .bouncyClick(role = Role.Button, onClick = onAdd).heightIn(min = 42.dp)
                                .padding(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MenuIcon(MenuGlyph.ADD_COURSE, c.accent, 16.dp)
                            Text("手动添加", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = c.accent)
                        }
                    }
                    if (plan.candidates.isNotEmpty()) {
                        OutlinedTextField(
                            value = query, onValueChange = onQuery, singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("selection-query"),
                            placeholder = { Text("搜索课程名、教师、代码或教学班", fontSize = 14.sp, color = c.muted) },
                            shape = RoundedCornerShape(14.dp),
                            trailingIcon = if (query.isNotEmpty()) ({
                                TextButton(onClick = { onQuery("") }) { Text("清空") }
                            }) else null,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            SelectionChip("全部", category == null) { onCategory(null) }
                            SelectionCategory.entries.forEach { value ->
                                SelectionChip(value.label, value == category) { onCategory(value.takeUnless { it == category }) }
                            }
                            SelectionChip("只看预排", plannedOnly, onClick = onPlanned)
                        }
                    }
                }
            }
            if (results.isEmpty()) item("empty") {
                Column(Modifier.fillMaxWidth().background(c.surface, RoundedCornerShape(16.dp)).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val title = when {
                        filtered -> "没有符合条件的教学班"
                        favorites -> "还没有收藏"
                        else -> "清单还没有教学班"
                    }
                    Text(title, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    if (filtered) TextButton(onClick = onClear) { Text("清除筛选") }
                    else Text(if (favorites) "点教学班旁的星标，在这里对比备选方案。"
                        else "先按培养计划添加想上的课，再加入预排检查冲突。登录后可在余量监测中查看教学班并单独授权。手填课程不会自动加选。",
                        color = c.muted, fontSize = 13.sp, lineHeight = 20.sp)
                }
            }
            items(results, key = { "class-${it.id}" }) { item ->
                CandidateCard(item, conflicts.getValue(item.id), onChange, onEdit)
            }
            if (results.isNotEmpty()) item("disclaimer") {
                Text("清单仅存在本机，退出账号时清除。请在教务官网核对预选必修课、课表与余量，并自行完成选退课。",
                    color = c.muted, fontSize = 12.sp, lineHeight = 18.sp)
            }
        }
    }
}

@Composable
private fun CandidateCard(
    item: Candidate, conflicts: List<PlanConflict>, onChange: (Candidate) -> Unit, onEdit: (Candidate) -> Unit,
) {
    val c = LocalKbColors.current
    val course = item.course
    val tint = c.tintForCourse(course.name, LocalCourseColorOverrides.current)
    Column(
        Modifier.fillMaxWidth().background(c.surface, RoundedCornerShape(16.dp))
            .padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Box(Modifier.size(5.dp, 22.dp).background(tint.ink, CircleShape))
            Text(course.name, Modifier.weight(1f), fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold, color = c.text)
            StarButton(item) { onChange(item.copy(favorite = !item.favorite)) }
        }
        val details = listOf(course.code, course.section, course.teacher).filter { it.isNotBlank() }
        if (details.isNotEmpty()) Text(details.joinToString(" · "), fontSize = 14.sp, color = c.text)
        val creditText = course.credits?.let { "${SelectionCredits.format(it)} 学分" } ?: "学分待补"
        Text("${course.category.label} · ${course.part.label} · $creditText", fontSize = 13.sp, color = c.muted)
        if (course.meetings.isEmpty()) Text("上课时间待核对", color = c.muted, fontSize = 13.sp)
        course.meetings.forEach { Text(it.label, color = c.muted, fontSize = 13.sp, lineHeight = 19.sp) }
        ConflictHints(conflicts)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { onEdit(item) }) { Text("编辑") }
            Text(
                if (item.planned) "移出预排" else if (conflicts.any { it.sameCourse }) "换为此班" else "加入预排",
                Modifier.clip(RoundedCornerShape(12.dp)).background(if (item.planned) c.accentSoft else c.accent)
                    .bouncyClick(role = Role.Button) { onChange(item.copy(planned = !item.planned)) }
                    .padding(horizontal = 15.dp, vertical = 11.dp),
                fontSize = 14.sp, fontWeight = FontWeight.Bold, color = if (item.planned) c.accent else c.onAccent,
            )
        }
    }
}

@Composable
internal fun ConflictHints(conflicts: List<PlanConflict>) {
    val c = LocalKbColors.current
    conflicts.forEach { conflict ->
        val text = buildString {
            if (conflict.sameCourse) append("同一课程已排「${conflict.other.course.label}」，请核对教学班。")
            else append("与「${conflict.other.course.label}」时间冲突")
            for (overlap in conflict.overlaps) append("\n${overlap.label}")
        }
        Text(text, Modifier.fillMaxWidth().background(c.mustSoft, RoundedCornerShape(10.dp)).padding(10.dp),
            color = c.mustInk, fontSize = 13.sp, lineHeight = 19.sp)
    }
}

@Composable
private fun StarButton(item: Candidate, onClick: () -> Unit) {
    val c = LocalKbColors.current
    Box(
        Modifier.size(44.dp).clip(CircleShape).bouncyClick(role = Role.Button, onClick = onClick)
            .semantics {
                selected = item.favorite
                contentDescription = (if (item.favorite) "取消收藏" else "收藏") + item.course.label
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(23.dp)) {
            val path = Path()
            repeat(10) { i ->
                val r = size.minDimension * (if (i % 2 == 0) .46f else .235f)
                val angle = (i * 36 - 90) * Math.PI / 180
                val x = center.x + r * cos(angle).toFloat()
                val y = center.y + r * sin(angle).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            if (item.favorite) drawPath(path, c.accent)
            drawPath(path, if (item.favorite) c.accent else c.muted, style = Stroke(1.7.dp.toPx(), join = StrokeJoin.Round))
        }
    }
}
