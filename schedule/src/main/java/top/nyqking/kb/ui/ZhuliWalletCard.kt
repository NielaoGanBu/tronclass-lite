package top.nyqking.kb.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.LocalActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch
import top.nyqking.kb.WalletEntry
import top.nyqking.kb.WalletKind
import top.nyqking.kb.WalletSource
import top.nyqking.kb.ZhuliApp
import top.nyqking.kb.ZhuliReceiptReader
import top.nyqking.kb.ZhuliWallet

private enum class WalletTab(val label: String) { BALANCE("记余额"), CHARGE("充值"), RECORDS("本机账单"), MORE("更多") }

/** Only the opt-in source set can supply these slots after verifying the active school profile. */
internal class ZhuliPanel(
    val identity: Any,
    val exit: (() -> Unit)? = null,
    val device: (@Composable () -> Unit)? = null,
    val showRecharge: Boolean = true,
    val chargeEnabled: Boolean = true,
    val summary: @Composable () -> Unit,
    val recharge: (@Composable (dismiss: () -> Unit) -> Unit)? = null,
)

private val walletTime = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.CHINA)
private fun WalletEntry.time() = Instant.ofEpochMilli(recordedAt).atZone(ZoneId.systemDefault()).format(walletTime)

private fun ZhuliApp.Install.actionLabel() = when (this) {
    ZhuliApp.Install.READY -> "打开住理生活"
    ZhuliApp.Install.NOT_INSTALLED -> "下载住理生活"
    ZhuliApp.Install.UNAVAILABLE -> "应用设置"
}

@Composable
internal fun ZhuliWalletCard(
    profile: String?,
    offline: Boolean,
    demo: Boolean,
    visible: Boolean,
    resumeCount: Int,
    onSignIn: () -> Unit,
    onNotice: (String) -> Unit,
    foreground: Boolean = true,
    connectivity: Int = 0,
) {
    val context = LocalContext.current.applicationContext
    val c = LocalKbColors.current
    val install = remember(context, resumeCount) { ZhuliApp.installation(context) }
    val kmp = remember(context, resumeCount) { ZhuliApp.installation(context, ZhuliApp.KMP_PACKAGE) }
    val activity = LocalActivity.current
    val openKmp = {
        if (activity == null || !ZhuliApp.openKmp(activity, kmp)) onNotice("无法打开住理洗浴，请检查安装状态")
    }
    val owner = profile?.takeUnless { demo || it.isBlank() }
    val canWrite = owner != null && !offline
    val panel = rememberZhuliPanel(owner?.takeIf { canWrite && visible }, foreground, resumeCount, connectivity)
    var entries by remember(owner) { mutableStateOf(ZhuliWallet.read(context, owner)) }
    val last = entries.firstOrNull { it.kind == WalletKind.BALANCE }
    var tab by remember(owner, visible, offline, panel?.identity) { mutableStateOf<WalletTab?>(null) }
    fun change(next: List<WalletEntry>) {
        if (owner == null || !canWrite) return
        ZhuliWallet.write(context, owner, next)
        entries = next
    }
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(c.surface).border(1.dp, c.border, shape)
            .padding(horizontal = 16.dp).padding(top = 4.dp),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            MenuIcon(MenuGlyph.WATER, c.accent, 21.dp)
            Spacer(Modifier.width(8.dp))
            Text("住理生活", color = c.text, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (panel != null) {
                TextButton(onClick = { tab = WalletTab.MORE }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text("更多", color = c.muted, fontSize = 14.sp)
                    Spacer(Modifier.width(4.dp))
                    IconChevron(left = false, color = c.muted, size = 11.dp)
                }
            } else Box(
                Modifier.heightIn(min = 48.dp).clip(CircleShape).bouncyClick(role = Role.Button) {
                    if (!ZhuliApp.open(context, install)) {
                        tab = WalletTab.CHARGE
                        onNotice("暂时无法打开，可从充值页查看下载入口")
                    }
                },
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    Modifier.background(c.accentSoft, CircleShape).padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        when (install) {
                            ZhuliApp.Install.READY -> "打开应用"
                            ZhuliApp.Install.NOT_INSTALLED -> "去下载"
                            ZhuliApp.Install.UNAVAILABLE -> "应用设置"
                        },
                        color = c.accent, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 18.sp,
                    )
                    IconChevron(left = false, color = c.accent, size = 10.dp)
                }
            }
        }
        if (panel == null && kmp == ZhuliApp.Install.READY) {
            OutlinedButton(onClick = openKmp, modifier = Modifier.fillMaxWidth()) {
                Text("打开住理洗浴（开源版）")
            }
        }
        panel?.summary?.invoke()
        if (last == null && panel == null) {
            Text(
                when {
                    demo -> "演示模式 · 不保存个人钱包记录"
                    owner == null -> "钱包未连接 · 登录学校后可手记余额"
                    offline -> "钱包未连接 · 当前离线"
                    else -> "钱包未连接 · 可手记或导入余额截图"
                },
                color = c.muted, fontSize = 13.sp, lineHeight = 19.sp,
            )
        } else if (last != null && panel == null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("本机记录", color = c.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text("${ZhuliWallet.money(last.cents)} 元", color = c.text, fontSize = 23.sp, fontWeight = FontWeight.Bold, style = TabNumStyle)
            }
            val prefix = "钱包未连接 · "
            Text("$prefix${last.source.label} · ${last.time()} · 非实时", color = c.muted, fontSize = 12.sp, lineHeight = 18.sp, style = TabNumStyle)
        }
        Spacer(Modifier.height(10.dp))
        if (panel != null) {
            if (panel.showRecharge) {
                val charge: @Composable () -> Unit = {
                    Button(
                        onClick = { tab = WalletTab.CHARGE },
                        enabled = panel.chargeEnabled && foreground,
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                            containerColor = c.accentSoft, contentColor = c.accent,
                        ),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text("充值", fontWeight = FontWeight.SemiBold, fontSize = 16.sp) }
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    if (maxWidth < 244.dp || LocalDensity.current.fontScale > 1.35f) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            panel.device?.invoke()
                            charge()
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            panel.device?.let { content -> Box(Modifier.weight(1.2f)) { content() } }
                            Box(Modifier.weight(1f)) { charge() }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
        } else {
            HorizontalDivider(color = c.divider)
            Row(verticalAlignment = Alignment.CenterVertically) {
                listOf(WalletTab.BALANCE, WalletTab.CHARGE, WalletTab.RECORDS).forEachIndexed { index, item ->
                    if (index > 0) Spacer(Modifier.width(1.dp).height(15.dp).background(c.divider))
                    Box(
                        Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                            .bouncyClick(role = Role.Button) { tab = item },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(item.label, color = c.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }

    HoldCampusNotices(tab != null && visible)
    val page = tab
    if (page != null && visible) key(owner, page, panel?.identity) {
        KbSheet({ tab = null }, secure = true) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (page) {
                    WalletTab.MORE -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("住理生活", Modifier.weight(1f), fontSize = 21.sp, fontWeight = FontWeight.Bold, color = c.text)
                            TextButton(onClick = { tab = null }) { Text("返回钱包") }
                        }
                        Text("本机记录", color = c.muted, fontSize = 13.sp)
                        last?.let {
                            Text("${ZhuliWallet.money(it.cents)} 元", style = TabNumStyle, fontSize = 23.sp,
                                fontWeight = FontWeight.Bold, color = c.text)
                            Text("${it.source.label} · ${it.time()} · 非实时", fontSize = 13.sp, color = c.muted)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(onClick = { tab = WalletTab.BALANCE }, modifier = Modifier.weight(1f)) { Text("记余额") }
                            OutlinedButton(onClick = { tab = WalletTab.RECORDS }, modifier = Modifier.weight(1f)) { Text("本机账单") }
                        }
                        panel?.exit?.let { logout ->
                            HorizontalDivider(color = c.divider)
                            TextButton(onClick = { tab = null; logout() }, modifier = Modifier.fillMaxWidth()) {
                                Text("退出住理", color = c.mustInk)
                            }
                        }
                    }
                    WalletTab.CHARGE -> panel?.recharge?.invoke { tab = null } ?: OfficialRecharge(
                        install = install,
                        kmp = kmp,
                        openKmp = openKmp,
                        toBalance = { tab = WalletTab.BALANCE },
                        toRecords = { tab = WalletTab.RECORDS },
                    )
                    WalletTab.BALANCE -> {
                        if (canWrite) BalanceEditor { entry ->
                            change(ZhuliWallet.add(entries, entry))
                            tab = null
                            onNotice("已保存本人核对的余额")
                        } else {
                            Text("住理余额记录", color = c.text, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                            Text(
                                if (demo) "演示模式不保存个人记录。请退出演示后登录本人的学校账号。"
                                else "请先验证学校账号，余额仅按本人账号保存在此设备。",
                                color = c.muted, fontSize = 14.sp, lineHeight = 21.sp,
                            )
                            if (!demo) SheetButton("学校统一登录", true) { tab = null; onSignIn() }
                        }
                    }
                    WalletTab.RECORDS -> WalletRecords(entries, canWrite, ::change)
                }
            }
        }
    }
}

@Composable
private fun OfficialRecharge(
    install: ZhuliApp.Install, kmp: ZhuliApp.Install, openKmp: () -> Unit,
    toBalance: () -> Unit, toRecords: () -> Unit,
) {
    val c = LocalKbColors.current
    val context = LocalContext.current
    var feedback by remember { mutableStateOf<String?>(null) }
    Text("住理生活充值", color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    Text("当前未连接住理充值服务。请在所选应用内核对账号、金额和到账情况。照明和空调电费另计。",
        color = c.muted, fontSize = 14.sp, lineHeight = 21.sp)
    Column(
        Modifier.fillMaxWidth().background(c.surfaceSubtle, RoundedCornerShape(15.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            when (install) {
                ZhuliApp.Install.READY -> "已安装 · 仅打开应用首页"
                ZhuliApp.Install.NOT_INSTALLED -> "尚未安装住理生活"
                ZhuliApp.Install.UNAVAILABLE -> "应用已安装，暂时无法启动"
            },
            color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
        )
        Text("请在住理生活中查找「我的」或「钱包」，查看余额并选择充值入口。具体位置以当前版本为准。",
            color = c.muted, fontSize = 13.sp, lineHeight = 20.sp)
        Text("开发者  武汉市辛纳电子科技有限公司", color = c.muted, fontSize = 12.sp)
    }
    SheetButton(install.actionLabel(), true) {
        feedback = when {
            !ZhuliApp.open(context, install) -> "无法打开，请检查应用或浏览器。"
            install == ZhuliApp.Install.READY -> "本应用无法确认支付结果。请自行核对住理钱包到账情况。"
            else -> "安装或启用后返回此页，再打开住理生活。"
        }
    }
    if (install != ZhuliApp.Install.READY || feedback?.startsWith("无法打开") == true) {
        OutlinedButton(
            onClick = { if (!ZhuliApp.download(context)) feedback = "浏览器不可用，请在应用商店搜索「住理生活」。" },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("在应用宝查看住理生活") }
    }
    HorizontalDivider(color = c.divider)
    Text("住理洗浴 · 第三方开源客户端", color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    Text("打开后在「我的」中查看钱包或充值。按系统返回键回到上理助手，登录信息和余额不会同步。",
        color = c.muted, fontSize = 13.sp, lineHeight = 20.sp)
    OutlinedButton(onClick = openKmp, modifier = Modifier.fillMaxWidth()) {
        Text(when (kmp) {
            ZhuliApp.Install.READY -> "打开住理洗浴（开源版）"
            ZhuliApp.Install.NOT_INSTALLED -> "查看 GitHub 发布页"
            ZhuliApp.Install.UNAVAILABLE -> "住理洗浴应用设置"
        })
    }
    feedback?.let { Text(it, color = c.muted, fontSize = 13.sp, lineHeight = 19.sp) }
    HorizontalDivider(color = c.divider)
    Text("核对到账后", color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    Text("可更新本机余额或补记账单。打开应用和返回都不会自动增加余额。",
        color = c.muted, fontSize = 13.sp, lineHeight = 19.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(onClick = toBalance, modifier = Modifier.weight(1f)) { Text("记录余额") }
        OutlinedButton(onClick = toRecords, modifier = Modifier.weight(1f)) { Text("记录账单") }
    }
}

@Composable
private fun AmountField(amount: String, label: String, enabled: Boolean = true, changed: (String) -> Unit) {
    OutlinedTextField(
        value = amount, onValueChange = changed, label = { Text(label) },
        singleLine = true, enabled = enabled, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        isError = amount.isNotBlank() && ZhuliWallet.cents(amount) == null,
        supportingText = { Text("单位为元，最多保留两位小数") },
    )
}

@Composable
internal fun BalanceEditor(
    readImage: suspend (android.content.Context, android.net.Uri) -> Long? = ZhuliReceiptReader::recognize,
    save: (WalletEntry) -> Unit,
) {
    val c = LocalKbColors.current
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var amount by remember { mutableStateOf("") }
    var origin by remember { mutableStateOf(WalletSource.MANUAL) }
    var reading by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        reading = true
        feedback = null
        amount = ""
        origin = WalletSource.MANUAL
        scope.launch {
            try {
                val candidate = readImage(context, uri)
                if (candidate != null) {
                    amount = ZhuliWallet.money(candidate)
                    origin = WalletSource.SCREENSHOT
                    feedback = "已识别候选金额，请对照住理生活核实后再保存。"
                } else {
                    feedback = "未找到唯一的余额金额。可换一张截图，或手动填写。"
                }
            } finally {
                reading = false
            }
        }
    }
    Text("记录住理余额", color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    Text("请选择本人住理生活的余额截图，也可直接填写。图片仅在本机识别，不上传、不留存。记录不会同步到官方钱包。",
        color = c.muted, fontSize = 14.sp, lineHeight = 21.sp)
    OutlinedButton(
        enabled = !reading, modifier = Modifier.fillMaxWidth(),
        onClick = {
            runCatching { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
                .onFailure { feedback = "无法打开图片选择器，请手动填写。" }
        },
    ) { Text(if (reading) "正在本机识别…" else "选择余额截图") }
    feedback?.let {
        Text(it, color = c.accent, fontSize = 13.sp, lineHeight = 19.sp,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
    AmountField(amount, "钱包余额", !reading) {
        amount = it
        origin = WalletSource.MANUAL
        feedback = null
    }
    val value = ZhuliWallet.cents(amount)
    Button(
        enabled = value != null && !reading,
        modifier = Modifier.fillMaxWidth(),
        onClick = { if (value != null) save(WalletEntry(WalletKind.BALANCE, value, System.currentTimeMillis(), origin)) },
    ) { Text(if (origin == WalletSource.SCREENSHOT) "核对无误，保存余额" else "保存手动余额") }
}

@Composable
private fun WalletRecords(
    entries: List<WalletEntry>,
    canWrite: Boolean,
    change: (List<WalletEntry>) -> Unit,
) {
    val c = LocalKbColors.current
    var kind by remember { mutableStateOf(WalletKind.TOP_UP) }
    var amount by remember { mutableStateOf("") }
    var checked by remember { mutableStateOf(false) }
    var deleting by remember(entries) { mutableStateOf<Int?>(null) }
    val month = YearMonth.now()
    val zone = ZoneId.systemDefault()
    Text("住理本机账单", color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    Text("按记录时间汇总，最多保存 ${ZhuliWallet.LIMIT} 条。手记账单不会修改钱包余额，支付结果以住理生活为准。",
        color = c.muted, fontSize = 13.sp, lineHeight = 19.sp)
    if (entries.any { it.kind != WalletKind.BALANCE }) {
        val incoming = ZhuliWallet.monthTotal(entries, WalletKind.TOP_UP, month, zone)
        val spent = ZhuliWallet.monthTotal(entries, WalletKind.SPEND, month, zone)
        Text("本月已记充值 ${ZhuliWallet.money(incoming)} 元 · 消费 ${ZhuliWallet.money(spent)} 元",
            color = c.accent, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, style = TabNumStyle)
    }
    if (canWrite) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(WalletKind.TOP_UP, WalletKind.SPEND).forEach { type ->
                val selected = kind == type
                Text(
                    "记${type.label}", textAlign = TextAlign.Center, color = if (selected) c.onAccent else c.text,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                        .background(if (selected) c.accent else c.surfaceSubtle)
                        .bouncyClick(role = Role.Button) { kind = type; checked = false }
                        .padding(vertical = 12.dp),
                )
            }
        }
        AmountField(amount, "${kind.label}金额") { amount = it; checked = false }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = checked, onCheckedChange = { checked = it })
            Text(
                if (kind == WalletKind.TOP_UP) "已在住理生活核对充值到账" else "已核实这笔消费",
                color = c.text, fontSize = 13.sp,
            )
        }
        val value = ZhuliWallet.cents(amount)?.takeIf { it > 0 }
        Button(
            enabled = checked && value != null, modifier = Modifier.fillMaxWidth(),
            onClick = {
                if (checked && value != null) {
                    change(ZhuliWallet.add(entries, WalletEntry(kind, value, System.currentTimeMillis(), WalletSource.MANUAL)))
                    checked = false
                    amount = ""
                }
            },
        ) { Text("保存账单") }
    } else {
        Text("登录本人的学校账号后可记账。", color = c.muted, fontSize = 13.sp)
    }
    if (entries.isEmpty()) Text("暂无本机记录", color = c.muted, fontSize = 14.sp)
    entries.forEachIndexed { index, entry ->
        HorizontalDivider(color = c.divider)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${entry.kind.label} · ${ZhuliWallet.money(entry.cents)} 元", color = c.text,
                    style = TabNumStyle, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text("${entry.source.label} · ${entry.time()}", color = c.muted, style = TabNumStyle, fontSize = 12.sp)
            }
            if (canWrite) TextButton(onClick = {
                if (deleting == index) {
                    change(entries.toMutableList().apply { removeAt(index) })
                    deleting = null
                } else deleting = index
            }) { Text(if (deleting == index) "确认删除" else "删除", color = c.mustInk) }
        }
    }
}
