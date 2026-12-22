package top.nyqking.tronclasslite.ui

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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.net.toUri
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch
import top.nyqking.kb.ui.SpringConfirmDialog
import top.nyqking.tronclasslite.data.AppNotice
import top.nyqking.tronclasslite.data.NoticeCenter
import top.nyqking.tronclasslite.data.NoticeCodec
import top.nyqking.tronclasslite.data.NoticeDelivery
import top.nyqking.tronclasslite.data.NoticeInbox

private fun noticeDate(ms: Long) = DateTimeFormatter.ofPattern("M 月 d 日 HH:mm", Locale.CHINA)
    .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(ms))

@Composable
internal fun NoticeSettingsRow(inbox: NoticeInbox, open: () -> Unit) {
    val p = LocalLiteColors.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.primarySoft)
            .springClickable(onClick = open).semantics { role = Role.Button }.padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LiteIconView(LiteIcon.Bell, p.primary)
        Column(Modifier.weight(1f)) {
            Text("消息中心", color = p.ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(when {
                !inbox.subscribed -> "应用通知 · 未订阅"
                inbox.alerts -> "应用通知 · 系统提醒已开启"
                else -> "应用通知 · 仅在应用内查看"
            }, color = p.ink2, fontSize = 12.sp, lineHeight = 18.sp)
        }
        if (inbox.unread.isNotEmpty()) Text("${inbox.unread.size} 未读", color = p.accent,
            fontSize = 13.sp, fontWeight = FontWeight.Bold)
        LiteIconView(LiteIcon.ChevronRight, p.ink3, size = 16.dp)
    }
}

/** Marking read, muting one popup and closing it for this visit are independent. */
@Composable
internal fun ForegroundNotice(
    center: NoticeCenter, inbox: NoticeInbox, foreground: Boolean, allowed: Boolean, open: (Long) -> Unit,
) {
    // ON_STOP ends a visit. A permission prompt, rotation or quick pause must not show the same item twice.
    var through by rememberSaveable { mutableLongStateOf(0L) }
    var showing by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(foreground, inbox.subscribed) {
        if (!foreground || !inbox.subscribed) {
            through = 0L
            showing = null
        }
    }
    if (!foreground || !allowed || !inbox.subscribed) return
    val active = inbox.items.firstOrNull { it.id == showing && it.id in inbox.unread && it.id !in inbox.muted }
    val next = center.popup(through)
    LaunchedEffect(active?.id, next?.id) {
        if (active == null && next != null) {
            // Give navigation intents, resumed orders and the first refresh priority.
            kotlinx.coroutines.delay(500)
            showing = center.popup(through)?.id
        }
    }
    if (active == null) return
    val p = LocalLiteColors.current
    fun close() {
        // A backlog remains available in history. Do not stack dialogs on dismissal.
        through = maxOf(inbox.revision, active.id)
        showing = null
    }
    AlertDialog(
        onDismissRequest = ::close,
        containerColor = p.raised,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text("应用通知", color = p.ink, fontWeight = FontWeight.Bold, fontSize = 19.sp) },
        text = {
            key(active.id) {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(active.title, color = p.ink, fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
                    Text(noticeDate(active.publishedAtMs), color = p.ink3, fontSize = 12.sp)
                    Text(active.body, color = p.ink2, fontSize = 15.sp, lineHeight = 23.sp)
                }
            }
        },
        confirmButton = { TextButton(onClick = { close(); open(active.id) }) { Text("查看详情") } },
        dismissButton = {
            androidx.compose.foundation.layout.FlowRow {
                TextButton(onClick = { close(); center.mutePopup(active.id) }) { Text("本条不再显示") }
                TextButton(onClick = ::close) { Text("暂时关闭") }
            }
        },
    )
}

@Composable
internal fun NoticeDialog(center: NoticeCenter, target: Long, resumeCount: Int, onDismiss: () -> Unit) {
    var detail by remember(target) { mutableStateOf(target.takeIf { it != 0L }) }
    fun back() { if (detail != null) detail = null else onDismiss() }
    Dialog(
        onDismissRequest = ::back, properties = DialogProperties(
            decorFitsSystemWindows = false, usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn,
        ),
    ) {
        NoticeScreen(center, detail, { detail = it }, resumeCount, ::back)
    }
}

@Composable
internal fun NoticeScreen(
    center: NoticeCenter, detail: Long?, open: (Long) -> Unit, resumeCount: Int, back: () -> Unit,
) {
    val p = LocalLiteColors.current
    val scope = rememberCoroutineScope()
    val box by center.inbox.collectAsState()
    val failed by center.unavailable.collectAsState()
    val busy by center.refreshing.collectAsState()
    val scheduled by center.backgroundAvailable.collectAsState()
    val active = box.items.firstOrNull { it.id == detail }
    var stop by remember { mutableStateOf(false) }

    LaunchedEffect(detail) { if (detail != null && active != null) center.mark(detail) }
    Box(Modifier.fillMaxSize().background(p.canvas), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    Modifier.size(48.dp).clip(CircleShape).springClickable(onClick = back)
                        .semantics { role = Role.Button; contentDescription = if (detail == null) "关闭消息中心" else "返回消息列表" },
                    contentAlignment = Alignment.Center,
                ) { LiteIconView(LiteIcon.Back, p.ink, size = 22.dp) }
                Text(if (detail == null) "消息中心" else if (active?.trial == true) "测试消息" else "应用通知",
                    Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 21.sp, color = p.ink)
                if (box.subscribed && detail == null) {
                    TextButton(enabled = !busy, onClick = { scope.launch { center.refresh() } }) {
                        Text(if (busy) "更新中" else "刷新")
                    }
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = p.accent)
            if (detail != null) {
                if (active == null) Text("这条消息已到期或撤回。", Modifier.padding(24.dp), color = p.ink2)
                else key(active.id) { NoticeDetail(active) }
            } else {
                LazyColumn(
                    Modifier.fillMaxSize().padding(horizontal = 16.dp).testTag("notice-list"),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item("preferences") {
                        NoticePreferences(center, box, resumeCount, onStop = { stop = true })
                    }
                    if (box.subscribed) {
                        if (failed) item("offline") {
                            Text("暂时无法更新，已保留未到期的消息。联网后会自动重试。", color = p.amber,
                                fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                        }
                        if (!scheduled) item("job") {
                            Text("系统暂未允许后台更新，打开应用后会继续获取。", color = p.amber, fontSize = 13.sp)
                        }
                        item("title") {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(if (box.unread.isEmpty()) "最近消息" else "最近消息 · ${box.unread.size} 未读",
                                        fontSize = 17.sp, color = p.ink, fontWeight = FontWeight.Bold)
                                    if (box.syncedAt > 0) Text("上次更新 " + noticeDate(box.syncedAt),
                                        color = p.ink3, fontSize = 12.sp)
                                }
                                if (box.unread.isNotEmpty()) TextButton(onClick = { center.mark() }) { Text("全部已读") }
                            }
                        }
                        if (box.items.isEmpty() && !busy) item("empty") {
                            Text(if (failed) "本机暂无缓存" else if (box.syncedAt == 0L) "正在准备首次同步" else "暂无有效通知",
                                Modifier.fillMaxWidth().background(p.card, RoundedCornerShape(16.dp)).padding(18.dp),
                                color = p.ink2, fontSize = 14.sp)
                        }
                        items(box.items, key = { it.id }) { item ->
                            NoticeRow(item, item.id in box.unread) { open(item.id) }
                        }
                        item("trial") { NoticeTrial(center, open) }
                    }
                }
            }
        }
    }
    if (stop) SpringConfirmDialog(
        "停止接收应用通知？", "将取消应用通知、停止后台补取并清除本机消息。上课和签到提醒不受影响。",
        confirmText = "停止订阅", isDestructive = true, onConfirm = { stop = false; center.subscribe(false) },
        onDismiss = { stop = false },
    )
}

@Composable
private fun NoticePreferences(center: NoticeCenter, box: NoticeInbox, resumeCount: Int, onStop: () -> Unit) {
    val ctx = LocalContext.current
    val p = LocalLiteColors.current
    var request by remember(box.subscribed) { mutableStateOf(false) }
    var showSettings by remember(resumeCount, box.subscribed) { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (request && box.subscribed) showSettings = !granted || !center.alerts(true)
        request = false
    }
    Column(Modifier.fillMaxWidth().background(p.card, RoundedCornerShape(18.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CampusMark(40.dp)
            Column(Modifier.weight(1f)) {
                Text("上理助手", color = p.ink, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("功能更新与服务公告", color = p.ink3, fontSize = 13.sp)
            }
            if (box.subscribed) TextButton(onClick = onStop) { Text("退订") }
        }
        if (!box.subscribed) {
            Text("订阅后，本机将匿名读取作者博客上的公开公告。只接收应用消息，不上传学号、学校登录信息或设备标识。订阅对本机生效，与学校账号无关。",
                color = p.ink2, fontSize = 14.sp, lineHeight = 22.sp)
            Text("首次更新静默收录已有消息。新消息会在应用内弹出，可逐条关闭。系统通知需另外开启，退订会清空本机消息。",
                color = p.ink2, fontSize = 14.sp, lineHeight = 22.sp)
            Button(onClick = { center.subscribe(true) }, modifier = Modifier.fillMaxWidth()) { Text("订阅应用通知") }
        } else {
            HorizontalDivider(color = p.line)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("系统提醒", Modifier.weight(1f), color = p.ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Switch(
                    checked = box.alerts, enabled = !request, modifier = Modifier.semantics { contentDescription = "应用通知系统提醒" },
                    onCheckedChange = { enable ->
                        showSettings = false
                        if (!enable) center.alerts(false)
                        else if (Build.VERSION.SDK_INT >= 33 && !NoticeDelivery.permission(ctx)) {
                            request = true
                            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else showSettings = !center.alerts(true)
                    },
                )
            }
            if (showSettings) {
                Text("系统通知未获授权，仍可在消息中心查看。", color = p.amber, fontSize = 13.sp)
                TextButton(onClick = {
                    runCatching {
                        ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
                    }
                }) { Text("打开通知设置") }
            }
            Text("新消息会在应用内弹出，可逐条关闭。后台更新可能延迟，订阅在本机跨账号生效。",
                fontSize = 12.sp, lineHeight = 18.sp, color = p.ink3)
        }
    }
}

@Composable
private fun NoticeRow(item: AppNotice, unread: Boolean, open: () -> Unit) {
    val p = LocalLiteColors.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.card)
        .springClickable(onClick = open).semantics { role = Role.Button }.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            if (unread) Box(Modifier.size(8.dp).background(p.accent, CircleShape).semantics { contentDescription = "未读" })
            Text((if (item.trial) "测试 · " else "") + item.title, Modifier.weight(1f),
                color = if (unread) p.ink else p.ink2, fontSize = 16.sp, lineHeight = 22.sp,
                fontWeight = if (unread) FontWeight.Bold else FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            LiteIconView(LiteIcon.ChevronRight, p.ink3, size = 14.dp)
        }
        Text(item.body, fontSize = 14.sp, lineHeight = 21.sp, color = p.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(noticeDate(item.publishedAtMs), fontSize = 12.sp, color = p.ink3)
    }
}

@Composable
private fun NoticeDetail(item: AppNotice) {
    val p = LocalLiteColors.current
    val ctx = LocalContext.current
    var problem by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(15.dp)) {
        Text(item.title, color = p.ink, fontSize = 23.sp, lineHeight = 31.sp, fontWeight = FontWeight.Bold)
        Text("发布于 ${noticeDate(item.publishedAtMs)}\n有效至 ${noticeDate(item.expiresAtMs)}",
            color = p.ink3, fontSize = 13.sp, lineHeight = 20.sp)
        HorizontalDivider(color = p.lineStrong)
        Text(item.body, color = p.ink, fontSize = 16.sp, lineHeight = 27.sp)
        if (NoticeCodec.allowedLink(item.url)) OutlinedButton(onClick = {
            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, item.url.toUri())) }.onFailure { problem = true }
        }) { Text("打开 ${item.url.toUri().host}") }
        if (problem) Text("未找到浏览器，请检查系统设置。", color = p.amber)
    }
}

@Composable
private fun NoticeTrial(center: NoticeCenter, open: (Long) -> Unit) {
    val scope = rememberCoroutineScope()
    val p = LocalLiteColors.current
    var expanded by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { expanded = !expanded; code = ""; error = false }) {
            Text(if (expanded) "收起测试" else "输入测试码", color = p.ink3)
        }
        if (expanded) {
            Text("仅查看作者分享的短时测试样稿。测试码不会保存在本机。", fontSize = 13.sp, color = p.ink2)
            OutlinedTextField(code, { code = it.trim().lowercase().take(24); error = false },
                singleLine = true, label = { Text("24 位测试码") },
                modifier = Modifier.fillMaxWidth().testTag("trial-code"))
            if (error) Text("无法获取测试消息，请检查网络和测试码有效期。", color = p.amber, fontSize = 13.sp)
            Button(onClick = {
                loading = true
                val entered = code
                code = ""
                scope.launch {
                    val result = center.trial(entered)
                    loading = false
                    if (result != null) open(result) else error = true
                }
            }, enabled = !loading && NoticeCodec.codePattern.matches(code), modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp)) {
                Text(if (loading) "正在读取" else "查看测试消息")
            }
        }
    }
}
