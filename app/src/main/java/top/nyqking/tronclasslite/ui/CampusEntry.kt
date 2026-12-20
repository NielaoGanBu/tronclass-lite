package top.nyqking.tronclasslite.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.nyqking.kb.Schedule
import top.nyqking.tronclasslite.R
import top.nyqking.tronclasslite.data.Course
import top.nyqking.tronclasslite.data.Fmt

@Composable
internal fun CampusMark(size: Dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(26))) {
        Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.matchParentSize())
        Image(
            painterResource(R.drawable.ic_launcher_foreground), null,
            Modifier.requiredSize(size * 1.42f),
        )
    }
}

/** 签到是所有一级页的即时操作。进行中时用件数和高对比色同时提示。 */
@Composable
internal fun RollcallShortcut(active: Int, compact: Boolean, onClick: () -> Unit) {
    val p = LocalLiteColors.current
    val live = active > 0
    val countFits = !compact || LocalDensity.current.fontScale <= 1.2f
    val ink = if (live) p.onSignal else p.primary
    Box(
        Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clip(CircleShape)
            .semantics {
                role = Role.Button
                contentDescription = if (live) "签到，$active 项进行中" else "签到"
            }
            .springClickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.background(if (live) p.signal else p.primarySoft, CircleShape)
                .padding(horizontal = if (compact) 9.dp else 12.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!compact) LiteIconView(LiteIcon.Radar, ink, size = 16.dp)
            Text("签到", color = ink, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            if (live && countFits) {
                Text(if (active > 9) "9+" else active.toString(), color = ink, style = MaterialTheme.typography.titleSmall)
            }
        }
    }
}

/** 分段就是标题，保留原来整页的滚动空间，也不引入第二个横向 Pager。 */
@Composable
internal fun StudySwitcher(current: LiteTab, onSelect: (LiteTab) -> Unit) {
    val p = LocalLiteColors.current
    Row(
        Modifier.padding(end = 8.dp).widthIn(max = 180.dp).fillMaxWidth()
            .background(p.cardAlt, RoundedCornerShape(14.dp)).padding(3.dp),
    ) {
        listOf(LiteTab.Tasks, LiteTab.Courses).forEach { item ->
            val checked = item == current
            Box(
                Modifier.weight(1f).heightIn(min = 38.dp).clip(RoundedCornerShape(11.dp))
                    .background(if (checked) p.raised else Color.Transparent)
                    .semantics {
                        role = Role.Tab
                        selected = checked
                    }
                    .springClickable { onSelect(item) },
                contentAlignment = Alignment.Center,
            ) {
                Text(item.label, color = if (checked) p.primary else p.ink2, maxLines = 1,
                    fontWeight = if (checked) FontWeight.Bold else FontWeight.Medium, fontSize = 15.sp)
            }
        }
    }
}

/** 今日页直接展示畅课的待办与点名状态，不额外查询服务器。 */
@Composable
internal fun ClassroomSummary(app: AppState) {
    if (app.user == null) return
    val p = LocalLiteColors.current
    val now = minuteClock()
    val active = app.rollcalls.filter { Fmt.attendanceBucket(it) == Fmt.AttendanceBucket.IN_PROGRESS }
    val next = remember(app.todos, now) { nextDeadline(app.todos, now) }
    Column(Modifier.fillMaxWidth().padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (active.isNotEmpty() || app.rollcallError != null) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(LiteSize.card)).background(p.signalSoft)
                    .springClickable { app.openRollcall() }.semantics { role = Role.Button }
                    .heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LiteIconView(LiteIcon.Radar, p.signal, size = 18.dp)
                Text("课堂签到", style = MaterialTheme.typography.titleSmall, color = p.ink)
                Text(active.firstOrNull()?.courseName.orEmpty(), modifier = Modifier.weight(1f),
                    color = p.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                Text(if (app.rollcallError != null) "同步失败" else "${active.size} 项进行中",
                    color = p.signal, style = MaterialTheme.typography.labelMedium)
                LiteIconView(LiteIcon.ChevronRight, p.signal, size = 14.dp)
            }
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(LiteSize.card)).background(p.card)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                listOf(LiteTab.Tasks, LiteTab.Courses).forEach { tab ->
                    val homework = tab == LiteTab.Tasks
                    val error = if (homework) app.todoError else app.courseError
                    val loading = if (homework) app.loadingTodos else app.loadingCourses
                    val value = when {
                        error != null -> "同步失败"
                        homework && app.todos.isNotEmpty() -> "${app.todos.size} 项待交"
                        !homework && app.courses.isNotEmpty() -> "${app.courses.size} 门课程"
                        loading -> "正在同步"
                        homework -> "暂无待交"
                        else -> "查看课程"
                    }
                    if (!homework) Spacer(Modifier.width(1.dp).height(32.dp).background(p.line))
                    Row(
                        Modifier.weight(1f).springClickable { app.tab = tab }.semantics { role = Role.Button }
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(Modifier.size(32.dp).background(p.primarySoft, RoundedCornerShape(10.dp)),
                            contentAlignment = Alignment.Center) { LiteIconView(tab.icon, p.primary, size = 18.dp) }
                        Column(Modifier.weight(1f)) {
                            Text(if (homework) "畅课作业" else "课程与课件", color = p.ink2,
                                style = MaterialTheme.typography.labelMedium, maxLines = 1)
                            Text(value, style = MaterialTheme.typography.titleSmall, color = p.primary,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            if (next != null) {
                val group = deadlineGroup(next.endTime, now)
                val urgent = group == DeadlineGroup.Urgent || group == DeadlineGroup.Overdue
                Spacer(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp).background(p.line))
                Row(
                    Modifier.fillMaxWidth().springClickable { app.openActivity(next.id, next.courseId, next.courseName) }
                        .semantics { role = Role.Button }.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text((if (group == DeadlineGroup.Overdue) "已逾期 " else "截止 ") + Fmt.shortDateTime(next.endTime),
                        color = if (urgent) p.signal else p.ink2, style = MaterialTheme.typography.labelMedium)
                    Text(next.title, Modifier.weight(1f), color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium)
                    LiteIconView(LiteIcon.ChevronRight, p.ink3, size = 15.dp)
                }
            }
        }
    }
}

@Composable
internal fun OfflineClassroom(tab: LiteTab, restoreFailed: Boolean, onSignIn: () -> Unit) {
    EmptyPlaceholder(
        icon = tab.icon,
        title = "${tab.label}需要学校会话",
        subtitle = if (restoreFailed) "联网后可重新验证。课表、考试和成绩仍可离线查看。"
            else "登录后即可同步课堂数据，已缓存的教务内容仍可查看。",
        actionLabel = if (restoreFailed) "重新验证" else "学校统一登录",
        onAction = onSignIn,
    )
}

/** 只做确定匹配，不能用封面缩写、前缀或模糊词把课表带进另一个教学班。 */
internal fun findClassroomCourse(slot: Schedule.Course, courses: List<Course>): Course? {
    if (slot.isCustom || slot.name.isBlank()) return null
    val sameName = courses.filter { course ->
        course.name.trim() == slot.name.trim() || course.fullName.trim() == slot.name.trim()
    }
    val match = sameName.singleOrNull() ?: return null
    if (slot.code.isNotBlank() && match.code.isNotBlank() && slot.code != match.code) return null
    if (slot.teacher.isNotBlank() && match.instructors.isNotEmpty()) {
        val listed = slot.teacher.split('、', ',', '，', ';', '；').map { it.trim() }
        if (match.instructors.none { it.trim() in listed }) return null
    }
    return match
}
