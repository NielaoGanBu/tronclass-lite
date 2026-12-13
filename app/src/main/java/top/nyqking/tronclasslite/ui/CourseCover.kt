package top.nyqking.tronclasslite.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import top.nyqking.tronclasslite.data.Course

@Composable
internal fun CourseViewSwitch(grid: Boolean, onChange: (Boolean) -> Unit) {
    val p = LocalLiteColors.current
    val shape = RoundedCornerShape(999.dp)
    Row(Modifier.selectableGroup().clip(shape).background(p.card)) {
        listOf(false, true).forEach { tile ->
            val selected = grid == tile
            Box(
                modifier = Modifier
                    .clip(shape)
                    .background(if (selected) p.primary else Color.Transparent)
                    .selectable(selected, role = Role.RadioButton, onClick = { onChange(tile) })
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (tile) "方块" else "列表",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) p.onPrimary else p.ink,
                )
            }
        }
    }
}

/** 一本课程手册：沿用课程的矿石色，书脊、页签和轨道均在本地绘制。 */
@Composable
internal fun CourseCover(course: Course, onClick: () -> Unit) {
    val title = remember(course) { course.coverTitle() }
    val full = course.fullName.ifBlank { course.name }.ifBlank { title }
    val byline = course.instructors.joinToString("、").ifBlank { course.department }
    val tint = courseColorOf(course.id)
    val paper = lerp(tint, Color.Black, if (LocalLiteColors.current.dark) 0.40f else 0.19f)
    val ivory = Color(0xFFFFF5D9)
    Column(
        Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(17.dp))
            .springClickable(onClick = onClick)
            .semantics { role = Role.Button }
            .background(paper)
            .drawBehind {
                val w = size.width
                val orbit = Offset(w * 0.91f, w * 0.88f)
                drawRect(Color.Black.copy(alpha = 0.12f), size = Size(7.dp.toPx(), w))
                drawRect(ivory, Offset(17.dp.toPx(), 0f), Size(10.dp.toPx(), 12.dp.toPx()))
                repeat(5) { ring ->
                    drawCircle(
                        ivory.copy(alpha = 0.13f),
                        w * (0.21f + ring * 0.065f),
                        orbit,
                        style = Stroke(1.dp.toPx()),
                    )
                }
                drawCircle(ivory.copy(alpha = 0.74f), 3.dp.toPx(), Offset(w - 7.dp.toPx(), w * 0.67f))
            }
            .padding(start = 17.dp, end = 12.dp, top = 22.dp, bottom = 12.dp),
    ) {
        BasicText(
            text = title,
            modifier = Modifier.weight(1f).fillMaxWidth().clearAndSetSemantics { contentDescription = full },
            style = MaterialTheme.typography.titleLarge.copy(
                color = Color.White,
                fontWeight = FontWeight.Bold,
                lineHeight = 1.24.em,
            ),
            autoSize = CourseTitleSize,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = byline,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                color = ivory,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            LiteIconView(LiteIcon.ChevronRight, tint = ivory, size = 14.dp)
        }
    }
}

/** 先按真实字形试排，尽量避免末行落单；极长标题在 14sp 时由 BasicText 截断。 */
private data object CourseTitleSize : TextAutoSize {
    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        for (size in listOf(21.sp, 18.sp, 16.sp)) {
            val result = performLayout(constraints, text, size)
            val last = result.lineCount - 1
            if (last < 0 || result.hasVisualOverflow || result.isLineEllipsized(last)) continue
            if (last == 0 || text.length - result.getLineStart(last) > 1) return size
        }
        return 14.sp
    }
}
