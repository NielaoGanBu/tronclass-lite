package top.nyqking.kb.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import top.nyqking.kb.ClassReminders
import top.nyqking.kb.SampleRegistrar
import top.nyqking.kb.SelectionRound
import top.nyqking.kb.WatchDemo
import top.nyqking.kb.WatchDisplay
import top.nyqking.kb.WatchGrant
import top.nyqking.kb.WatchNotifications
import top.nyqking.kb.WatchOutcome
import top.nyqking.kb.WatchPhase
import top.nyqking.kb.WatchTarget

@Composable
internal fun WatchDemoPanel(resumeCount: Int) {
    val ctx = LocalContext.current
    val state by WatchDemo.display.collectAsState()
    val c = LocalKbColors.current
    var review by remember(state == null) { mutableStateOf<WatchGrant?>(null) }
    var allowed by remember(resumeCount, state?.phase) { mutableStateOf(WatchNotifications.allowed(ctx)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = WatchNotifications.allowed(ctx)
    }
    var term by remember(state == null) { mutableStateOf(false) }
    var picked by remember(state == null) { mutableStateOf(emptyList<WatchTarget>()) }
    var interval by remember(state == null) { mutableStateOf<Int?>(null) }
    key(review, state == null) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val run = state?.takeIf { it.owner == null }
            val grant = review
            val title = run?.phase?.title ?: if (grant == null) "有余量时自动选课" else "核对授权范围"
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("本机演示", Modifier.background(c.accentSoft, RoundedCornerShape(9.dp))
                    .padding(horizontal = 9.dp, vertical = 5.dp), color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(title, color = c.text, fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold)
            }
            Hint("仅使用合成数据，不连接教务系统。模拟时间为 12 月 22 日 13:00 起，2024 级第一轮。")
            if (run != null) {
                RunDetails(run, allowed) { allowed = WatchNotifications.allowed(ctx) }
            } else if (grant != null) {
                CardGroup {
                    Heading(SelectionRound.TITLE)
                    Hint("演示账号 · 第一轮 · 每 ${grant.intervalSeconds / 60} 分钟查询一个班")
                    grant.targets.forEach {
                        HorizontalDivider(color = c.divider)
                        ClassInfo(it)
                    }
                }
                CardGroup {
                    Heading("本次授权最多 30 分钟")
                    Hint("只监测上面的教学班。发现余量并通过校验后，每班自动模拟提交一次，不再询问。满员只查询，绝不退换课。")
                    Hint("若结果不明，只核对一次已选并暂停。关掉此页面后可从通知暂停或停止，系统中断后不会自行重启。")
                }
                if (allowed) Action("授权并开始模拟") {
                    if (!WatchDemo.start(ctx, grant)) allowed = WatchNotifications.allowed(ctx)
                }
                TextButton({ review = null }, Modifier.fillMaxWidth()) { Text("返回修改", color = c.accent) }
            } else {
                CardGroup {
                    Choice(term, { term = !term }) { Heading(SelectionRound.TITLE) }
                    HorizontalDivider(color = c.divider)
                    SampleRegistrar.catalog.forEachIndexed { index, target ->
                        val selected = target in picked
                        Choice(selected, { picked = if (selected) picked - target else picked + target }) {
                            ClassInfo(target)
                            Text(SampleRegistrar.scenarios[index], color = c.accent, fontSize = 13.sp, lineHeight = 19.sp)
                        }
                    }
                }
                CardGroup {
                    Heading("监测间隔")
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WatchGrant.intervals.forEach { seconds ->
                            SelectionChip("${seconds / 60} 分钟", interval == seconds, Modifier.weight(1f)) { interval = seconds }
                        }
                    }
                    Hint("按勾选顺序轮流查询，每次一个班。最多运行 30 分钟。")
                }
                val problem = WatchGrant.problem(picked)
                if (problem != null && picked.isNotEmpty()) Hint(problem, warning = true)
                Action("核对任务 · 已选 ${picked.size} 班", term && interval != null && problem == null) {
                    review = WatchGrant(SampleRegistrar.identity, picked, checkNotNull(interval))
                }
                if (!term || interval == null || picked.isEmpty()) Hint("请勾选学期和教学班，并选择监测间隔。")
            }
            if (!allowed && (grant != null || run?.phase == WatchPhase.PAUSED)) {
                Hint("请允许常驻通知和结果通知，再回到此页启动。授权通知不会自动启动任务。", warning = true)
                if (Build.VERSION.SDK_INT >= 33 && !ClassReminders.hasNotificationPermission(ctx)) {
                    Action("允许通知") { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                }
                TextButton({
                    runCatching { ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)) }
                }) { Text("系统通知设置", color = c.accent) }
            }
        }
    }
}

@Composable
private fun RunDetails(run: WatchDisplay, allowed: Boolean, recheck: () -> Unit) {
    val ctx = LocalContext.current
    val c = LocalKbColors.current
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(run.id, run.phase) {
        while (run.active || run.phase == WatchPhase.PAUSED) {
            now = SystemClock.elapsedRealtime()
            if (now >= run.endsAt) break
            delay(1_000)
        }
    }
    CardGroup {
        Heading(run.summary)
        Hint("每 ${run.interval / 60} 分钟查一班 · 共查询 ${run.rows.sumOf { it.checks }} 次")
        if (run.active || run.phase == WatchPhase.PAUSED) {
            val remaining = ((run.endsAt - now).coerceAtLeast(0) + 59_999) / 60_000
            val delay = ((run.nextAt - now).coerceAtLeast(0) + 999) / 1_000
            val next = if (!run.active) "等待手动恢复" else if (delay > 0) "下次查询还有 $delay 秒" else "正在核验"
            Hint(if (remaining > 0) "$next · 授权剩余约 $remaining 分钟" else "授权已到期，请停止任务")
        }
        if (run.message.isNotEmpty()) Hint(run.message, warning = true)
        if (run.active || run.phase == WatchPhase.PAUSED || run.phase == WatchPhase.BLOCKED) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (run.active) SelectionChip("暂停", true) { WatchDemo.finish(ctx, run.id, WatchPhase.PAUSED) }
                if (run.phase == WatchPhase.PAUSED && allowed && now < run.endsAt) SelectionChip("继续监测", true) {
                    if (!WatchDemo.resume(ctx, run.id)) recheck()
                }
                SelectionChip("停止任务", false) { WatchDemo.finish(ctx, run.id, WatchPhase.STOPPED) }
            }
        }
    }
    run.rows.forEach { row ->
        CardGroup {
            ClassInfo(row.target)
            val seats = row.seats?.let { "上次余量 ${it.remaining} / ${it.capacity} · " }.orEmpty()
            Text("$seats${row.outcome.label}", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 21.sp,
                color = if (row.outcome == WatchOutcome.UNCERTAIN) c.mustInk else c.accent)
        }
    }
    if (run.phase == WatchPhase.STOPPED || run.phase == WatchPhase.DONE) {
        Action("重置演示") { WatchDemo.clear(ctx) }
    } else if (run.phase == WatchPhase.BLOCKED) {
        Hint("本次授权已冻结，不会重试。停止后可重置演示。")
    } else Hint("后台可能受系统限制。退出演示将结束任务，关闭本页不影响运行。")
}

@Composable private fun CardGroup(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().background(LocalKbColors.current.surface, RoundedCornerShape(18.dp)).padding(15.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp), content = content)
}

@Composable private fun Choice(checked: Boolean, toggle: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalKbColors.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).toggleable(checked, role = Role.Checkbox) { toggle() }
        .padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp), content = content)
        Checkbox(checked, null, colors = CheckboxDefaults.colors(checkedColor = c.accent, uncheckedColor = c.muted))
    }
}

@Composable private fun ClassInfo(target: WatchTarget) {
    Heading(target.course.label)
    Hint("${target.course.code} · ${target.course.teacher} · ${target.course.meetings.single().label}")
}

@Composable private fun Heading(label: String) {
    Text(label, color = LocalKbColors.current.text, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 22.sp)
}

@Composable private fun Hint(label: String, warning: Boolean = false) {
    val c = LocalKbColors.current
    Text(label, color = if (warning) c.mustInk else c.muted, fontSize = 13.sp, lineHeight = 19.sp)
}

@Composable private fun Action(label: String, enabled: Boolean = true, click: () -> Unit) {
    val c = LocalKbColors.current
    Button(click, modifier = Modifier.fillMaxWidth(), enabled = enabled, shape = RoundedCornerShape(13.dp),
        colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent,
            disabledContainerColor = c.surfaceSubtle, disabledContentColor = c.muted)) {
        Text(label, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 4.dp))
    }
}
