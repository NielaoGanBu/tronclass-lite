package top.nyqking.kb.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import top.nyqking.wallet.BathDevice
import top.nyqking.wallet.BathDeviceAccess
import top.nyqking.wallet.BathReference
import top.nyqking.wallet.WalletLogin

typealias BathScanner = @Composable (onCode: (String) -> Unit, close: () -> Unit) -> Unit
val LocalBathScanner = staticCompositionLocalOf<BathScanner?> { null }

@Composable
internal fun BathDeviceButton(access: BathDeviceAccess, login: WalletLogin.Connected, enabled: Boolean) {
    val scanner = LocalBathScanner.current
    val c = LocalKbColors.current
    val owner = login.owner
    var saved by remember(login) { mutableStateOf(access.savedBathId(owner)) }
    var sheet by remember(login) { mutableStateOf(false) }
    var scanning by remember(login) { mutableStateOf(false) }
    var scanned by remember(login) { mutableStateOf<BathReference?>(null) }
    var invalid by remember(login) { mutableStateOf(false) }

    OutlinedButton(
        enabled = enabled, shape = RoundedCornerShape(15.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        contentPadding = PaddingValues(horizontal = 6.dp),
        onClick = {
            scanned = null
            invalid = false
            if (saved == null && scanner != null) scanning = true else sheet = true
        },
    ) { Text(if (saved == null) "扫码关联" else "水控设备", color = c.accent, fontWeight = FontWeight.SemiBold) }

    if (scanning && scanner != null) {
        scanner({ raw ->
            scanned = BathReference.parse(raw)
            invalid = scanned == null
            scanning = false
            sheet = true
        }, { scanning = false; sheet = true })
    }
    if (!sheet) return
    KbSheet(onDismiss = { sheet = false }, secure = true) {
        val scope = rememberCoroutineScope()
        var manual by remember { mutableStateOf("") }
        var found by remember { mutableStateOf<BathDevice?>(null) }
        var busy by remember { mutableStateOf(false) }
        var info by remember { mutableStateOf("") }
        val ref = scanned ?: BathReference.parse(manual)
        fun lookup(reference: BathReference) {
            if (busy || !enabled) return
            busy = true
            info = ""
            found = null
            scope.launch {
                try {
                    val device = access.findBathDevice(owner, reference)
                    currentCoroutineContext().ensureActive()
                    found = device
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    info = "未能核实设备。请检查校区、设备编号和网络。"
                } finally { busy = false }
            }
        }
        LaunchedEffect(scanned, enabled) {
            if (enabled && found == null && !busy && info.isEmpty()) scanned?.let { lookup(it) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("关联水控设备", fontSize = 21.sp, color = c.text, fontWeight = FontWeight.Bold)
            Text(login.project.name, color = c.muted, fontSize = 14.sp)
            Text("只在本机保存常用设备，不会开水、下单或扣费。", color = c.muted, fontSize = 13.sp)
            if (invalid) Text("无法识别此码，可输入设备标签上的编号或蓝牙 MAC。", color = c.mustInk)
            val device = found
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (device != null) {
                Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = c.surfaceSubtle) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(device.name, color = c.text, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        if (device.location.isNotBlank()) Text(device.location, color = c.text)
                        Text("编号 ${device.id}", color = c.muted, fontSize = 14.sp)
                        Text("设备状态 · ${device.status}", color = c.accent)
                    }
                }
                if (device.id != saved) {
                    Text("请核对设备编号和位置，确认是你面前的水控设备。", color = c.muted)
                    Button(onClick = {
                        try {
                            access.saveBathDevice(owner, device)
                            saved = device.id
                            info = "已关联到当前住理账号"
                        } catch (_: Exception) { info = "未能保存，请重新核对账号。" }
                    }, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(if (saved == null) "确认关联" else "替换已关联设备")
                    }
                }
            } else if (!busy && scanned == null) {
                OutlinedTextField(
                    value = manual, onValueChange = { manual = it.take(96); invalid = false; info = "" },
                    label = { Text("设备编号或 MAC") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                )
            }
            if (!busy && device == null && ref != null) {
                Button({ lookup(ref) }, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text("查询设备") }
            }
            if (info.isNotEmpty()) Text(info, color = c.text)
            saved?.let { id ->
                HorizontalDivider(color = c.divider)
                Text("当前关联 · 尾号 ${id.takeLast(4)}", color = c.muted)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = {
                        scanned = null
                        invalid = false
                        BathReference.parse(id)?.let { lookup(it) }
                    }, enabled = enabled && !busy) { Text("查看设备") }
                    TextButton(onClick = {
                        try {
                            access.saveBathDevice(owner, null)
                            saved = null
                            sheet = false
                        } catch (_: Exception) { info = "未能解除关联，请重试。" }
                    }, enabled = enabled && !busy) { Text("解除关联", color = c.mustInk) }
                }
            }
            if (scanner != null) OutlinedButton(
                onClick = { sheet = false; scanning = true; scanned = null; invalid = false },
                enabled = enabled && !busy, modifier = Modifier.fillMaxWidth(),
            ) { Text("重新扫码") }
            if (scanned != null || found != null) TextButton(
                onClick = { scanned = null; found = null; info = ""; invalid = false; manual = "" },
                enabled = enabled && !busy, modifier = Modifier.fillMaxWidth(),
            ) { Text("手动输入编号") }
        }
    }
}
