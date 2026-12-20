package top.nyqking.kb.ui

import android.security.KeyChain
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import kotlinx.coroutines.launch
import top.nyqking.kb.DormEndpoint
import top.nyqking.kb.DormNetwork
import top.nyqking.kb.DormProblem
import top.nyqking.kb.DormTunnel

internal fun privateNetworkMessage(problem: DormProblem): String = when (problem) {
    DormProblem.DEVICE_CERTIFICATE -> "设备证书不可用或已过期，请在电费网络中重新选择。"
    DormProblem.DEVICE_KEY -> "手机无法使用系统密钥库，请检查设备安全设置。"
    DormProblem.PAIRING_REQUIRED -> "设备未获授权或配对码已失效。请联系管理员核实后重试。"
    DormProblem.PENDING_APPROVAL -> "设备等待管理员批准，请在电费网络中查看指纹并重试。"
    DormProblem.APPROVAL_TIMEOUT -> "已等待约 2 分钟，自动检查已停止。管理员批准后可再试。"
    DormProblem.RATE_LIMITED -> "签发请求过于频繁，请稍后重试。"
    DormProblem.ENROLL_FAILED -> "暂时无法签发有效的设备证书，请稍后重试。"
    DormProblem.ENROLL_NETWORK -> "设备授权服务连接中断，请切换网络后重试（E-NET）。"
    DormProblem.ENROLL_TIMEOUT -> "设备授权服务响应超时，请切换网络后重试（E-TIME）。"
    DormProblem.ENROLL_TLS -> "无法验证设备授权服务的安全连接（E-TLS）。请检查网络代理及系统时间。"
    DormProblem.RELAY_TLS -> "设备认证握手未完成（R-TLS）。请切换网络后重试。"
    DormProblem.RELAY_NO_IDENTITY -> "未能出示设备证书（R-ID）。请在电费网络中重新验证连接。"
    DormProblem.RELAY_TRUST -> "无法验证中转服务器证书（R-CERT），已停止连接。"
    DormProblem.RELAY_TIMEOUT -> "校外查询连接超时（R-TIME），请稍后重试。"
    DormProblem.SCHOOL_TLS -> "校方加密连接未建立。请检查私有接入到学校的网络及证书。"
    DormProblem.INVALID_NETWORK -> "接入配置不完整，请重新设置电费网络。"
    DormProblem.INVALID_RESPONSE -> "未收到预期的学校认证跳转，请核对接入服务。"
    else -> "私有接入暂时不可达，请检查网络、地址和端口后重试。"
}

@Composable
internal fun DormNetworkBar(network: DormNetwork, provisioned: Boolean = false, onClick: () -> Unit) {
    val c = LocalKbColors.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text("宿舍生活", color = c.text, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Row(
            Modifier.clip(RoundedCornerShape(12.dp)).bouncyClick(role = Role.Button, onClick = onClick)
                .heightIn(min = 44.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("电费网络", color = c.muted, fontSize = 12.sp)
            Text(
                when (network) {
                    DormNetwork.Direct -> if (provisioned) "校外查询" else "学校直连"
                    DormNetwork.Invalid -> "待设置"
                    is DormNetwork.Automatic -> "校外已启用"
                    is DormNetwork.Private -> "私有接入"
                },
                color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            )
            IconChevron(left = false, color = c.accent, size = 10.dp)
        }
    }
}

@Composable
internal fun DormNetworkSheet(
    current: DormNetwork,
    canConfigure: Boolean,
    automatic: DormNetwork.Automatic?,
    startPairing: Boolean,
    preferAutomatic: Boolean = false,
    importDigest: String = "",
    onImported: () -> Unit = {},
    onChange: (DormNetwork) -> Unit,
    onDismiss: () -> Unit,
    foreground: Boolean = true,
) {
    val c = LocalKbColors.current
    val context = LocalContext.current.applicationContext
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    val saved = current as? DormNetwork.Private
    val offCampusTab = when {
        automatic != null -> "自动配对"
        importDigest.isNotEmpty() -> "校外接入"
        else -> null
    }
    val modes = listOfNotNull("学校直连", offCampusTab,
        if (offCampusTab == null || saved != null || current == DormNetwork.Invalid || automatic == null && canConfigure) "手动接入" else null)
    var selectedMode by remember(current, automatic, startPairing, preferAutomatic, offCampusTab, canConfigure) {
        mutableStateOf(when {
            offCampusTab != null && (preferAutomatic || startPairing || current is DormNetwork.Automatic) -> offCampusTab
            saved != null || current == DormNetwork.Invalid -> "手动接入"
            else -> "学校直连"
        })
    }
    var host by remember { mutableStateOf(saved?.endpoint?.host.orEmpty()) }
    var port by remember { mutableStateOf(saved?.endpoint?.port?.toString().orEmpty()) }
    var address by remember { mutableStateOf(saved?.endpoint?.ipv4.orEmpty()) }
    var alias by remember { mutableStateOf(saved?.alias) }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    val endpoint = DormEndpoint.parse(host, port.ifEmpty { "9443" }, address)
    val identity = alias
    val choice = if (identity != null && endpoint != null) DormNetwork.Private(endpoint, identity) else null
    var importError by remember { mutableStateOf(false) }
    val importer = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) scope.launch {
            busy = true
            val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    require(uri.scheme == "content")
                    val text = checkNotNull(context.contentResolver.openInputStream(uri)).use { stream ->
                        val buffer = ByteArray(513)
                        var n = 0
                        while (n < buffer.size) {
                            val len = stream.read(buffer, n, buffer.size - n)
                            if (len < 0) break
                            require(len > 0)
                            n += len
                        }
                        require(n < buffer.size)
                        String(buffer, 0, n, Charsets.UTF_8)
                    }
                    val relay = checkNotNull(top.nyqking.kb.RelayProfile.parse(text, importDigest))
                    top.nyqking.kb.RelayProfile.save(context, relay)
                }.isSuccess
            }
            busy = false
            importError = !ok
            if (ok) onImported()
        }
    }
    fun edited() {
        // 已选择的设备证书只对刚才确认的地址有效，不能静默改发给另一个站点。
        alias = null
        feedback = null
    }
    KbSheet(onDismiss, secure = true) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("电费网络", color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth().background(c.surfaceSubtle, RoundedCornerShape(14.dp)).padding(4.dp)) {
                modes.forEach { label ->
                    val selected = selectedMode == label
                    Text(
                        label, color = if (selected) c.onAccent else c.text,
                        fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(11.dp))
                            .then(if (selected) Modifier.background(c.accent) else Modifier)
                            .selectable(selected, enabled = !busy, role = Role.Tab) { selectedMode = label; feedback = null }
                            .padding(vertical = 12.dp),
                    )
                }
            }
            if (selectedMode == "学校直连") {
                Text("直接访问学校宿舍系统。校外网络可能无法连接，可切换到本人配置的私有接入。",
                    color = c.muted, fontSize = 14.sp, lineHeight = 21.sp)
                if (current != DormNetwork.Direct) {
                    Text("切换后清除本机接入参数与自动签发的证书。设备密钥可在自动配对页另行删除，手动安装的系统证书不受影响。",
                        color = c.muted, fontSize = 13.sp, lineHeight = 19.sp)
                }
                SheetButton(if (current == DormNetwork.Direct) "完成" else "切换到学校直连", true) {
                    if (current == DormNetwork.Direct) onDismiss() else onChange(DormNetwork.Direct)
                }
            } else if (!canConfigure) {
                Text("登录本人的上理学校账号后可设置私有接入。演示模式不会发起请求。", color = c.muted, lineHeight = 21.sp)
                SheetButton("知道了", true, onDismiss)
            } else if (selectedMode == "校外接入") {
                Text("校外查询宿舍电费", color = c.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text("首次使用请导入管理员提供的 .usst 配置文件，再申请设备授权。测试版的配置和授权不会自动迁移到正式版。",
                    color = c.muted, fontSize = 14.sp, lineHeight = 21.sp)
                SheetButton(if (busy) "正在导入…" else "导入校外查询配置", !busy) {
                    importer.launch(arrayOf("*/*"))
                }
                if (importError) Text("配置无效或不适用于此版本，请向管理员核对。", color = c.mustInk)
            } else if (selectedMode == "自动配对" && automatic != null) {
                AutomaticPairing(
                    network = automatic, paired = current is DormNetwork.Automatic, fromFailure = startPairing,
                    foreground = foreground,
                    onBusy = { busy = it },
                    onUse = { onChange(automatic) },
                    onForget = { onChange(DormNetwork.Direct) },
                )
            } else {
                Text(
                    "仅用于查询本人宿舍电费。请先在系统设置中安装专用客户端证书，勿选择其他用途的证书。校方登录仍在手机上完成。",
                    color = c.muted, fontSize = 13.sp, lineHeight = 19.sp,
                )
                OutlinedTextField(
                    value = host,
                    onValueChange = { edited(); host = it.take(253) },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    label = { Text("服务域名") }, singleLine = true, enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = address,
                        onValueChange = { edited(); address = it.take(32) },
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        label = { Text("公网 IPv4（可选）", fontSize = 13.sp) },
                        enabled = !busy, singleLine = true, modifier = Modifier.weight(1.85f),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                    )
                    OutlinedTextField(
                        value = port,
                        onValueChange = { edited(); port = it.take(6) },
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        label = { Text("端口（选填）", fontSize = 13.sp) }, singleLine = true, enabled = !busy,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(
                    if (host.isNotBlank() && endpoint == null) "请输入有效公网域名和端口，IPv4 可留空，不能使用内网地址。"
                    else "域名使用 CDN 时可单独指定连接 IP。证书始终按域名验证。",
                    color = if (host.isNotBlank() && endpoint == null) c.mustInk else c.muted,
                    fontSize = 12.sp, lineHeight = 18.sp,
                )
                OutlinedButton(
                    enabled = endpoint != null && !busy && activity != null,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        if (activity == null || endpoint == null) return@OutlinedButton
                        busy = true
                        feedback = null
                        try {
                            KeyChain.choosePrivateKeyAlias(
                                activity, { selected ->
                                    scope.launch {
                                        busy = false
                                        if (!selected.isNullOrBlank()) alias = selected
                                        else feedback = "已取消选择，未更改接入设置。"
                                    }
                                },
                                arrayOf("EC", "RSA"), null, null, -1, alias,
                            )
                        } catch (_: Exception) {
                            busy = false
                            feedback = "系统未能打开证书选择器，请检查设备设置。"
                        }
                    },
                ) { Text(if (alias == null) "选择设备证书" else "已选设备证书 · 重新选择") }
                feedback?.let {
                    Text(it, color = c.text, fontSize = 13.sp, lineHeight = 19.sp,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        modifier = Modifier.weight(1f), enabled = choice != null && !busy,
                        onClick = {
                            if (choice == null) return@OutlinedButton
                            busy = true
                            feedback = "正在匿名验证双层连接…"
                            scope.launch {
                                try {
                                    val error = DormTunnel.probe(context, choice)
                                    feedback = if (error == null) "连接验证通过。保存后可手动查询电费。" else privateNetworkMessage(error)
                                } finally {
                                    busy = false
                                }
                            }
                        },
                    ) { Text("测试连接") }
                    Button(
                        modifier = Modifier.weight(1f), enabled = choice != null && !busy,
                        onClick = { choice?.let(onChange) },
                    ) { Text("保存并启用") }
                }
            }
        }
    }
}
