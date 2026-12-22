package top.nyqking.kb.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Clock
import java.time.Instant
import kotlinx.coroutines.delay
import top.nyqking.kb.ClassReminders
import top.nyqking.kb.SelectionAlarms
import top.nyqking.kb.SelectionRound
import top.nyqking.kb.SelectionRound.Grade
import top.nyqking.kb.SelectionRound.Phase
import top.nyqking.kb.SelectionScope
import top.nyqking.kb.SelectionStore

@Composable
internal fun SelectionEntry(scope: SelectionScope?, now: Instant, opened: Boolean, onOpen: () -> Unit) {
    val ctx = LocalContext.current
    val grade = remember(scope, opened) { scope?.let { SelectionStore.read(ctx, it)?.grade } }
    val status = SelectionRound.status(now, grade)
    val label = when (status.phase) {
        Phase.BEFORE -> "未开始"
        Phase.PREVIEW -> "仅预览"
        Phase.CHOOSE_GRADE -> "选年级"
        Phase.WAITING -> "待开选"
        Phase.OPEN -> "按通知可选"
        Phase.NIGHT -> "夜间禁选"
        Phase.ENDED -> "首轮结束"
    }
    val detail = when (status.phase) {
        Phase.ENDED -> "2026–2027 学年第二学期 · 查看本地预排"
        Phase.OPEN -> "本时段至 ${SelectionRound.label(checkNotNull(status.until))} · 以官网为准"
        else -> status.next?.let { "下次开放 ${SelectionRound.label(it)} · 北京时间" } ?: "查看开选时间、清单与预排课表"
    }
    ToolRow(MenuGlyph.ADD_COURSE, "自主选课", detail, status = label, onClick = onOpen)
}

@Composable
internal fun SelectionChip(label: String, checked: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = LocalKbColors.current
    Box(
        modifier.clip(RoundedCornerShape(11.dp)).background(if (checked) c.accentSoft else c.surfaceSubtle)
            .bouncyClick(role = Role.Button, onClick = onClick).semantics { selected = checked }
            .heightIn(min = 37.dp).padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 13.sp, lineHeight = 18.sp, color = if (checked) c.accent else c.text,
            fontWeight = if (checked) FontWeight.Bold else FontWeight.Medium)
    }
}

@Composable
internal fun SelectionRoundCard(
    grade: Grade?,
    scope: SelectionScope?,
    clock: Clock,
    foreground: Boolean,
    resumeCount: Int,
    onGrade: (Grade) -> Unit,
    onNotice: () -> Unit,
    onGuide: () -> Unit,
    onPlan: (() -> Unit)?,
) {
    val c = LocalKbColors.current
    var now by remember(clock) { mutableStateOf(clock.instant()) }
    LaunchedEffect(clock, foreground) {
        if (!foreground) return@LaunchedEffect
        while (true) {
            now = clock.instant()
            delay(1_000L - now.toEpochMilli() % 1_000L + 10L)
        }
    }
    val status = SelectionRound.status(now, grade)
    var choose by remember(grade) { mutableStateOf(grade == null) }
    var showPlan by remember { mutableStateOf(false) }
    var showRules by remember { mutableStateOf(false) }
    val ended = status.phase == Phase.ENDED
    Column(
        Modifier.fillMaxWidth().background(c.surface, RoundedCornerShape(20.dp)).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("第一轮 · 北京时间", Modifier.weight(1f), fontSize = 13.sp, color = c.muted)
            if (!ended && grade != null) {
                SelectionChip("${grade.label} · 切换", choose) { choose = !choose }
            }
        }
        val headline = when (status.phase) {
            Phase.BEFORE -> "尚未开始预览"
            Phase.PREVIEW -> "预览中 · 仅可查看"
            Phase.CHOOSE_GRADE -> "选择年级查看开选时间"
            Phase.WAITING -> "等待开选"
            Phase.OPEN -> "按通知可选"
            Phase.NIGHT -> "夜间仅可查询和退课"
            Phase.ENDED -> "第一轮已结束"
        }
        Text(headline, color = c.text, fontSize = 21.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold)
        if (!ended && choose) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Grade.entries.forEach { option ->
                    SelectionChip(option.label, option == grade) { choose = false; onGrade(option) }
                }
            }
        }
        val detail = when (status.phase) {
            Phase.BEFORE -> "${SelectionRound.label(SelectionRound.preview.start)} 起可预览。"
            Phase.PREVIEW -> "至 ${SelectionRound.label(SelectionRound.preview.end)}，不可退改选。"
            Phase.CHOOSE_GRADE -> "按本人实际年级选择，其他年级按全校时段计算。"
            Phase.OPEN -> "本时段至 ${SelectionRound.label(checkNotNull(status.until))}，以教务系统为准。"
            Phase.ENDED -> "本页保留该学期的预排，后续轮次与新学期请查阅学校最新通知。"
            else -> null
        }
        if (detail != null) Text(detail, color = c.muted, fontSize = 13.sp, lineHeight = 19.sp)
        status.next?.let { opening ->
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text("距下次开选", color = c.muted, fontSize = 13.sp)
                Text(SelectionRound.countdown(now, opening), color = c.accent, style = TabNumStyle,
                    fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold)
            }
            if (scope != null) {
                OpeningSwitch(scope, grade, opening, resumeCount, clock)
            } else {
                Text("${SelectionRound.label(opening)} 开放", color = c.muted, fontSize = 13.sp)
            }
        }
        if (!ended) {
            Text("首轮限本年级本专业，先到先得。每日 23:00–次日 06:00 仅查询和退课。",
                fontSize = 12.sp, lineHeight = 18.sp, color = c.muted)
        }
        HorizontalDivider(color = c.divider)
        val width = LocalWindowInfo.current.containerSize.width
        val narrow = with(LocalDensity.current) { width.toDp() / fontScale < 310.dp }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, maxItemsInEachRow = if (narrow) 2 else 4) {
            LinkLabel("分段时间", Modifier.weight(1f)) { showRules = !showRules; showPlan = false }
            LinkLabel("培养计划", Modifier.weight(1f)) { showPlan = !showPlan; showRules = false }
            LinkLabel("校方通知", Modifier.weight(1f), onNotice)
            LinkLabel("操作指南", Modifier.weight(1f), onGuide)
        }
        if (showRules) {
            Text(
                "2026 年 12 月 · 北京时间\n仅预览　18 日 08:00 至 21 日 08:00\n" +
                    "2023、2026 级　21 日 12:30 至 22 日 11:00\n" +
                    "2024、2025 级　22 日 12:30 至 23 日 11:00\n" +
                    "所有年级　23 日 12:30 至 25 日 16:00",
                color = c.text, fontSize = 13.sp, lineHeight = 21.sp,
            )
        }
        if (showPlan) {
            Text("在教务首页进入「信息查询 → 教学计划执行查看」，勾选个人专业，打开「课程信息」。选择本页学年和学期后点「查询」。",
                color = c.text, fontSize = 13.sp, lineHeight = 20.sp)
            if (onPlan != null) LinkLabel("打开教务首页", onClick = onPlan)
        }
    }
}

@Composable
private fun LinkLabel(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.heightIn(min = 40.dp).bouncyClick(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, fontSize = 13.sp, color = LocalKbColors.current.accent, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun OpeningSwitch(scope: SelectionScope, grade: Grade?, opening: Instant, resumeCount: Int, clock: Clock) {
    val ctx = LocalContext.current
    val c = LocalKbColors.current
    var pending by remember(scope, grade, opening) { mutableStateOf<Instant?>(null) }
    var error by remember(scope, grade, opening) { mutableStateOf<String?>(null) }
    var armed by remember(scope, grade, opening, resumeCount) {
        mutableStateOf(SelectionStore.reminder(ctx, scope) == opening && SelectionAlarms.allowed(ctx))
    }
    val exact = remember(resumeCount) { SelectionAlarms.exact(ctx) }
    fun enable() {
        armed = SelectionStore.enable(ctx, scope, opening, clock.instant())
        error = when {
            armed -> null
            !SelectionAlarms.allowed(ctx) -> "未获通知授权，请开启系统通知后重试。"
            else -> "本次提醒未设置，请核对时间后重试。"
        }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (pending == opening) {
            if (granted) enable() else error = "未获通知授权，提醒仍关闭。"
        }
        pending = null
    }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        IconBell(c.accent, filled = armed)
        Column(Modifier.weight(1f)) {
            Text("开选提醒 · 仅这一次", fontSize = 14.sp, color = c.text, fontWeight = FontWeight.SemiBold)
            Text(SelectionRound.label(opening), color = c.muted, fontSize = 13.sp, style = TabNumStyle)
        }
        Switch(
            checked = armed, enabled = pending == null,
            modifier = Modifier.semantics { contentDescription = "开选提醒" },
            onCheckedChange = { checked ->
                error = null
                if (!checked) {
                    SelectionStore.disable(ctx, scope)
                    armed = false
                } else if (Build.VERSION.SDK_INT >= 33 && !ClassReminders.hasNotificationPermission(ctx)) {
                    pending = opening
                    launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else enable()
            },
        )
    }
    if (armed) Text(
        if (exact) "切换年级、换号或退出将取消提醒。" else "未授权精确闹钟，系统可能延迟通知。换年级或退出会取消。",
        color = c.muted, fontSize = 12.sp, lineHeight = 17.sp,
    )
    error?.let {
        Text(it, color = c.mustInk, fontSize = 13.sp)
        if (!SelectionAlarms.allowed(ctx)) TextButton(onClick = {
            runCatching {
                ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
            }.onFailure { error = "请在系统设置中允许上理助手发送通知。" }
        }) { Text("通知设置") }
    }
}
