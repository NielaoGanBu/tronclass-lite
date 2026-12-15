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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
    val custom = course.id in tones.overrides
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = p.raised,
        scrimColor = p.scrim,
        shape = RoundedCornerShape(topStart = LiteSize.sheet, topEnd = LiteSize.sheet),
    ) {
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
