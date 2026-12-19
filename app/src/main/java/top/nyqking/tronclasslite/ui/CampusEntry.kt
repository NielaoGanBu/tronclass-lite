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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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

/** 今日页直接展示畅课的待办与点名状态，不额外查询服务器。 */
@Composable
internal fun ClassroomSummary(app: AppState) {
    if (app.user == null) return
    val p = LocalLiteColors.current
    val active = app.rollcalls.count { Fmt.attendanceBucket(it) == Fmt.AttendanceBucket.IN_PROGRESS }
    Row(
        Modifier.fillMaxWidth().padding(top = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        listOf(LiteTab.Rollcall, LiteTab.Tasks).forEach { tab ->
            val rollcall = tab == LiteTab.Rollcall
            val urgent = rollcall && active > 0
            val accent = if (urgent) p.signal else p.primary
            val value = when {
                urgent -> "$active 项进行中"
                rollcall && app.rollcallError != null -> "同步失败"
                rollcall && !app.hasLoadedRollcalls -> "正在同步"
                rollcall -> "暂无点名"
                app.todos.isNotEmpty() -> "${app.todos.size} 项待交"
                app.todoError != null -> "同步失败"
                app.loadingTodos -> "正在同步"
                else -> "暂无待交"
            }
            Row(
                Modifier.weight(1f).clip(RoundedCornerShape(LiteSize.card)).background(if (urgent) p.signalSoft else p.card)
                    .springClickable { app.tab = tab }
                    .semantics { role = Role.Button }
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(32.dp).background(if (urgent) p.raised else p.primarySoft, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) { LiteIconView(tab.icon, accent, size = 18.dp) }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (rollcall) "课堂签到" else "畅课作业", color = p.ink2, style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.height(2.dp))
                    Text(value, color = accent, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
