package top.nyqking.kb.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.nyqking.kb.CalendarExport
import top.nyqking.kb.SCHOOL_ZONE
import top.nyqking.kb.Schedule
import top.nyqking.kb.ScheduleDiff

// ---------- 学期边界提示 ----------

/** 开学前、退改选周、学期结束后，提示用户更新一次课表；不需要提示时返回 null */
fun termNotice(schedule: Schedule, savedAt: Instant?, today: LocalDate): String? {
    val week = schedule.weekOf(today) ?: return null
    val savedDate = savedAt?.atZone(SCHOOL_ZONE)?.toLocalDate()
    return when {
        schedule.isAfterTerm(today) ->
            "这学期的课已经上完了。新学期课表在教务系统出来后，点这里更新一次。"
        week < 1 -> {
            val start = schedule.dateOf(1, 1) ?: return null
            val days = ChronoUnit.DAYS.between(today, start)
            val stale = savedDate == null || ChronoUnit.DAYS.between(savedDate, today) >= 3
            if (days <= 10 && stale) "还有 $days 天开学，开学前教务常会调整课表，点这里更新一下。" else null
        }
        week <= 2 -> {
            val weekStart = schedule.dateOf(week, 1) ?: return null
            if (savedDate == null || savedDate.isBefore(weekStart)) "第 $week 周正值退改选，课表可能有变，点这里更新一下。" else null
        }
        else -> null
    }
}

@Composable
fun TermNoticeCard(text: String, onClick: () -> Unit) {
    val colors = LocalKbColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.accentSoft)
            .border(1.dp, colors.accent.copy(alpha = 0.22f), RoundedCornerShape(16.dp))
            .bouncyClick(pressedScale = 0.97f, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            color = colors.accent,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(10.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(colors.accent)
                .padding(horizontal = 11.dp, vertical = 5.dp),
        ) {
            Text("更新", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = colors.onAccent)
        }
    }
}

// ---------- 更新课表后的变化 ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleChangesSheet(changes: List<ScheduleDiff.Change>, onDismiss: () -> Unit) {
    val colors = LocalKbColors.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface,
        contentColor = colors.text,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.border, width = 38.dp, height = 4.dp) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
        ) {
            Text("课表有 ${changes.size} 处变化", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = colors.text)
            Spacer(Modifier.height(3.dp))
            Text("和上次读取的课表相比，「不得翘课」标记已保留", fontSize = 12.sp, color = colors.muted)
            Spacer(Modifier.height(14.dp))
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                changes.groupBy { it.course }.forEach { (course, list) ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.surfaceSubtle)
                            .border(1.dp, colors.border, RoundedCornerShape(14.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(course, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.text)
                        list.forEach {
                            Text(it.text, fontSize = 12.5.sp, lineHeight = 17.sp, color = colors.muted, style = TabNumStyle)
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            SheetButton(text = "知道了", primary = true, onClick = onDismiss)
        }
    }
}

// ---------- 导出到日历 ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarExportSheet(onShowToast: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext
    val colors = LocalKbColors.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var synced by remember { mutableStateOf(CalendarExport.isSynced(app)) }

    fun runSync() {
        if (busy) return
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { CalendarExport.syncToSystem(app) } }
            busy = false
            result.onSuccess { n ->
                synced = true
                onShowToast("已写入系统日历「上理助手」，共 $n 次课。以后更新课表会自动同步。")
            }.onFailure { onShowToast("写入系统日历失败：${it.message ?: "未知错误"}") }
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (CalendarExport.hasPermission(app)) runSync() else onShowToast("没有日历权限，可以改用“导出 .ics 文件”。")
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface,
        contentColor = colors.text,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.border, width = 38.dp, height = 4.dp) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.accentSoft),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("31", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = colors.accent)
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("导出到日历", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = colors.text)
                    Text("整学期每一次课，已扣掉放假、算上调休补课", fontSize = 12.sp, color = colors.muted)
                }
            }
            Spacer(Modifier.height(4.dp))
            SheetButton(
                text = when {
                    busy -> "正在写入…"
                    synced -> "重新同步到系统日历"
                    else -> "同步到系统日历"
                },
                primary = true,
                onClick = {
                    if (CalendarExport.hasPermission(app)) runSync() else permLauncher.launch(CalendarExport.PERMISSIONS)
                },
            )
            Text(
                "放进单独的「上理助手」日历，不动你自己的日程；手表、日历小组件都能看到。",
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                color = colors.muted,
            )
            SheetButton(
                text = "导出 .ics 文件（发给电脑或别的日历 App）",
                primary = false,
                onClick = {
                    runCatching { context.startActivity(CalendarExport.icsShareIntent(app)) }
                        .onFailure { onShowToast("导出失败：${it.message ?: "未知错误"}") }
                },
            )
            if (synced) {
                Text(
                    text = "从系统日历移除",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.must,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .clip(RoundedCornerShape(8.dp))
                        .bouncyClick {
                            scope.launch {
                                withContext(Dispatchers.IO) { runCatching { CalendarExport.removeFromSystem(app) } }
                                synced = false
                                onShowToast("已从系统日历移除「上理助手」")
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
internal fun SheetButton(text: String, primary: Boolean, onClick: () -> Unit) {
    val colors = LocalKbColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (primary) colors.accent else colors.surfaceSubtle)
            .then(if (primary) Modifier else Modifier.border(1.dp, colors.border, RoundedCornerShape(14.dp)))
            .bouncyClick(pressedScale = 0.97f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (primary) colors.onAccent else colors.text,
        )
    }
}

@Composable
internal fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    accent: Color,
    track: Color,
) {
    val colors = LocalKbColors.current
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.text)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, fontSize = 11.5.sp, lineHeight = 16.sp, color = colors.muted)
        }
        Spacer(Modifier.width(10.dp))
        androidx.compose.material3.Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = androidx.compose.material3.SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = accent,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = track,
                uncheckedBorderColor = Color.Transparent,
            ),
        )
    }
}

@Composable
internal fun HintChip(text: String, color: Color, onClick: () -> Unit) {
    val colors = LocalKbColors.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surface)
            .border(1.dp, colors.border, RoundedCornerShape(10.dp))
            .bouncyClick(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(text, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = color)
    }
}
