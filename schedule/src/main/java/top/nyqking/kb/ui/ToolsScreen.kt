package top.nyqking.kb.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale
import top.nyqking.kb.AgendaItem
import top.nyqking.kb.GpaSummary
import top.nyqking.kb.Schedule
import top.nyqking.kb.schoolTime

/** 「校园」页的教务摘要，由调用方从本机数据算好 */
data class ToolsState(
    val gpa: GpaSummary?,
    val friendCount: Int,
)

/** 按宿舍、考试和教务用途组织，直接操作，不再经过工具目录。 */
@Composable
fun ToolsScreen(
    dormCard: @Composable () -> Unit,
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
    selection: @Composable () -> Unit = {},
) {
    val schoolDate = now.schoolTime().toLocalDate()

    val exam = remember(schedule, now) { examCard(schedule, now) }
    val openTasks = remember(agenda) { agenda.filter { it.kind == AgendaItem.Kind.TASK && !it.done }.sortedBy { it.dueAt } }
    val nextOff = remember(schedule, schoolDate) {
        (0L..150L).asSequence().map { schoolDate.plusDays(it) }.firstOrNull { schedule.calendar[it]?.off == true }
    }

    val colors = LocalKbColors.current
    val compact = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 660
    val gpa = state.gpa
    val offDays = nextOff?.let { ChronoUnit.DAYS.between(schoolDate, it) }
    val holiday = when {
        nextOff == null -> "近期没有放假"
        offDays == 0L -> "${schedule.calendar[nextOff]?.name?.ifBlank { null } ?: "放假"} · 今天"
        else -> "${schedule.calendar[nextOff]?.name?.ifBlank { null } ?: "放假"} · ${nextOff.withWeekday()} 起"
    }

    ElasticOverscrollBox(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp),
        ) {
            ElasticCard(index = 0, totalCount = 5) { dormCard() }
            ElasticCard(index = 1, totalCount = 5) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!compact) Text("考试与教务", modifier = Modifier.padding(top = 10.dp), color = colors.text,
                        fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    ToolRow(
                        glyph = MenuGlyph.EXAM, title = "考试安排", detail = exam.second,
                        status = exam.first, urgent = exam.third, onClick = onOpenExams,
                    )
                    selection()
                }
            }
            ElasticCard(index = 2, totalCount = 5) {
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ToolTile(
                        glyph = MenuGlyph.GRADES, title = "成绩与 GPA", modifier = Modifier.weight(1f).fillMaxHeight(),
                        detail = gpa?.let { String.format(Locale.CHINA, "绩点 %.2f · %s 学分", it.weightedGpa, trimCredits(it.passedCredits)) }
                            ?: "查成绩与绩点试算",
                        onClick = onOpenGrades,
                    )
                    ToolTile(
                        glyph = MenuGlyph.FREE_ROOM, title = "空教室", modifier = Modifier.weight(1f).fillMaxHeight(),
                        detail = "按日期和节次查询", onClick = onOpenFreeRooms,
                    )
                }
            }
            ElasticCard(index = 3, totalCount = 5) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!compact) Text("日程与分享", modifier = Modifier.padding(top = 10.dp), color = colors.text,
                        fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ToolTile(
                            glyph = MenuGlyph.TASK, title = "个人待办", modifier = Modifier.weight(1f).fillMaxHeight(),
                            detail = openTasks.firstOrNull()?.let {
                                "${openTasks.size} 项 · ${countdownLabel(now.toLocalDateTime(), it.dueAt)}"
                            } ?: "记录日程和截止时间",
                            onClick = onOpenAgenda,
                        )
                        ToolTile(
                            glyph = MenuGlyph.COMPARE, title = "和同学对比", modifier = Modifier.weight(1f).fillMaxHeight(),
                            detail = if (state.friendCount > 0) "已导入 ${state.friendCount} 位同学" else "找共同空闲时间",
                            onClick = onOpenCompare,
                        )
                    }
                }
            }
            ElasticCard(index = 4, totalCount = 5) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colors.surface)) {
                    ToolRow(MenuGlyph.SHARE, "分享与锁屏壁纸", "生成课表链接、二维码或壁纸", onClick = onOpenShare)
                    if (schedule.isUsst) {
                        HorizontalDivider(Modifier.padding(start = 56.dp), color = colors.divider)
                        ToolRow(MenuGlyph.HOLIDAY, "放假与调休", holiday, onClick = onOpenHolidays)
                    }
                }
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
private fun ToolTile(
    glyph: MenuGlyph,
    title: String,
    detail: String,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val c = LocalKbColors.current
    val shape = RoundedCornerShape(KbShape.card)
    Column(
        modifier.heightIn(min = 76.dp).clip(shape).background(c.surface)
            .bouncyClick(pressedScale = .97f, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(30.dp).background(c.accentSoft, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                MenuIcon(glyph, c.accent)
            }
            Text(title, color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp)
        }
        Text(detail, color = c.muted, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun ToolRow(
    glyph: MenuGlyph,
    title: String,
    detail: String,
    status: String? = null,
    urgent: Boolean = false,
    onClick: () -> Unit,
) {
    val c = LocalKbColors.current
    val tint = if (urgent) c.mustInk else c.accent
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(if (urgent) c.mustSoft else c.surface)
            .bouncyClick(pressedScale = .98f, role = Role.Button, onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        Box(
            Modifier.size(30.dp).background(if (urgent) c.must.copy(alpha = .09f) else c.accentSoft, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) { MenuIcon(glyph, tint) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp, modifier = Modifier.weight(1f))
                if (status != null) Text(status, color = tint, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 20.sp, style = TabNumStyle)
            }
            Text(detail, color = c.muted, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        IconChevron(left = false, color = c.muted, size = 12.dp)
    }
}
