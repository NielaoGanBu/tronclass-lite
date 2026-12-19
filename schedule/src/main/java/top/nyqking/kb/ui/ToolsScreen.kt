package top.nyqking.kb.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale
import top.nyqking.kb.AgendaItem
import top.nyqking.kb.GpaSummary
import top.nyqking.kb.Schedule
import top.nyqking.kb.schoolTime

/** 「工具」页每张卡片要显示的实时状态，由调用方从本机数据算好 */
data class ToolsState(
    val gpa: GpaSummary?,
    val friendCount: Int,
)

/** 与课堂同级的校园工具分页。 */
@Composable
fun ToolsScreen(
    schedule: Schedule,
    now: ZonedDateTime,
    agenda: List<AgendaItem>,
    state: ToolsState,
    onOpenExams: () -> Unit,
    onOpenGrades: () -> Unit,
    onOpenAgenda: () -> Unit,
    onOpenFreeRooms: () -> Unit,
    onOpenCompare: () -> Unit,
    onOpenShare: () -> Unit,
    onOpenHolidays: () -> Unit,
) {
    val colors = LocalKbColors.current
    val schoolDate = now.schoolTime().toLocalDate()

    val exam = remember(schedule, now) { examCard(schedule, now) }
    val openTasks = remember(agenda) { agenda.filter { it.kind == AgendaItem.Kind.TASK && !it.done }.sortedBy { it.dueAt } }
    val nextOff = remember(schedule, schoolDate) {
        (0L..150L).asSequence().map { schoolDate.plusDays(it) }.firstOrNull { schedule.calendar[it]?.off == true }
    }

    Box(Modifier.fillMaxSize()) {
        ElasticOverscrollBox(Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
            ) {
                Spacer(Modifier.height(12.dp))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ElasticCard(index = 0, totalCount = 5) {
                        Box {
                            ToolCard(
                                glyph = MenuGlyph.EXAM,
                                title = "考试安排",
                                stat = exam.first,
                                sub = exam.second,
                                urgent = exam.third,
                                height = 132.dp,
                                onClick = onOpenExams,
                            )
                        }
                    }
                    ElasticCard(index = 1, totalCount = 5) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.weight(1f)) {
                                val gpa = state.gpa
                                ToolCard(
                                    glyph = MenuGlyph.GRADES,
                                    title = "成绩与 GPA",
                                    stat = gpa?.let { String.format(Locale.US, "%.2f", it.weightedGpa) } ?: "查成绩",
                                    sub = gpa?.let { "满绩 4.5 · ${trimCredits(it.passedCredits)} 学分 · ${it.courseCount} 门" } ?: "查看成绩与绩点试算",
                                    statSize = if (gpa != null) 30.sp else 22.sp,
                                    height = 138.dp,
                                    onClick = onOpenGrades,
                                )
                            }
                            Box(Modifier.weight(1f)) {
                                ToolCard(
                                    glyph = MenuGlyph.TASK,
                                    title = "个人待办",
                                    stat = if (openTasks.isEmpty()) "没有待办" else "${openTasks.size} 项",
                                    sub = openTasks.firstOrNull()?.let { "最近：${it.title} · ${countdownLabel(now.toLocalDateTime(), it.dueAt)}" } ?: "记录日程和截止时间",
                                    statSize = if (openTasks.isEmpty()) 22.sp else 30.sp,
                                    height = 138.dp,
                                    onClick = onOpenAgenda,
                                )
                            }
                        }
                    }
                    ElasticCard(index = 2, totalCount = 5) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.weight(1f)) {
                                ToolCard(
                                    glyph = MenuGlyph.FREE_ROOM,
                                    title = "空教室",
                                    stat = "查空教室",
                                    sub = "按日期和节次查询",
                                    statSize = 22.sp,
                                    height = 138.dp,
                                    onClick = onOpenFreeRooms,
                                )
                            }
                            Box(Modifier.weight(1f)) {
                                ToolCard(
                                    glyph = MenuGlyph.COMPARE,
                                    title = "和同学对比",
                                    stat = if (state.friendCount > 0) "${state.friendCount} 位" else "导入同学",
                                    sub = "找出共同空闲时间",
                                    statSize = if (state.friendCount > 0) 30.sp else 22.sp,
                                    height = 138.dp,
                                    onClick = onOpenCompare,
                                )
                            }
                        }
                    }
                    ElasticCard(index = 3, totalCount = 5) {
                        Box {
                            ToolCard(
                                glyph = MenuGlyph.SHARE,
                                title = "分享与锁屏壁纸",
                                stat = "把课表做成壁纸",
                                sub = "也可以生成链接，同学不用登录就能看",
                                statSize = 22.sp,
                                height = 116.dp,
                                onClick = onOpenShare,
                            )
                        }
                    }
                    if (schedule.isUsst) ElasticCard(index = 4, totalCount = 5) {
                        Box {
                            val off = nextOff
                            val days = off?.let { ChronoUnit.DAYS.between(schoolDate, it) }
                            ToolCard(
                                glyph = MenuGlyph.HOLIDAY,
                                title = "放假与调休",
                                stat = when {
                                    off == null -> "近期没有放假"
                                    days == 0L -> "${schedule.calendar[off]?.name?.ifBlank { null } ?: "放假"} · 今天"
                                    else -> "${schedule.calendar[off]?.name?.ifBlank { null } ?: "放假"} · 还有 $days 天"
                                },
                                sub = off?.let { "${it.withWeekday()} 起 · 以学校通知为准" } ?: "校历每 12 小时自动更新，调休会直接改到课表上",
                                statSize = 22.sp,
                                height = 116.dp,
                                onClick = onOpenHolidays,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

private fun trimCredits(v: Double): String = if (v % 1.0 == 0.0) v.toInt().toString() else v.toString()

/** 考试卡片：（大字，小字，是否 7 天内要考） */
private fun examCard(schedule: Schedule, now: ZonedDateTime): Triple<String, String, Boolean> {
    if (!schedule.examsKnown) return Triple("没读到", "上次更新课表时没读到考试信息，点开重新读取", false)
    val upcoming = schedule.upcomingExams(now.toInstant())
    val next = upcoming.firstOrNull { it.startAt != null }
    val pending = upcoming.filter { it.startAt == null }
    return when {
        next != null -> {
            val start = checkNotNull(next.startInstant).atZone(now.zone)
            val days = ChronoUnit.DAYS.between(now.toLocalDate(), start.toLocalDate())
            val stat = when (days) {
                0L -> "今天 ${start.toLocalTime().hm()}"
                1L -> "明天 ${start.toLocalTime().hm()}"
                else -> "还有 $days 天"
            }
            val sub = listOfNotNull(
                next.name,
                "${start.toLocalDate().withWeekday()} ${start.toLocalTime().hm()}",
                next.room.takeIf { it.isNotBlank() },
            ).joinToString(" · ") + if (pending.isNotEmpty()) "；另有 ${pending.size} 门待公布" else ""
            Triple(stat, sub, days <= 7)
        }
        pending.isNotEmpty() -> Triple("${pending.size} 门待公布", pending.take(3).joinToString("、") { it.name } + " · 时间和考场还没公布", false)
        schedule.exams.isEmpty() -> Triple("还没排考试", "教务排好后会出现在这里，并自动提醒", false)
        else -> Triple("都考完了", "这学期的考试已经结束", false)
    }
}

@Composable
private fun ToolCard(
    glyph: MenuGlyph,
    title: String,
    stat: String,
    sub: String,
    height: Dp,
    onClick: () -> Unit,
    statSize: TextUnit = 30.sp,
    urgent: Boolean = false,
) {
    val colors = LocalKbColors.current
    val shape = RoundedCornerShape(18.dp)
    val tint = if (urgent) colors.must else colors.accent
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = height)
            .clip(shape)
            .background(if (urgent) colors.mustSoft else colors.surface)
            .border(1.dp, if (urgent) colors.mustBorder else colors.border, shape)
            .bouncyClick(pressedScale = 0.965f, role = Role.Button, onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(tint.copy(alpha = if (colors.dark) 0.18f else 0.1f)),
                contentAlignment = Alignment.Center,
            ) { MenuIcon(glyph, tint) }
            Spacer(Modifier.width(9.dp))
            Text(title, fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Column(Modifier.padding(top = 8.dp)) {
            Text(
                stat,
                fontSize = statSize,
                lineHeight = statSize * 1.15f,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp,
                color = if (urgent) colors.mustInk else colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TabNumStyle,
            )
            Spacer(Modifier.height(4.dp))
            Text(sub, fontSize = 12.sp, lineHeight = 16.sp, color = colors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
