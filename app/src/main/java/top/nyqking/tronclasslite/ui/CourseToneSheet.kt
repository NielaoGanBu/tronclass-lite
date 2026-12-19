package top.nyqking.tronclasslite.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import top.nyqking.tronclasslite.data.Course

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CourseToneSheet(app: AppState, course: Course, onDismiss: () -> Unit) {
    val p = LocalLiteColors.current
    val tones = LocalCourseTones.current
    val selected = tones.slot(course.id)
    var sorting by remember { mutableStateOf(false) }
    val custom = course.id in tones.overrides
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = p.raised,
        scrimColor = p.scrim,
        shape = RoundedCornerShape(topStart = LiteSize.sheet, topEnd = LiteSize.sheet),
    ) {
        if (sorting) {
            SectionOrderEditor(app.sectionOrder, app::updateSectionOrder) { sorting = false }
            return@ModalBottomSheet
        }
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("课程管理", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = p.ink)
                TextButton(onClick = onDismiss) { Text("完成") }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CourseGlyph(course.id, remember(course) { course.coverTitle() }, 56.dp)
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(
                        course.name.ifBlank { course.fullName }, color = p.ink,
                        style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    val mode = if (custom) "自选" else "默认"
                    Text("$mode · ${CourseToneSpecs[selected].label}", style = MaterialTheme.typography.bodySmall,
                        color = p.ink2)
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth().background(p.cardAlt, RoundedCornerShape(16.dp))) {
                TextButton(
                    modifier = Modifier.weight(1f),
                    onClick = { app.updateDisplay(app.display.togglePin(course.id)) },
                ) {
                    LiteIconView(LiteIcon.Thumbtack, p.primary, size = 16.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(if (course.id in app.display.pinned) "取消置顶" else "置顶课程")
                }
                TextButton(
                    modifier = Modifier.weight(1f),
                    onClick = {
                        app.updateDisplay(app.display.toggleHidden(course.id))
                        onDismiss()
                    },
                ) {
                    Text(if (course.id in app.display.hidden) "取消隐藏" else "隐藏课程", color = p.ink2)
                }
            }
            Spacer(Modifier.height(8.dp))
            TextButton(
                onClick = { sorting = true },
                modifier = Modifier.fillMaxWidth().background(p.cardAlt, RoundedCornerShape(16.dp)),
            ) {
                Text("卡片排序", Modifier.weight(1f), color = p.ink)
                Text("所有课程", style = MaterialTheme.typography.bodySmall, color = p.ink2)
                LiteIconView(LiteIcon.ChevronRight, p.ink2)
            }
            Spacer(Modifier.height(16.dp))
            Text("课程配色", style = MaterialTheme.typography.titleSmall, color = p.ink)
            Spacer(Modifier.height(8.dp))
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns = when {
                    maxWidth >= 240.dp -> 4
                    maxWidth >= 180.dp -> 3
                    else -> 2
                }
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (start in CourseToneSpecs.indices step columns) {
                        Row(Modifier.fillMaxWidth()) {
                            for (index in start until minOf(start + columns, CourseToneSpecs.size)) {
                                ToneOption(index, selected == index, Modifier.weight(1f)) {
                                    app.selectCourseTone(course.id, index)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            TextButton(
                onClick = { app.selectCourseTone(course.id, null) },
                enabled = custom,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("恢复默认")
            }
        }
    }
}

@Composable
private fun ToneOption(index: Int, selected: Boolean, modifier: Modifier, onSelect: () -> Unit) {
    val p = LocalLiteColors.current
    val spec = CourseToneSpecs[index]
    val tone = spec.currentTone()
    Column(
        modifier.clip(RoundedCornerShape(14.dp))
            .selectable(selected, role = Role.RadioButton, onClick = onSelect)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val ring = if (selected) Modifier.border(2.dp, tone.mark, CircleShape) else Modifier
        Box(
            Modifier.size(56.dp).then(ring).padding(4.dp).background(tone.mark, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) LiteIconView(LiteIcon.Check, if (p.dark) tone.wash1 else Color.White, size = 24.dp)
        }
        Spacer(Modifier.height(4.dp))
        Text(spec.label, style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) tone.mark else p.ink2)
    }
}

@Composable
private fun SectionOrderEditor(
    order: List<CourseSection>,
    onChange: (List<CourseSection>) -> Unit,
    onDone: () -> Unit,
) {
    val p = LocalLiteColors.current
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("卡片排序", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = p.ink)
            TextButton(onClick = onDone) { Text("完成") }
        }
        Text("每行三张，从左到右排列。调整后自动保存到当前账号的所有课程。",
            style = MaterialTheme.typography.bodySmall, color = p.ink2)
        Spacer(Modifier.height(12.dp))
        order.forEachIndexed { index, tile ->
            key(tile) {
                if (index == 3) Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth().background(p.cardAlt, RoundedCornerShape(14.dp))
                        .padding(start = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${index + 1}", color = p.ink2, style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.width(12.dp))
                    LiteIconView(tile.icon, p.primary)
                    Spacer(Modifier.width(10.dp))
                    Text(tile.label, Modifier.weight(1f), color = p.ink, style = MaterialTheme.typography.titleSmall)
                    for (delta in listOf(-1, 1)) {
                        val enabled = index + delta in order.indices
                        val action = if (delta < 0) "上移" else "下移"
                        IconButton(
                            enabled = enabled,
                            onClick = { onChange(order.moveSection(index, index + delta)) },
                            modifier = Modifier.semantics { contentDescription = action + tile.label },
                        ) {
                            LiteIconView(LiteIcon.ChevronDown, if (enabled) p.primary else p.ink2.copy(alpha = .3f),
                                modifier = Modifier.rotate(if (delta < 0) 180f else 0f))
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        }
        TextButton(
            onClick = { onChange(CourseSection.entries) },
            enabled = order != CourseSection.entries,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("恢复默认顺序") }
    }
}
