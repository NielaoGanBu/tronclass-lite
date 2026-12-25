package top.nyqking.kb.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.net.toUri
import java.time.Clock
import java.time.LocalDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import top.nyqking.kb.CampusSession
import top.nyqking.kb.Candidate
import top.nyqking.kb.CoursePart
import top.nyqking.kb.OfficialRoster
import top.nyqking.kb.SelectionCategory
import top.nyqking.kb.SelectionPlan
import top.nyqking.kb.SelectionRound
import top.nyqking.kb.SelectionScope
import top.nyqking.kb.SelectionStore
import top.nyqking.kb.SelectionSnapshot
import top.nyqking.kb.WatchJobs
import top.nyqking.kb.WatchPhase
import top.nyqking.kb.selectionWatchDemo

/** 一个与四栏 Pager 分离的完整工作区。返回编辑器时保留清单滚动位置和筛选条件。 */
@Composable
internal fun SelectionDialog(
    scope: SelectionScope?, demo: Boolean, offline: Boolean, foreground: Boolean, resumeCount: Int,
    allowWatchDemo: Boolean,
    onDismiss: () -> Unit,
) {
    val editor = remember { mutableStateOf<SelectionDraft?>(null) }
    Dialog(
        onDismissRequest = { if (editor.value != null) editor.value = null else onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false, decorFitsSystemWindows = false, securePolicy = SecureFlagPolicy.SecureOn,
        ),
    ) {
        SelectionScreen(scope, demo, offline, foreground, resumeCount, editor = editor,
            allowWatchDemo = allowWatchDemo, onDismiss = onDismiss)
    }
}

@Composable
internal fun SelectionScreen(
    scope: SelectionScope?,
    demo: Boolean,
    offline: Boolean,
    foreground: Boolean,
    resumeCount: Int,
    clock: Clock = Clock.systemUTC(),
    editor: MutableState<SelectionDraft?> = remember { mutableStateOf(null) },
    allowWatchDemo: Boolean = true,
    readRoster: suspend (Context, SelectionScope) -> OfficialRoster = CampusSession::officialRoster,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val c = LocalKbColors.current
    val initial = remember(scope) { scope?.let { SelectionStore.read(ctx, it) } }
    val editable = demo || initial != null
    val online = initial != null && !offline && !demo
    var plan by remember(scope) { mutableStateOf(initial ?: SelectionPlan()) }
    val simulation = selectionWatchDemo?.takeIf { allowWatchDemo && demo && scope == null && !offline }
    var snapshot by remember(scope, online) { mutableStateOf<SelectionSnapshot?>(null) }
    var page by remember(scope, simulation, online) {
        mutableIntStateOf(if (simulation?.hasRun == true || online && WatchJobs.display.value?.owner == scope) 3 else 0)
    }
    var web by remember { mutableStateOf<AcademicPage?>(null) }
    var official by remember(scope, online) { mutableStateOf(RosterState()) }
    var officialReads by remember(scope, online) { mutableIntStateOf(0) }
    LaunchedEffect(scope, online, officialReads) {
        if (scope == null || !online) return@LaunchedEffect
        official = official.copy(loading = true, failure = null)
        official = try {
            RosterState(readRoster(ctx.applicationContext, scope), loading = false)
        } catch (e: OfficialRoster.Failure) {
            official.copy(failure = e, loading = false)
        } catch (e: CancellationException) {
            // 账号在读取途中变化时，请求会被取消而本页可能仍在。
            if (currentCoroutineContext().isActive) official = official.copy(loading = false)
            throw e
        }
    }
    var error by remember { mutableStateOf<String?>(null) }
    var replace by remember { mutableStateOf<Candidate?>(null) }
    var remove by remember { mutableStateOf<Candidate?>(null) }
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<SelectionCategory?>(null) }
    var plannedOnly by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val jobs = rememberCoroutineScope()
    var part by remember { mutableStateOf(CoursePart.LONG) }
    var week by remember { mutableIntStateOf(1) }
    val schedule = remember(plan, part) { plan.timetable(part) }
    val conflicts = remember(plan) { plan.candidates.associate { it.id to plan.conflicts(it) } }
    val pairs = remember(plan) { plan.planned.sumOf { conflicts.getValue(it.id).size } / 2 }

    fun save(updated: SelectionPlan): Boolean {
        if (demo || (scope != null && editable && SelectionStore.save(ctx, scope, updated))) {
            plan = updated
            error = null
            return true
        }
        error = "当前账号不可用，请返回校园页重新验证。"
        return false
    }

    fun clearFilters() {
        query = ""
        category = null
        plannedOnly = false
    }

    fun put(item: Candidate, replaceClass: Boolean = false) {
        if (item.planned && !replaceClass && plan.alternatives(item).isNotEmpty()) {
            replace = item
            return
        }
        val wasNew = editor.value?.original == null
        if (!save(plan.put(item, replaceClass))) return
        if (editor.value != null) {
            editor.value = null
            if (page != 2) {
                if (wasNew || !item.course.matches(query, category) || (plannedOnly && !item.planned)) clearFilters()
                if (page == 1 && !item.favorite) page = 0
                if (wasNew) jobs.launch { listState.scrollToItem(if (page == 0) 1 else 0) }
            } else if (item.planned) {
                part = item.course.part
                val weeks = item.course.meetings.flatMap { it.weeks }
                if (week !in weeks) week = weeks.minOrNull() ?: part.weeks.first
            }
        }
    }

    fun publicLink(url: String) {
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
            .onFailure { error = "请使用可打开校方链接的浏览器或 PDF 阅读器。" }
    }

    fun manualSelection() {
        WatchJobs.display.value?.takeIf { it.owner == scope && it.active && it.automatic }?.let {
            WatchJobs.finish(ctx, it.id, WatchPhase.PAUSED, "已打开官网，自动加选已暂停")
        }
        web = AcademicPage.SELECTION
    }

    Column(
        Modifier.fillMaxSize().background(c.bg).statusBarsPadding().navigationBarsPadding().imePadding(),
    ) {
        val draft = editor.value
        if (draft != null) {
            SelectionEditor(
                initial = draft, plan = plan, onCancel = { editor.value = null },
                onSave = { put(it) }, onDelete = { remove = it },
            )
        } else {
            Row(
                Modifier.fillMaxWidth().padding(start = 6.dp, end = 16.dp, top = 6.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(
                    Modifier.size(44.dp).clip(CircleShape).bouncyClick(role = Role.Button, onClick = onDismiss)
                        .semantics { contentDescription = "返回校园" },
                    contentAlignment = Alignment.Center,
                ) { IconChevron(true, c.text, size = 23.dp) }
                Column(Modifier.weight(1f)) {
                    Text("自主选课", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = c.text)
                    Text(SelectionRound.TITLE, fontSize = 12.sp, lineHeight = 17.sp, color = c.muted)
                }
                if (online) {
                    Text("官网选课", Modifier.clip(RoundedCornerShape(14.dp)).background(c.accent)
                        .bouncyClick(role = Role.Button) { manualSelection() }
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                        color = c.onAccent, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
            }
            if (!online && page < 2) {
                val reason = when {
                    simulation != null -> "本机演示 · 关闭后清空预排，监测任务单独停止"
                    demo -> "演示模式 · 关闭后清空，不连接教务系统"
                    editable -> "离线模式 · 恢复学校登录后可打开官网"
                    else -> "请先从校园页验证学校账号，再使用个人清单。"
                }
                Text(reason, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = c.muted, fontSize = 13.sp)
            }
            if (editable) {
                JellySegmentedControl(
                    listOfNotNull("选课清单", "收藏", "预排课表", "余量监测".takeIf { online || simulation != null }), page,
                    onSelect = { target ->
                        if (target != page) {
                            page = target
                            clearFilters()
                            if (target < 2) jobs.launch { listState.scrollToItem(0) }
                            else if (target == 2 && plan.planned.isNotEmpty() && plan.planned.none { it.course.part == part }) {
                                part = plan.planned.first().course.part
                                week = part.weeks.first
                            }
                        }
                    },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            if (page == 3 && simulation != null) {
                simulation.Panel(resumeCount)
            } else if (page == 3 && scope != null && online) {
                OfficialSelectionPanel(scope, plan.grade, resumeCount, clock, snapshot,
                    onRead = { snapshot = it }, onGrade = {
                        page = 0
                        jobs.launch { listState.scrollToItem(0) }
                    }, onOfficial = ::manualSelection)
            } else if (page == 2) {
                SelectionSummary(plan, pairs, Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    page = 0
                    clearFilters()
                    plannedOnly = true
                    jobs.launch { listState.scrollToItem(1) }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CoursePart.entries.forEach { value ->
                        SelectionChip(value.label + " " + value.weeks.first + "–" + value.weeks.last + " 周",
                            part == value, Modifier.weight(1f)) {
                            if (part != value) { part = value; week = value.weeks.first }
                        }
                    }
                }
                WeekScreen(
                    schedule = schedule, week = week, now = LocalDateTime.ofInstant(clock.instant(), SelectionRound.zone),
                    weekRange = part.weeks, addLabel = "添加预排", onChangeWeek = { week = it },
                    onQuickAdd = { editor.value = SelectionDraft(part = part, planned = true) },
                    onAddAt = { editor.value = SelectionDraft.at(part, it) },
                    onOpenCourse = { slot, _ ->
                        plan.planned.find { it.id == slot.groupKey }?.let { editor.value = SelectionDraft.edit(it) }
                    },
                )
            } else {
                SelectionList(
                    plan = plan, editable = editable, favorites = page == 1, state = listState,
                    query = query, category = category, plannedOnly = plannedOnly,
                    onQuery = { query = it }, onCategory = { category = it }, onPlanned = { plannedOnly = !plannedOnly },
                    onClear = ::clearFilters, conflicts = conflicts, pairs = pairs,
                    onAdd = { editor.value = SelectionDraft(favorite = page == 1, category = category ?: SelectionCategory.OTHER) },
                    onChange = { put(it) }, onEdit = { editor.value = SelectionDraft.edit(it) },
                ) {
                    if (online) {
                        OfficialRosterCard(official, onRefresh = { officialReads++ }, onLogin = ::manualSelection)
                        Spacer(Modifier.height(10.dp))
                    }
                    SelectionRoundCard(
                        plan.grade, scope.takeIf { editable && !demo }, clock, foreground, resumeCount,
                        onGrade = { grade -> if (editable) save(plan.copy(grade = grade)) else plan = plan.copy(grade = grade) },
                        onNotice = { publicLink(SelectionRound.NOTICE) }, onGuide = { publicLink(SelectionRound.GUIDE) },
                        onPlan = if (online) ({ web = AcademicPage.PLAN }) else null,
                    )
                }
            }
        }
    }
    replace?.let { item ->
        val previous = plan.alternatives(item).joinToString("、") { it.course.label }
        SpringConfirmDialog(
            "更换预排教学班？", "「$previous」已在预排中。改为「${item.course.label}」后，原班仍保留在清单。此操作只影响本机。",
            "确认换班", onConfirm = { replace = null; put(item, replaceClass = true) }, onDismiss = { replace = null },
        )
    }
    remove?.let { item ->
        SpringConfirmDialog(
            "删除教学班？", "「${item.course.label}」将从本机清单、收藏和预排中移除。官网已选课程不受影响。",
            "删除", isDestructive = true,
            onConfirm = { remove = null; if (save(plan.delete(item.id))) editor.value = null },
            onDismiss = { remove = null },
        )
    }
    error?.let {
        SpringConfirmDialog("操作未完成", it, "知道了", onConfirm = { error = null }, onDismiss = { error = null })
    }
    web?.takeIf { online }?.let { page ->
        SchoolSignIn(academicPage = page, onAuthenticated = {}, onDismiss = {
            web = null
            // 可能刚重新登录或改过选课，关闭官网后重新读取。
            officialReads++
        })
    }
}
