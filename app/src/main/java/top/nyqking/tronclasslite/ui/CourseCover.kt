package top.nyqking.tronclasslite.ui

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlin.math.hypot
import top.nyqking.tronclasslite.data.Course

@OptIn(ExperimentalSharedTransitionApi::class)
internal val LocalCoverTransition = compositionLocalOf<Pair<SharedTransitionScope, AnimatedVisibilityScope>?> { null }

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun Modifier.courseBounds(courseId: Long): Modifier {
    val (scope, visibility) = LocalCoverTransition.current ?: return this
    return with(scope) {
        this@courseBounds.sharedBounds(
            sharedContentState = rememberSharedContentState("cover:$courseId"),
            animatedVisibilityScope = visibility,
            boundsTransform = { _, _ -> spring(.82f, 420f) },
        )
    }
}

@Composable
internal fun CourseViewSwitch(grid: Boolean, onChange: (Boolean) -> Unit) {
    val p = LocalLiteColors.current
    val shape = RoundedCornerShape(999.dp)
    val offset = animateDpAsState(if (grid) 68.dp else 0.dp, spring(.74f, 360f), label = "course_view")
    Box(Modifier.selectableGroup().background(p.cardAlt, shape).padding(3.dp)) {
        Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(offset.value.roundToPx(), 0) }.size(68.dp, 34.dp).background(p.card, shape))
        Row {
            listOf(false, true).forEach { tile ->
                val selected = grid == tile
                val tint = if (selected) p.primary else p.ink2
                Row(
                    modifier = Modifier.size(68.dp, 34.dp).clip(shape)
                        .selectable(selected, role = Role.RadioButton, onClick = { if (!selected) onChange(tile) }),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LiteIconView(if (tile) LiteIcon.Grid else LiteIcon.List, tint, size = 16.dp)
                    Text(if (tile) "方块" else "列表", color = tint, fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
                }
            }
        }
    }
}

@Composable
internal fun CourseGlyph(courseId: Long, title: String, size: Dp = 40.dp) {
    val p = LocalLiteColors.current
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * .28f)).mineralCover(courseId, p, glyph = true),
        contentAlignment = Alignment.Center,
    ) {
        Text(title.firstOrNull { it.isLetter() }?.uppercase() ?: title.take(1), color = Color.White,
            fontSize = (size.value * .42f).sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** The same local artwork identifies a course in the list, library and detail header. */
internal fun Modifier.mineralCover(id: Long, p: LitePalette, glyph: Boolean = false) = drawWithCache {
    val w = size.width
    val h = size.height
    val tint = courseColorOf(id)
    val gradient = Brush.linearGradient(
        listOf(lerp(tint, Color.Black, if (p.dark) .40f else .10f),
            lerp(tint, Color.Black, if (p.dark) .58f else .36f)),
        end = Offset(h * .47f, h),
    )
    val highlight = Brush.verticalGradient(listOf(Color.White.copy(alpha = .10f), Color.Transparent), endY = h * .42f)
    val motif = Math.floorMod(id, 4L).toInt()
    val unit = if (glyph) w / 173f else 1.dp.toPx()
    val stroke = Stroke(unit.coerceAtLeast(1f))
    val ivory = p.ivory
    fun line(alpha: Float) = ivory.copy(alpha = alpha * if (p.dark) .8f else 1f)
    val ribbon = Path().apply {
        val x = (if (w > h) 20 else 17) * unit
        val y = (if (w > h) 16 else 14) * unit
        moveTo(x, 0f)
        lineTo(x + 10 * unit, 0f)
        lineTo(x + 10 * unit, y)
        lineTo(x + 5 * unit, y * .76f)
        lineTo(x, y)
        close()
    }
    val corner = Path().apply {
        moveTo(w - h * .55f, h)
        lineTo(w, h * .45f)
        lineTo(w, h)
        close()
    }
    onDrawBehind {
        drawRect(gradient)
        if (!glyph || w > 28.dp.toPx()) when (motif) {
            0 -> {
                val center = Offset(w - h * .09f, h * .88f)
                listOf(.18f, .16f, .14f, .11f, .08f).forEachIndexed { i, alpha ->
                    drawCircle(line(alpha), h * (.21f + i * .065f), center, style = stroke)
                }
                drawCircle(line(.8f), 3.5f * unit, Offset(w - 7 * unit, h * .67f))
            }
            1 -> {
                val step = 12 * unit
                val extent = h * .85f
                for (i in 0..(extent / step).toInt()) for (j in 0..(extent / step).toInt()) {
                    val dx = (i + .5f) * step
                    val dy = (j + .5f) * step
                    val strength = (1f - hypot(dx, dy) / extent).coerceAtLeast(0f)
                    drawCircle(line(.18f * strength), (.9f * unit).coerceAtLeast(.6f), Offset(w - dx, h - dy))
                }
            }
            2 -> clipPath(corner) {
                repeat(6) {
                    val offset = (it - 2.5f) * 28f * unit
                    drawLine(line(.08f), Offset(w + offset, h), Offset(w + offset - h, 0f), 10 * unit)
                }
            }
            3 -> repeat(4) {
                drawCircle(line(.14f), h * (.55f + it * .15f), Offset(w - 1.2f * h, 1.15f * h), style = stroke)
            }
        }
        if (!glyph) {
            drawRect(Color.Black.copy(alpha = .12f), size = Size(7 * unit, h))
            drawRect(Color.White.copy(alpha = .08f), Offset(7 * unit, 0f), Size(unit, h))
            drawPath(ribbon, ivory)
        }
        drawRect(highlight)
    }
}

/** 一本课程手册：沿用课程的矿石色，书脊、页签和轨道均在本地绘制。 */
@Composable
internal fun CourseCover(course: Course, onClick: () -> Unit) {
    val title = remember(course) { course.coverTitle() }
    val full = course.fullName.ifBlank { course.name }.ifBlank { title }
    val byline = course.instructors.joinToString("、").ifBlank { course.department }
    val p = LocalLiteColors.current
    val ivory = p.ivory
    Column(
        Modifier.courseBounds(course.id).fillMaxWidth().aspectRatio(1f)
            .clip(RoundedCornerShape(LiteSize.hero))
            .springClickable(pressedColor = Color.Black.copy(alpha = .06f), onClick = onClick)
            .semantics { role = Role.Button }
            .mineralCover(course.id, p)
            .padding(start = 17.dp, end = 12.dp, top = 22.dp, bottom = 12.dp),
    ) {
        BasicText(
            text = remember(title) { title.keepCoverGroups() },
            modifier = Modifier.weight(1f).fillMaxWidth().clearAndSetSemantics { contentDescription = full },
            style = MaterialTheme.typography.titleLarge.copy(
                color = Color.White,
                fontWeight = FontWeight.Bold,
                lineHeight = 1.24.em,
                shadow = Shadow(Color.Black.copy(alpha = .18f), Offset(0f, 1f), 2f),
            ),
            autoSize = CourseTitleSize,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.size(8.dp))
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
            if (last == 0 || text.text.substring(result.getLineStart(last)).count { it != '\u2060' } > 1) return size
        }
        return 14.sp
    }
}
