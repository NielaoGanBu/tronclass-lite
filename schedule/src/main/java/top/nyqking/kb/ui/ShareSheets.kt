package top.nyqking.kb.ui

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDateTime
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.nyqking.kb.AgendaItem
import top.nyqking.kb.FreeTime
import top.nyqking.kb.Friends
import top.nyqking.kb.Schedule
import top.nyqking.kb.ShareCodec
import top.nyqking.kb.ShareImage
import top.nyqking.kb.schoolTime

private const val PREFS = "share"
private const val KEY_NAME = "nickname"

// ---------------- 分享课表 ----------------

/**
 * 分享课表：整周 / 将来某一天（图片或链接），整学期（链接或二维码，给同学对比空闲）。
 * [initialScope] 0 整周，1 某一天，2 整学期。
 */
@Composable
fun ShareSheet(
    schedule: Schedule,
    agenda: List<AgendaItem>,
    now: ZonedDateTime,
    initialScope: Int = 0,
    onShowToast: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext
    val colors = LocalKbColors.current
    val prefs = remember { app.getSharedPreferences(PREFS, 0) }
    val today = now.toLocalDate()

    var scope by remember { mutableIntStateOf(initialScope) }
    var week by remember { mutableIntStateOf(schedule.currentDisplayWeek(now.schoolTime().toLocalDate())) }
    var day by remember { mutableStateOf(today.plusDays(1)) }
    var name by remember { mutableStateOf(prefs.getString(KEY_NAME, "").orEmpty()) }
    var wallpaperDark by remember { mutableStateOf(colors.dark) }
    var picking by remember { mutableStateOf(false) }
    var qrLink by remember { mutableStateOf<String?>(null) }

    fun saveName() = prefs.edit().putString(KEY_NAME, name.trim()).apply()

    val title = when (scope) {
        0 -> "第 $week 周"
        1 -> "${day.md()} ${Schedule.DAY_NAMES[day.dayOfWeek.value]}"
        3 -> "第 $week 周锁屏壁纸"
        else -> "整学期课表"
    }

    fun payload() = when (scope) {
        0, 3 -> {
            val view = schedule.weekView(week)
            val from = schedule.dateOf(week, 1) ?: error("还没读到开学日期")
            ShareCodec.occurrences(schedule, agenda, from, from.plusDays(view.columns - 1L), name.trim(), "第 $week 周 · 北京时间", agendaZone = now.zone)
        }
        1 -> ShareCodec.occurrences(schedule, agenda, day, day, name.trim(), "$title · ${now.zone.id}", zone = now.zone)
        else -> ShareCodec.courses(schedule, name.trim())
    }

    // 画图要几百毫秒，放到后台线程，面板先弹出来
    val preview by produceState<android.graphics.Bitmap?>(null, scope, week, day, name, wallpaperDark, now.zone) {
        value = null
        value = withContext(Dispatchers.Default) {
            runCatching {
                when (scope) {
                    0 -> ShareImage.week(app, schedule, week, name.trim())
                    1 -> ShareImage.day(schedule, agenda, day, name.trim(), now.zone)
                    3 -> ShareImage.wallpaper(app, schedule, week, wallpaperDark, name.trim())
                    else -> null
                }
            }.getOrNull()
        }
    }

    KbSheet(onDismiss) {
        Text("分享与锁屏壁纸", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = colors.text)
        Spacer(Modifier.height(3.dp))
        Text("分享链接直接携带课表不经过服务器；也可一键生成 9:20 课表锁屏壁纸存入相册。", fontSize = 12.sp, lineHeight = 17.sp, color = colors.muted)
        Spacer(Modifier.height(14.dp))
        JellySegmentedControl(
            options = listOf("整周", "某一天", "整学期", "锁屏壁纸"),
            selectedIndex = scope,
            onSelect = { scope = it },
            accentActive = true,
        )
        Spacer(Modifier.height(10.dp))
        when (scope) {
            0, 3 -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircleStep("‹", enabled = week > 1) { week-- }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("第 $week 周", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = colors.text, style = TabNumStyle)
                        val first = schedule.dateOf(week, 1)
                        if (first != null) Text("${first.md()} 起 · 北京时间", fontSize = 11.5.sp, color = colors.muted, style = TabNumStyle)
                    }
                    CircleStep("›", enabled = week < schedule.maxWeek) { week++ }
                }
                if (scope == 3) {
                    Spacer(Modifier.height(10.dp))
                    JellySegmentedControl(
                        options = listOf("曜石暗黑壁纸", "冷白瑞士壁纸"),
                        selectedIndex = if (wallpaperDark) 0 else 1,
                        onSelect = { wallpaperDark = it == 0 },
                        accentActive = false,
                    )
                }
            }
            1 -> FormPicker("日期", "${day.md()} ${Schedule.DAY_NAMES[day.dayOfWeek.value]}") { picking = true }
            else -> Text(
                "发给同学后，对方用上理助手打开就能导入，在「和同学对比空闲」里找出你们都没课的时间。",
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = colors.muted,
            )
        }
        Spacer(Modifier.height(10.dp))
        KbField(name, { name = it.take(12) }, "你的昵称（可不填，会显示在图片/壁纸里）")

        if (scope != 2) {
            Spacer(Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (scope == 3) 340.dp else 300.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(colors.surfaceSubtle)
                    .border(1.dp, colors.border, RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = preview
                if (bmp == null) {
                    Text("正在生成预览…", fontSize = 12.5.sp, color = colors.muted)
                } else {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "分享图片预览",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().height(if (scope == 3) 340.dp else 300.dp).padding(8.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (scope == 3) {
                SheetButton("保存到系统相册", primary = true) {
                    saveName()
                    runCatching {
                        val bmp = preview ?: ShareImage.wallpaper(app, schedule, week, wallpaperDark, name.trim())
                        if (ShareImage.saveToGallery(app, bmp, "上理助手-第${week}周壁纸")) {
                            onShowToast("壁纸已保存到相册「Pictures/上理助手」")
                        } else {
                            context.startActivity(ShareCodec.shareImageIntent(app, bmp, "上理助手 · $title"))
                        }
                    }.onFailure { onShowToast("保存失败：${it.message}") }
                }
                SheetButton("分享壁纸原图", primary = false) {
                    saveName()
                    runCatching {
                        val bmp = preview ?: ShareImage.wallpaper(app, schedule, week, wallpaperDark, name.trim())
                        context.startActivity(ShareCodec.shareImageIntent(app, bmp, "上理助手 · $title"))
                    }.onFailure { onShowToast("分享失败：${it.message}") }
                }
            } else {
                if (scope != 2) {
                    SheetButton("分享图片", primary = true) {
                        saveName()
                        runCatching {
                            val bmp = preview ?: if (scope == 0) ShareImage.week(app, schedule, week, name.trim()) else ShareImage.day(schedule, agenda, day, name.trim(), now.zone)
                            context.startActivity(ShareCodec.shareImageIntent(app, bmp, "上理助手 · $title"))
                        }.onFailure { onShowToast("分享失败：${it.message}") }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(1f)) {
                        SheetButton("分享链接", primary = scope == 2) {
                            saveName()
                            runCatching {
                                val link = ShareCodec.link(payload())
                                val who = name.trim().ifBlank { "我" }
                                context.startActivity(ShareCodec.shareTextIntent("$who 的课表 · $title（上理助手）\n$link"))
                            }.onFailure { onShowToast("分享失败：${it.message}") }
                        }
                    }
                    Box(Modifier.weight(1f)) {
                        SheetButton("二维码", primary = false) {
                            saveName()
                            runCatching { qrLink = ShareCodec.link(payload()) }.onFailure { onShowToast("生成失败：${it.message}") }
                        }
                    }
                }
            }
        }
    }

    if (picking) {
        KbDatePicker(day, onPick = { day = it; picking = false }, onDismiss = { picking = false }, minDate = today)
    }
    qrLink?.let { link ->
        val qr = remember(link) { runCatching { ShareCodec.qr(link) }.getOrNull() }
        AlertDialog(
            onDismissRequest = { qrLink = null },
            containerColor = colors.surface,
            confirmButton = { TextButton(onClick = { qrLink = null }) { Text("好", color = colors.accent) } },
            title = { Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = colors.text) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    if (qr != null) {
                        Image(
                            bitmap = qr.asImageBitmap(),
                            contentDescription = "课表二维码",
                            modifier = Modifier.size(260.dp).clip(RoundedCornerShape(12.dp)).background(Color.White),
                        )
                    } else {
                        Text("内容太多，二维码放不下，请改用「分享链接」。", color = colors.muted)
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("让对方用相机或微信「扫一扫」", fontSize = 12.5.sp, color = colors.muted, textAlign = TextAlign.Center)
                }
            },
        )
    }
}

@Composable
private fun CircleStep(label: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = LocalKbColors.current
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(if (enabled) colors.surfaceSubtle else colors.surface)
            .border(1.dp, colors.border, CircleShape)
            .bouncyClick(enabled = enabled, pressedScale = 0.88f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 20.sp, color = if (enabled) colors.text else colors.border)
    }
}

// ---------------- 打开别人分享的链接 ----------------

@Composable
internal fun PasteShareDialog(onPreview: (String) -> Unit, onDismiss: () -> Unit) {
    val colors = LocalKbColors.current
    var text by remember { mutableStateOf("") }
    val payload = remember(text) { ShareCodec.payloadFromText(text) }
    KbSheet(onDismiss) {
        Text("打开课表分享链接", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = colors.text)
        Spacer(Modifier.height(8.dp))
        Text("在本机预览，确认后才保存。", fontSize = 13.sp, color = colors.muted)
        Spacer(Modifier.height(14.dp))
        OutlinedTextField(
            value = text, onValueChange = { text = it.take(132096) },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("粘贴同学发来的课表链接") },
            isError = text.isNotBlank() && payload == null,
            supportingText = {
                Text(if (text.isNotBlank() && payload == null) "未找到有效的课表分享链接" else "支持上理版链接或完整分享消息")
            },
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f)) {
                SheetButton("取消", primary = false, onClick = onDismiss)
            }
            Box(Modifier.weight(1f)) {
                androidx.compose.material3.Button(
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    onClick = { payload?.let(onPreview) },
                    enabled = payload != null,
                    shape = RoundedCornerShape(14.dp),
                ) { Text("预览") }
            }
        }
    }
}

@Composable
fun ImportShareSheet(
    payload: String,
    onImported: () -> Unit,
    onShowToast: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val app = LocalContext.current.applicationContext
    val colors = LocalKbColors.current
    val shared = remember(payload) { runCatching { ShareCodec.parse(ShareCodec.decode(payload)) } }

    KbSheet(onDismiss) {
        val s = shared.getOrNull()
        if (s == null) {
            Text("打不开这个分享", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = colors.text)
            Spacer(Modifier.height(6.dp))
            Text("链接可能不完整或格式不受支持，请让对方重新分享。", fontSize = 13.sp, color = colors.muted)
            return@KbSheet
        }
        val who = s.name.ifBlank { "同学" }
        when (s) {
            is ShareCodec.Shared.Occurrences -> {
                Text("$who 的课表", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = colors.text)
                Text(s.title, fontSize = 12.5.sp, color = colors.muted)
                Spacer(Modifier.height(12.dp))
                if (s.items.isEmpty()) Text("这段时间没有课。", fontSize = 13.sp, color = colors.muted)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    s.items.groupBy { it.date }.forEach { (date, list) ->
                        Text("${date.md()} ${Schedule.DAY_NAMES[date.dayOfWeek.value]}", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = colors.muted, modifier = Modifier.padding(top = 6.dp))
                        list.forEach { it ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colors.surfaceSubtle)
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                            ) {
                                val time = when {
                                    it.end.isBlank() -> it.start
                                    ' ' in it.start || ' ' in it.end -> "${it.start}\n${it.end}"
                                    else -> "${it.start}–${it.end}"
                                }
                                Text(
                                    time,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (it.kind == "e") colors.must else colors.accent,
                                    modifier = Modifier.widthIn(min = 92.dp, max = 150.dp).padding(end = 10.dp),
                                    style = TabNumStyle,
                                )
                                Column {
                                    Text(it.name, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = colors.text)
                                    if (it.room.isNotBlank()) Text(it.room, fontSize = 11.5.sp, color = colors.muted)
                                }
                            }
                        }
                    }
                }
            }
            is ShareCodec.Shared.Courses -> {
                Text("$who 的整学期课表", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = colors.text)
                Spacer(Modifier.height(4.dp))
                Text(
                    "${s.courses.map { it.name }.distinct().size} 门课。保存到这台手机后，可以在「和同学对比空闲」里找出你们都没课的时间；只存在本机。",
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = colors.muted,
                )
                Spacer(Modifier.height(16.dp))
                SheetButton("保存并对比空闲", primary = true) {
                    runCatching { Friends.add(app, s.name, payload) }
                        .onSuccess {
                            onShowToast("已保存 ${it.name} 的课表")
                            onImported()
                        }
                        .onFailure { onShowToast("保存失败：${it.message}") }
                }
            }
        }
    }
}

// ---------------- 和同学对比空闲 ----------------

@Composable
fun CompareSheet(
    schedule: Schedule,
    now: LocalDateTime,
    onShareMine: () -> Unit,
    onPasteShare: () -> Unit,
    onShowToast: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val app = LocalContext.current.applicationContext
    val colors = LocalKbColors.current
    var version by remember { mutableIntStateOf(0) }
    val friends = remember(version) { Friends.load(app) }
    var selected by remember(friends) { mutableStateOf(friends.map { it.id }.toSet()) }
    var week by remember { mutableIntStateOf(schedule.currentDisplayWeek(now.toLocalDate())) }

    KbSheet(onDismiss) {
        Text("和同学对比空闲", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = colors.text)
        Spacer(Modifier.height(3.dp))
        Text("让同学在上理助手里「分享课表 → 整学期」发给你，点开链接就会出现在这里。", fontSize = 12.sp, lineHeight = 17.sp, color = colors.muted)
        Spacer(Modifier.height(12.dp))

        SheetButton("从链接导入课表", primary = false, onClick = onPasteShare)
        Spacer(Modifier.height(12.dp))
        if (friends.isEmpty()) {
            Text("还没有导入同学的课表。", fontSize = 13.sp, color = colors.muted, modifier = Modifier.padding(vertical = 6.dp))
            Spacer(Modifier.height(8.dp))
            SheetButton("把我的整学期课表发给同学", primary = true, onClick = onShareMine)
            return@KbSheet
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            friends.forEach { f ->
                val on = f.id in selected
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (on) colors.accent else colors.surface)
                        .border(1.dp, if (on) colors.accent else colors.border, RoundedCornerShape(999.dp))
                        .bouncyClick(pressedScale = 0.95f) { selected = if (on) selected - f.id else selected + f.id }
                        .padding(start = 12.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(f.name, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = if (on) colors.onAccent else colors.text)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "×",
                        fontSize = 14.sp,
                        color = if (on) colors.onAccent.copy(alpha = 0.8f) else colors.muted,
                        modifier = Modifier
                            .clip(CircleShape)
                            .bouncyClick {
                                Friends.remove(app, f.id)
                                version++
                                onShowToast("已移除 ${f.name}")
                            }
                            .padding(horizontal = 5.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            CircleStep("‹", enabled = week > 1) { week-- }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("第 $week 周", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = colors.text, style = TabNumStyle)
                schedule.dateOf(week, 1)?.let { Text("${it.md()} 起", fontSize = 11.5.sp, color = colors.muted, style = TabNumStyle) }
            }
            CircleStep("›", enabled = week < schedule.maxWeek) { week++ }
        }
        Spacer(Modifier.height(12.dp))

        val people = remember(selected, friends, schedule) {
            listOf(schedule) + friends.filter { it.id in selected }.mapNotNull { Friends.schedule(it, schedule.calendar) }
        }
        val periods = remember(schedule) { schedule.periodList() }
        val columns = remember(people, week) { if (people.any { it.weekView(week).columns > 5 }) 7 else 5 }
        val dates = (1..columns).mapNotNull { schedule.dateOf(week, it) }
        val grid = remember(people, week) { dates.map { FreeTime.busyCount(people, periods, it) } }

        // 网格：行是节次，列是星期；绿色 = 大家都没课，数字 = 有几个人在上课
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(colors.surfaceSubtle)
                .border(1.dp, colors.border, RoundedCornerShape(16.dp))
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Spacer(Modifier.width(22.dp))
                dates.forEach { d ->
                    Text(
                        "${Schedule.DAY_NAMES[d.dayOfWeek.value].takeLast(1)}\n${d.dayOfMonth}",
                        fontSize = 10.5.sp,
                        lineHeight = 12.sp,
                        color = colors.muted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                        style = TabNumStyle,
                    )
                }
            }
            periods.forEachIndexed { pi, (n, _) ->
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("$n", fontSize = 10.sp, color = colors.muted, modifier = Modifier.width(22.dp), textAlign = TextAlign.Center, style = TabNumStyle)
                    grid.forEach { col ->
                        val busy = col[pi]
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(20.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(
                                    when {
                                        busy == 0 -> Color(0xFF16A34A).copy(alpha = if (colors.dark) 0.45f else 0.22f)
                                        busy == people.size -> colors.border
                                        else -> colors.surface
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (busy in 1 until people.size) Text("$busy", fontSize = 10.sp, color = colors.muted)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text("绿色：大家都没课　数字：有几个人在上课　灰色：所有人都有课", fontSize = 11.sp, color = colors.muted)
        Spacer(Modifier.height(12.dp))

        val blocks = remember(people, week) { dates.flatMap { FreeTime.commonFree(people, periods, it) }.filter { it.lastSection - it.firstSection >= 1 } }
        Text("都有空的整段时间", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = colors.text)
        Spacer(Modifier.height(6.dp))
        if (blocks.isEmpty()) Text("这周没有大家都空着的连续两节以上。", fontSize = 12.5.sp, color = colors.muted)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            blocks.forEach { b ->
                Text(
                    "${b.date.md()} ${Schedule.DAY_NAMES[b.date.dayOfWeek.value]}　${b.start.hm()}–${b.end.hm()}（第 ${b.firstSection}–${b.lastSection} 节）",
                    fontSize = 13.sp,
                    color = colors.text,
                    style = TabNumStyle,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        SheetButton("把我的整学期课表发给同学", primary = false, onClick = onShareMine)
    }
}
