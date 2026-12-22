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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Clock
import kotlinx.coroutines.delay
import top.nyqking.kb.AdditionGrant
import top.nyqking.kb.AutomaticWatch
import top.nyqking.kb.WatchReservations
import top.nyqking.kb.WatchFailure
import top.nyqking.kb.ClassReminders
import top.nyqking.kb.OfficialSection
import top.nyqking.kb.SchoolVacancyReader
import top.nyqking.kb.SelectionRound
import top.nyqking.kb.SelectionScope
import top.nyqking.kb.SelectionSnapshot
import top.nyqking.kb.SelectionStore
import top.nyqking.kb.VacancyGrant
import top.nyqking.kb.VacancyWatch
import top.nyqking.kb.WatchDisplay
import top.nyqking.kb.WatchGrant
import top.nyqking.kb.WatchJobs
import top.nyqking.kb.WatchNotifications
import top.nyqking.kb.WatchPhase

@Composable
internal fun OfficialSelectionPanel(
    scope: SelectionScope, grade: SelectionRound.Grade?, resumeCount: Int, clock: Clock,
    snapshot: SelectionSnapshot?, onRead: (SelectionSnapshot) -> Unit, onGrade: () -> Unit, onOfficial: () -> Unit,
    automaticWatch: (android.content.Context, AdditionGrant) -> AutomaticWatch = { context, grant ->
        AutomaticWatch.school(context, grant)
    },
) {
    val ctx = LocalContext.current
    val c = LocalKbColors.current
    val state by WatchJobs.display.collectAsState()
    val run = state?.takeIf { it.owner == scope }
    val reservations = remember(scope) { WatchReservations(ctx, demo = false) }
    var automatic by remember(snapshot, grade, run == null) { mutableStateOf(false) }
    var approvals by remember(snapshot, grade, run == null) { mutableStateOf(emptySet<String>()) }
    var reading by remember { mutableStateOf(false) }
    var targets by remember(snapshot, grade, run == null) { mutableStateOf(emptyList<OfficialSection>()) }
    var interval by remember(snapshot, grade, run == null) { mutableStateOf<Int?>(null) }
    var agreed by remember(snapshot, grade, run == null) { mutableStateOf(false) }
    var review by remember(snapshot, grade, run == null) { mutableStateOf<VacancyGrant?>(null) }
    var allowed by remember(resumeCount, run?.phase) { mutableStateOf(WatchNotifications.allowed(ctx)) }
    var error by remember(snapshot, run?.id) { mutableStateOf<String?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = WatchNotifications.allowed(ctx)
    }

    if (reading) SelectionReadWindow(scope, { reading = false }) { result ->
        reading = false
        if (result.scope == scope && SelectionStore.read(ctx, scope) != null) onRead(result)
    }
    val grant = review
    val adding = run?.automatic ?: automatic
    key(snapshot, grant, run?.id) {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (adding) "自动加选" else "只读",
                        Modifier.background(if (adding) c.mustSoft else c.accentSoft, RoundedCornerShape(9.dp)).padding(9.dp, 5.dp),
                        fontSize = 13.sp, color = if (adding) c.mustInk else c.accent, fontWeight = FontWeight.Bold)
                    ReadHeading(run?.phase?.title ?: when {
                        grant == null -> "教学班余量"
                        adding -> "逐班确认授权"
                        else -> "核对提醒任务"
                    })
                }
                ReadHint(if (adding) "通过校方预检后将直接加选指定班级，不再询问。仅限通识综合素养普通单班，绝不退换课。"
                    else "仅查询与提醒，不会提交选课或退换课。实际资格、冲突和结果请在官网核对。")
            }
            if (run != null) {
                item { LiveStatus(run, allowed, onOfficial) { allowed = WatchNotifications.allowed(ctx) } }
                items(run.rows) { row ->
                    ReadCard {
                        ReadHeading(row.target.course.label)
                        ReadHint(row.target.course.code + " · 查询 ${row.checks} 次")
                        Text(row.seats?.let { "上次余量 ${it.remaining} / ${it.capacity} · " }.orEmpty() + row.outcome.label,
                            color = c.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            } else if (grant != null) {
                item {
                    ReadCard {
                        ReadHeading(SelectionRound.TITLE)
                        ReadHint("${grant.grade.label} · 第一轮 · 每 ${grant.interval / 60} 分钟查一个班")
                        grant.items.forEach {
                            HorizontalDivider(color = c.divider)
                            SectionInfo(it)
                            if (automatic) {
                                val id = it.target.jxbId
                                val authorized = id in approvals
                                Row(Modifier.fillMaxWidth().toggleable(authorized, role = Role.Checkbox) { selected ->
                                    approvals = if (selected) approvals + id else approvals - id
                                }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(authorized, null)
                                    Text("授权自动加选「${it.target.course.label}」一次", Modifier.padding(start = 10.dp),
                                        color = c.text, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                        ReadHint(if (automatic) "首次检查在一个间隔后，授权最多 30 分钟。满员仅查询，结果不确定时停止，不会再次提交。已发送的请求无法撤回。"
                            else "首次刷新在一个间隔后。按顺序轮询，最多 30 分钟，发现余量只提醒一次。关闭本页后可通过常驻通知暂停或停止。")
                        ReadHint("系统休眠或后台限制可能导致延迟或中断。中断后不自动重启。")
                    }
                }
                item {
                    if (allowed) ReadAction(if (automatic) "确认授权并开始自动加选" else "授权并开始监测",
                        !automatic || approvals.size == grant.items.size) {
                        val current = SelectionStore.read(ctx, scope)
                        if (current?.grade != grant.grade || !grant.open(clock.instant())) {
                            error = "年级、账号或开放时间已变化，请重新查询。"
                        } else try {
                            val engine = if (automatic) {
                                grant.items.forEach { item ->
                                    reservations.problem(scope, item.target)?.let { throw WatchFailure(it) }
                                }
                                automaticWatch(ctx, AdditionGrant.authorize(grant, approvals))
                            } else VacancyWatch(grant, SchoolVacancyReader(ctx, grant))
                            if (!WatchJobs.start(ctx, engine)) {
                                allowed = WatchNotifications.allowed(ctx)
                                error = "未启动，请检查授权和现有任务。"
                            }
                        } catch (e: Exception) {
                            error = (e as? WatchFailure)?.block?.label ?: "授权范围或教学班信息不完整，请重新查询。"
                        }
                    }
                    TextButton({ review = null; approvals = emptySet(); error = null }) { Text("返回修改", color = c.accent) }
                }
            } else {
                item {
                    ReadCard {
                        ReadHeading(if (snapshot == null) "从教务官网读取" else "本次查询")
                        ReadHint(if (snapshot == null) "在只读窗口查询课程，展开目标教学班和完整已选，再点「读取结果」。之后可选择只提醒或逐班授权自动加选。"
                            else "仅显示本次实际查询的页面。重新查询会清空本页尚未启动的设置。")
                        ReadAction(if (snapshot == null) "打开只读查询" else "重新查询") { reading = true }
                        if (grade == null || grade == SelectionRound.Grade.OTHER)
                            SelectionChip("在清单中选择年级", false, onClick = onGrade)
                    }
                }
                if (snapshot != null) {
                    val selected = snapshot.chosen
                    item {
                        ReadCard {
                            ReadHeading("有余量时")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("只提醒我", "自动加选").forEachIndexed { index, label ->
                                    SelectionChip(label, automatic == (index == 1), Modifier.weight(1f)) {
                                        if (automatic != (index == 1)) {
                                            automatic = index == 1
                                            targets = emptyList()
                                            approvals = emptySet()
                                            agreed = false
                                            error = null
                                        }
                                    }
                                }
                            }
                            ReadHint(if (automatic) "请重新勾选目标班，下一步逐班授权。不会修改已有提醒任务。"
                                else "默认只提醒。有余量时，请本人到官网办理。")
                        }
                    }
                    val problem = when {
                        grade == null || grade == SelectionRound.Grade.OTHER -> "请先在选课清单选择实际年级。"
                        snapshot.grade.isNotEmpty() && snapshot.grade != grade.name.drop(1) -> "官网年级与本机设置不同。"
                        !snapshot.open -> "未核实当前可选状态，暂不启动监测。"
                        SelectionRound.status(clock.instant(), grade).phase != SelectionRound.Phase.OPEN -> "当前不在本年级第一轮可选时间。"
                        else -> null
                    }
                    item {
                        ReadCard {
                            ReadHeading("本人已选" + (selected?.let { " · ${it.size} 班" } ?: " · 未读取"))
                            if (selected == null) ReadHint("未收到已选列表，不代表尚未选课。")
                            else if (selected.isEmpty()) ReadHint("本次已选查询返回空列表，请以官网为准。")
                            selected.orEmpty().forEach {
                                ReadHint(listOf(it.label, it.time).filter(String::isNotBlank).joinToString(" · "))
                            }
                        }
                    }
                    item { ReadHeading("已展开教学班 · ${snapshot.sections.size}") }
                    items(snapshot.sections) { item ->
                        val exists = selected.orEmpty().any { it.section == item.target.jxbId || it.course == item.target.kchId }
                        val disabled = when {
                            exists -> "本人已选该课程"
                            item.seats == null -> "容量数据不完整"
                            item.request == null || item.request.course != item.target.kchId -> "查询参数不完整，只可查看"
                            problem != null -> problem
                            automatic -> reservations.problem(scope, item.target)?.label ?: AdditionGrant.reason(snapshot, item)
                            else -> null
                        }
                        val checked = item in targets
                        ReadCard {
                            Row(Modifier.fillMaxWidth().toggleable(checked, enabled = disabled == null, role = Role.Checkbox) {
                                targets = if (it) targets + item else targets - item
                            }, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) { SectionInfo(item) }
                                Checkbox(checked, null, enabled = disabled == null)
                            }
                            disabled?.let { ReadHint(it) }
                        }
                    }
                    if (snapshot.sections.isNotEmpty()) item {
                        ReadCard {
                            Row(Modifier.fillMaxWidth().toggleable(agreed, role = Role.Checkbox) { agreed = it },
                                verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(agreed, null)
                                Text(SelectionRound.TITLE, Modifier.padding(start = 10.dp), color = c.text, fontSize = 14.sp)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                WatchGrant.intervals.forEach { seconds ->
                                    SelectionChip("${seconds / 60} 分钟", interval == seconds, Modifier.weight(1f)) { interval = seconds }
                                }
                            }
                            ReadHint("按勾选顺序轮流查询，每个间隔只查一个班。有余量不代表符合选课条件。")
                            ReadAction("核对任务 · 已选 ${targets.size} 班",
                                problem == null && agreed && interval != null && targets.isNotEmpty()) {
                                val task = VacancyGrant(snapshot, checkNotNull(grade), targets, checkNotNull(interval))
                                try {
                                    if (automatic) AdditionGrant.validate(task)
                                    review = task
                                    error = null
                                } catch (e: Exception) {
                                    error = (e as? WatchFailure)?.block?.label ?: "请核对班级、时段和完整已选，不能同时授权同一门课的多个班。"
                                }
                            }
                            error?.let { Text(it, color = c.mustInk, fontSize = 14.sp) }
                        }
                    }
                    item { ReadHeading("已查询课程 · ${snapshot.courses.size}") }
                    if (snapshot.courses.isEmpty()) item { ReadHint("未读取到课程行，请在官网选择页签后点查询。") }
                    items(snapshot.courses) { ReadHint("${it.code} · ${it.name}") }
                }
            }
            if (!allowed && (grant != null || run?.phase == WatchPhase.PAUSED)) item {
                ReadHint("请允许常驻和结果通知。开启通知不会自动启动任务。")
                if (Build.VERSION.SDK_INT >= 33 && !ClassReminders.hasNotificationPermission(ctx)) {
                    ReadAction("允许通知") { permission.launch(Manifest.permission.POST_NOTIFICATIONS) }
                }
                TextButton({
                    runCatching { ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)) }
                }) { Text("系统通知设置", color = c.accent) }
            }
            if (grant != null) error?.let { message -> item { Text(message, color = c.mustInk, fontSize = 14.sp) } }
        }
    }
}

@Composable private fun LiveStatus(run: WatchDisplay, allowed: Boolean, onOfficial: () -> Unit, recheck: () -> Unit) {
    val ctx = LocalContext.current
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(run.phase) {
        while ((run.active || run.phase == WatchPhase.PAUSED) && now < run.endsAt) {
            delay(1_000)
            now = SystemClock.elapsedRealtime()
        }
    }
    ReadCard {
        ReadHeading(run.summary)
        ReadHint("每 ${run.interval / 60} 分钟查询一班 · 共查询 ${run.rows.sumOf { it.checks }} 次")
        if (run.active) {
            val wait = ((run.nextAt - now).coerceAtLeast(0) + 999) / 1000
            ReadHint(if (wait == 0L) "正在核验账号和教学班…" else "距离下次查询还有 $wait 秒")
        }
        if (now >= run.endsAt && run.phase == WatchPhase.PAUSED) ReadHint("本次授权已到期，请停止任务。")
        if (run.message.isNotBlank()) Text(run.message, color = LocalKbColors.current.mustInk, fontSize = 14.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (run.active) SelectionChip("暂停", true) { WatchJobs.finish(ctx, run.id, WatchPhase.PAUSED) }
            if (run.phase == WatchPhase.PAUSED && now < run.endsAt && allowed) SelectionChip("继续监测", true) {
                if (!WatchJobs.resume(ctx, run.id)) recheck()
            }
            if (run.phase == WatchPhase.DONE || run.phase == WatchPhase.STOPPED)
                SelectionChip("结束并清除任务", false) { if (WatchJobs.display.value?.id == run.id) WatchJobs.clear(ctx) }
            else SelectionChip("停止任务", false) { WatchJobs.finish(ctx, run.id, WatchPhase.STOPPED) }
        }
        if (!run.automatic || !run.active) ReadAction("到官网核对", click = onOfficial)
        else ReadHint("如需本人办理选课，请先暂停或停止。已发送的请求无法撤回。")
    }
}

@Composable private fun SectionInfo(item: OfficialSection) {
    val target = item.target
    ReadHeading(target.course.label)
    ReadHint(listOf(target.course.code, target.course.teacher, item.time, item.room).filter(String::isNotBlank).joinToString(" · "))
    item.seats?.let { Text("余量 ${it.remaining} / ${it.capacity}", color = LocalKbColors.current.accent, fontSize = 14.sp) }
}

@Composable private fun ReadCard(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().background(LocalKbColors.current.surface, RoundedCornerShape(18.dp)).padding(15.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp), content = content)
}

@Composable private fun ReadHeading(label: String) =
    Text(label, color = LocalKbColors.current.text, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 22.sp)

@Composable private fun ReadHint(label: String) =
    Text(label, color = LocalKbColors.current.muted, fontSize = 13.sp, lineHeight = 19.sp)

@Composable private fun ReadAction(label: String, enabled: Boolean = true, click: () -> Unit) {
    val c = LocalKbColors.current
    Button(click, modifier = Modifier.fillMaxWidth(), enabled = enabled, shape = RoundedCornerShape(13.dp),
        colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent,
            disabledContainerColor = c.surfaceSubtle, disabledContentColor = c.muted)) { Text(label) }
}
