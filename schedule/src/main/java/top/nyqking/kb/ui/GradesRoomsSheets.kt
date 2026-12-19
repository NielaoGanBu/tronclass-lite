package top.nyqking.kb.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.nyqking.kb.BuildConfig
import top.nyqking.kb.CampusSession
import top.nyqking.kb.FreeRoom
import top.nyqking.kb.GradesMath
import top.nyqking.kb.GradesStore
import top.nyqking.kb.Schedule
import top.nyqking.kb.ScheduleAccount
import top.nyqking.kb.ScheduleApi
import top.nyqking.kb.UsstPortal
import top.nyqking.kb.WhatIfItem

// ---------------- #2 成绩查询与上理 GPA 速算 + 试算器 ----------------

@Composable
fun GradesSheet(
    initialUsername: String,
    onShowToast: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val app = LocalContext.current.applicationContext
    val colors = LocalKbColors.current
    val scope = rememberCoroutineScope()

    var saved by remember { mutableStateOf(GradesStore.load(app)) }
    var showAuth by remember { mutableStateOf(saved == null) }
    var signIn by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    var selectedTerm by remember { mutableStateOf("ALL") }
    var showSim by remember { mutableStateOf(false) }
    var simItems by remember { mutableStateOf<List<WhatIfItem>>(emptyList()) }
    var simName by remember { mutableStateOf("") }
    var simCredit by remember { mutableStateOf("3.0") }
    var simScore by remember { mutableStateOf("90") }

    val items = saved?.items.orEmpty()
    val terms = remember(items) {
        items.map { it.termKey to it.termLabel }.distinctBy { it.first }
    }
    val visible = remember(items, selectedTerm) {
        if (selectedTerm == "ALL") items else items.filter { it.termKey == selectedTerm }
    }
    val baseSummary = remember(visible) { GradesMath.summarize(visible) }
    val simSummary = remember(visible, simItems) { GradesMath.summarize(visible, simItems) }

    fun fetchNow(demo: Boolean = false, retried: Boolean = false) {
        if (loading) return
        val account = initialUsername
        scope.launch {
            loading = true
            error = null
            try {
                val updated = if (demo) {
                    withContext(Dispatchers.IO) { ScheduleAccount.saveGrades(app, account, ScheduleApi.demoGrades(app)) }
                } else {
                    CampusSession.grades(app, account, retried)
                }
                saved = updated
                showAuth = false
                if (updated.newCount > 0) onShowToast("有 ${updated.newCount} 门新出分课程！")
                else onShowToast("成绩已同步，共 ${updated.items.size} 门课")
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: UsstPortal.SignInRequired) {
                if (retried) error = "教务会话尚未建立，请重新认证" else signIn = true
            } catch (e: ScheduleApi.Rejected) {
                error = e.message ?: "查询失败"
            } catch (_: Exception) {
                error = "网络异常，暂时无法拉取成绩"
            } finally {
                loading = false
            }
        }
    }

    if (signIn) SchoolSignIn(
        onAuthenticated = { signIn = false; fetchNow(retried = true) },
        onDismiss = { signIn = false },
    )
    KbSheet(onDismiss) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Text("成绩与 GPA 速算", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = colors.text)
                Text("绩点用教务给的值（满绩 4.5），按学分加权；只存在本机", fontSize = 12.sp, color = colors.muted)
            }
            if (saved != null) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(colors.accentSoft)
                        .bouncyClick(pressedScale = 0.92f) { showAuth = !showAuth }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        if (showAuth) "收起" else "刷新成绩",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.accent,
                    )
                }
            }
        }

        if (showAuth) {
            Spacer(Modifier.height(14.dp))
            AcademicQueryButton(initialUsername, loading, error, "同步成绩单") { demo -> fetchNow(demo) }
        }

        if (items.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            // 顶部 GPA 旗舰深曜石大卡
            val shownSummary = if (simItems.isNotEmpty()) simSummary else baseSummary
            val delta = simSummary.weightedGpa - baseSummary.weightedGpa
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xFF151C2E), Color(0xFF0C101B)),
                        ),
                    )
                    .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(20.dp))
                    .padding(18.dp),
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (selectedTerm == "ALL") "累计加权 GPA" else "本学期 GPA",
                            fontSize = 12.sp,
                            color = Color(0xFF9BA8C2),
                        )
                        if (simItems.isNotEmpty()) {
                            val sign = if (delta >= 0) "+" else ""
                            Text(
                                "试算中 ($sign${String.format(Locale.US, "%.3f", delta)})",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (delta >= 0) Color(0xFF6EE7B7) else Color(0xFFFDA4AF),
                                style = TabNumStyle,
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            String.format(Locale.US, "%.3f", shownSummary.weightedGpa),
                            fontSize = 38.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            style = TabNumStyle,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "/ 4.5",
                            fontSize = 14.sp,
                            color = Color(0xFF7D8BA6),
                            modifier = Modifier.padding(bottom = 6.dp),
                            style = TabNumStyle,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text("已获学分 ${shownSummary.passedCredits}", fontSize = 12.sp, color = Color(0xFFCBD5E1), style = TabNumStyle)
                        Text("共 ${shownSummary.courseCount} 门课", fontSize = 12.sp, color = Color(0xFF9BA8C2), style = TabNumStyle)
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            // 学期筛选 + 试算器入口
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TermChip("全部学期", selectedTerm == "ALL") { selectedTerm = "ALL" }
                terms.forEach { (key, label) ->
                    TermChip(label, selectedTerm == key) { selectedTerm = key }
                }
                TermChip(if (showSim) "收起试算器" else "＋ 绩点试算", showSim, accentHighlight = true) { showSim = !showSim }
            }

            // 轻量 GPA 试算器
            if (showSim) {
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(colors.surfaceSubtle)
                        .border(1.dp, colors.border, RoundedCornerShape(16.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("假设成绩试算（不影响真实成绩单）", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = colors.text)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.weight(1.4f)) { KbField(simName, { simName = it.take(18) }, "假设课程名") }
                        Box(Modifier.weight(0.8f)) { KbField(simCredit, { simCredit = it.take(5) }, "学分") }
                        Box(Modifier.weight(0.8f)) { KbField(simScore, { simScore = it.take(5) }, "分数") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f)) {
                            SheetButton("加入试算", primary = true) {
                                val cr = simCredit.toDoubleOrNull() ?: 0.0
                                val sc = simScore.toDoubleOrNull() ?: -1.0
                                if (cr <= 0.0 || sc !in 0.0..100.0) {
                                    onShowToast("请填写有效学分和 0–100 分数")
                                } else {
                                    simItems = simItems + WhatIfItem(
                                        id = UUID.randomUUID().toString(),
                                        name = simName.trim().ifBlank { "假设课程 ${simItems.size + 1}" },
                                        credit = cr,
                                        expectedScore = sc,
                                    )
                                    simName = ""
                                }
                            }
                        }
                        if (simItems.isNotEmpty()) {
                            Box(Modifier.weight(0.7f)) {
                                SheetButton("清空", primary = false) { simItems = emptyList() }
                            }
                        }
                    }
                    simItems.forEach { s ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "假设 · ${s.name}（${s.credit} 学分 · ${s.expectedScore.toInt()} 分 → ${GradesMath.usstGpa(s.expectedScore)}）",
                                fontSize = 12.sp,
                                color = colors.accent,
                                style = TabNumStyle,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "移除",
                                fontSize = 12.sp,
                                color = colors.muted,
                                modifier = Modifier.bouncyClick { simItems = simItems.filterNot { it.id == s.id } }.padding(horizontal = 6.dp),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            // 成绩列表
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                visible.forEach { g ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.surfaceSubtle)
                            .border(1.dp, if (g.isNew) colors.accent.copy(alpha = 0.45f) else colors.border, RoundedCornerShape(14.dp))
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(g.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.text)
                                if (g.isNew) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(colors.accentSoft)
                                            .padding(horizontal = 6.dp, vertical = 1.dp),
                                    ) {
                                        Text("新出分", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = colors.accent)
                                    }
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                listOfNotNull(
                                    "${g.credit} 学分",
                                    g.nature.takeIf { it.isNotBlank() },
                                    if (selectedTerm == "ALL") g.termLabel else null,
                                ).joinToString(" · "),
                                fontSize = 11.5.sp,
                                color = colors.muted,
                                style = TabNumStyle,
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                g.scoreText.ifBlank { "—" },
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (!g.passed) colors.must else if ((g.scoreNum ?: 0.0) >= 90.0) colors.accent else colors.text,
                                style = TabNumStyle,
                            )
                            g.gpa?.let {
                                Text("绩点 $it", fontSize = 11.sp, color = colors.muted, style = TabNumStyle)
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------- #3 空教室速查（找自习室） ----------------

private data class SectionPreset(val label: String, val sections: List<Int>)

private val SECTION_PRESETS = listOf(
    SectionPreset("1–2 节", listOf(1, 2)),
    SectionPreset("3–5 节", listOf(3, 4, 5)),
    SectionPreset("6–7 节", listOf(6, 7)),
    SectionPreset("8–10 节", listOf(8, 9, 10)),
    SectionPreset("晚 11–13", listOf(11, 12, 13)),
)

@Composable
fun FreeRoomsSheet(
    schedule: Schedule,
    today: LocalDate,
    initialUsername: String,
    onShowToast: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalKbColors.current
    val scope = rememberCoroutineScope()
    val app = LocalContext.current.applicationContext

    var week by remember { mutableIntStateOf((schedule.weekOf(today) ?: 1).coerceIn(1, schedule.maxWeek)) }
    var day by remember { mutableIntStateOf(today.dayOfWeek.value) }
    var presetIdx by remember { mutableIntStateOf(2) }
    var signIn by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var rooms by remember { mutableStateOf<List<FreeRoom>?>(null) }
    var selectedBuilding by remember { mutableStateOf("全部") }

    androidx.compose.runtime.LaunchedEffect(week, day, presetIdx) {
        rooms = null
        selectedBuilding = "全部"
        error = null
    }
    val buildings = remember(rooms) {
        val bs = rooms.orEmpty().map { it.building }.distinct()
        listOf("全部") + bs
    }
    val filtered = remember(rooms, selectedBuilding) {
        val list = rooms.orEmpty()
        if (selectedBuilding == "全部") list else list.filter { it.building == selectedBuilding }
    }

    fun query(demo: Boolean = false, retried: Boolean = false) {
        if (loading) return
        val queryKey = Triple(week, day, presetIdx)
        scope.launch {
            loading = true
            error = null
            try {
                val res = if (demo) withContext(Dispatchers.IO) { ScheduleApi.demoFreeRooms(app) }
                else CampusSession.rooms(app, initialUsername, week, day, SECTION_PRESETS[presetIdx].sections, retried)
                if (queryKey != Triple(week, day, presetIdx)) return@launch
                rooms = res
                selectedBuilding = "全部"
                if (res.isEmpty()) onShowToast("这个时段没有查到空闲教室")
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: UsstPortal.SignInRequired) {
                if (retried) error = "教务会话尚未建立，请重新认证" else signIn = true
            } catch (e: ScheduleApi.Rejected) {
                error = e.message ?: "查询失败"
            } catch (_: Exception) {
                error = "网络异常，暂时无法查询空教室"
            } finally {
                loading = false
            }
        }
    }

    if (signIn) SchoolSignIn(
        onAuthenticated = { signIn = false; query(retried = true) },
        onDismiss = { signIn = false },
    )
    KbSheet(onDismiss) {
        Text("空教室速查", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = colors.text)
        Spacer(Modifier.height(3.dp))
        Text("按课表所在校区查询。选择周次、星期和节次后，使用校方会话直连教务。", fontSize = 12.sp, color = colors.muted)
        Spacer(Modifier.height(14.dp))

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TermChip("第 $week 周", true) { week = if (week < schedule.maxWeek) week + 1 else 1 }
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                for (d in 1..7) {
                    TermChip(Schedule.DAY_NAMES[d], day == d) { day = d }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SECTION_PRESETS.forEachIndexed { idx, p ->
                TermChip(p.label, presetIdx == idx) { presetIdx = idx }
            }
        }

        Spacer(Modifier.height(12.dp))
        AcademicQueryButton(initialUsername, loading, error, "查询空闲教室") { demo -> query(demo) }

        if (rooms != null) {
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                buildings.forEach { b ->
                    TermChip(b, selectedBuilding == b) { selectedBuilding = b }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text("找到 ${filtered.size} 间空闲教室", fontSize = 12.sp, color = colors.muted, style = TabNumStyle)
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                filtered.forEach { room ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.surfaceSubtle)
                            .border(1.dp, colors.border, RoundedCornerShape(12.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text(room.name, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = colors.text)
                            Text(
                                listOfNotNull(room.building, room.type.takeIf { it.isNotBlank() }).joinToString(" · "),
                                fontSize = 11.5.sp,
                                color = colors.muted,
                            )
                        }
                        if (room.seats > 0) {
                            Text("${room.seats} 座", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = colors.accent, style = TabNumStyle)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TermChip(label: String, selected: Boolean, accentHighlight: Boolean = false, onClick: () -> Unit) {
    val colors = LocalKbColors.current
    val bg = when {
        selected -> colors.accent
        accentHighlight -> colors.accentSoft
        else -> colors.surfaceSubtle
    }
    val ink = when {
        selected -> colors.onAccent
        accentHighlight -> colors.accent
        else -> colors.text
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(1.dp, if (selected) colors.accent else colors.border, RoundedCornerShape(999.dp))
            .bouncyClick(pressedScale = 0.93f, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ink, style = TabNumStyle)
    }
}

@Composable
private fun AcademicQueryButton(
    account: String,
    loading: Boolean,
    error: String?,
    label: String,
    onSubmit: (demo: Boolean) -> Unit,
) {
    val demo = BuildConfig.DEBUG && account.isBlank()
    if (error != null) {
        Text(error, fontSize = 13.sp, color = LocalKbColors.current.must)
        Spacer(Modifier.height(8.dp))
    }
    SheetButton(if (loading) "正在连接教务…" else if (demo) "演示数据" else label, primary = true) {
        if (!loading) onSubmit(demo)
    }
}
