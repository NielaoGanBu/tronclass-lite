package top.nyqking.kb.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import top.nyqking.wallet.*

typealias BathScanner = @Composable (onCode: (String) -> Unit, close: () -> Unit) -> Unit
val LocalBathScanner = staticCompositionLocalOf<BathScanner?> { null }
val LocalBathHandoff = compositionLocalOf<BathScanHandoff?> { null }

/** Shared camera to campus tab. Never store raw codes, save this state or cross a login change. */
class BathScanHandoff internal constructor(
    internal val access: WalletAccess, internal val login: WalletLogin.Connected,
) {
    internal var pending by mutableStateOf<BathReference?>(null)
        private set
    private var seen = 0L

    internal fun water(): BathControl? = if (access.login.value === login)
        (access as? BathWaterAccess)?.waterFor(login) else null

    fun needsOrderCheck() = water()?.state?.value?.unresolved == true

    fun offer(ref: BathReference): Boolean {
        if (access.login.value !== login || ref.mac || !ref.value.matches(Regex("[0-9]{7}"))) return false
        seen = android.os.SystemClock.elapsedRealtime()
        pending = ref
        return true
    }

    internal fun take(current: WalletLogin.Connected): BathReference? {
        val ref = pending ?: return null
        pending = null
        return ref.takeIf { current === login && access.login.value === login &&
            android.os.SystemClock.elapsedRealtime() - seen in 0..15_000L }
    }
}

@Composable
internal fun BathDeviceButton(
    access: BathDeviceAccess, login: WalletLogin.Connected, enabled: Boolean,
    water: BathControl?, state: BathState, foreground: Boolean,
) {
    val owner = login.owner
    val scanner = LocalBathScanner.current
    val c = LocalKbColors.current
    val scope = rememberCoroutineScope()
    val activity = LocalActivity.current as? ComponentActivity
    val active by rememberUpdatedState(foreground)
    var saved by remember { mutableStateOf(access.savedBathId(owner)) }
    var sheet by remember { mutableStateOf(false) }
    var scan by remember { mutableStateOf<Any?>(null) }
    var manual by remember { mutableStateOf("") }
    var reference by remember { mutableStateOf<BathReference?>(null) }
    var legacy by remember { mutableStateOf<BathDevice?>(null) }
    var loading by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf("") }

    fun live(): Boolean = active && sheet && activity != null && !activity.isFinishing &&
        !activity.isDestroyed && activity.lifecycle.currentState == Lifecycle.State.RESUMED &&
        (access as? WalletAccess)?.login?.value === login

    DisposableEffect(activity, water) {
        val observer = LifecycleEventObserver { _, event ->
            // Also invalidate a delayed click when pause + resume happen between two reads.
            if (event == Lifecycle.Event.ON_PAUSE) water?.leave()
        }
        activity?.lifecycle?.addObserver(observer)
        onDispose { activity?.lifecycle?.removeObserver(observer) }
    }

    fun reset() {
        water?.leave(dismissReceipt = true)
        manual = ""
        reference = null
        legacy = null
        info = ""
    }
    fun dismiss() {
        sheet = false
        reset()
    }
    fun unlink() {
        try {
            access.saveBathDevice(owner, null)
            saved = null
            dismiss()
        } catch (_: Exception) { info = "未能解除关联，请重试。" }
    }
    fun lookup(ref: BathReference) {
        if (!active || loading) return
        info = ""
        legacy = null
        reference = ref
        if (water != null) {
            scope.launch { if (sheet && active) water.inspect(ref) }
            return
        }
        loading = true
        scope.launch {
            try {
                val result = access.findBathDevice(owner, ref)
                currentCoroutineContext().ensureActive()
                if (sheet && reference === ref) legacy = result
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                info = "未能核实设备。请检查校区、设备编号和网络。"
            } finally { loading = false }
        }
    }
    fun openScanner() {
        reset()
        sheet = scanner == null
        if (scanner != null) scan = Any()
    }
    val handoff = LocalBathHandoff.current
    HoldCampusNotices(scan != null || sheet || handoff?.pending != null)
    LaunchedEffect(handoff, handoff?.pending) {
        val ref = handoff?.take(login) ?: return@LaunchedEffect
        if (water != null && active) {
            scan = null
            sheet = true
            if (state.use == null) {
                reset()
                lookup(ref)
            }
        }
    }

    val use = state.use
    val busy = loading || state.busy
    val label = when {
        use?.terminal == true -> "查看结算"
        state.unresolved -> if (use?.canEnd == true && state.problem == null) "查看并结束" else "核对用水"
        state.work == BathWork.STARTING -> "正在核对"
        water != null -> "扫码洗浴"
        saved == null -> "扫码关联"
        else -> "水控设备"
    }
    Button(
        enabled = (if (use != null) foreground else enabled) && scan == null,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = RoundedCornerShape(14.dp),
        contentPadding = PaddingValues(horizontal = 6.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (state.unresolved) c.mustSoft else c.accent,
            contentColor = if (state.unresolved) c.mustInk else c.onAccent,
        ),
        onClick = {
            when {
                use != null || state.work == BathWork.STARTING -> sheet = true
                water == null && saved != null -> { reset(); sheet = true }
                else -> openScanner()
            }
        },
    ) {
        if (use == null && water != null && !busy) {
            MenuIcon(MenuGlyph.SCAN, LocalContentColor.current, 18.dp)
            Spacer(Modifier.width(6.dp))
        }
        Text(label, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    }

    val ticket = scan
    if (ticket != null && scanner != null) {
        scanner({ raw ->
            if (ticket === scan) {
                scan = null
                sheet = true
                val ref = BathReference.parse(raw)
                if (ref == null) info = "未识别为住理水控码，请重新扫码或输入设备编号。"
                else lookup(ref)
            }
        }, {
            if (ticket === scan) {
                scan = null
                sheet = true
            }
        })
    }
    if (!sheet) return
    KbSheet(onDismiss = ::dismiss, secure = true) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val preview = state.preview
            val device = preview?.device ?: legacy
            BathDetails(login, water, state, device, busy, enabled, foreground, ::live, ::dismiss)
            if (use != null || state.work == BathWork.STARTING) return@Column
            if (device != null) {
                if (device.id != saved) {
                    TextButton(onClick = {
                        try {
                            access.saveBathDevice(owner, device)
                            saved = device.id
                            info = "已保存为常用设备，仅本机可见"
                        } catch (_: Exception) { info = "未能保存，请重新核对账号。" }
                    }, enabled = enabled && !busy, modifier = Modifier.fillMaxWidth()) {
                        Text(when {
                            water != null -> if (saved == null) "保存为常用设备" else "替换常用设备"
                            saved == null -> "确认关联"
                            else -> "替换已关联设备"
                        })
                    }
                }
            } else if (!busy && reference == null) {
                Text(if (water == null) "仅保存常用设备，不下单或扣费。" else "扫码或查询只核对设备，确认开水后才会下单。",
                    color = c.muted, fontSize = 14.sp)
                OutlinedTextField(
                    value = manual, onValueChange = {
                        if (it.length <= 96) {
                            manual = it
                            info = ""
                        } else {
                            manual = ""
                            info = "输入过长，请只输入编号或 MAC。"
                        }
                    },
                    label = { Text("设备编号或 MAC") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                )
            }
            if (info.isNotEmpty()) Text(info, color = c.text)
            val ref = reference ?: BathReference.parse(manual)
            if (!busy && ref != null && (device == null || preview?.block != null)) {
                Button({ lookup(ref) }, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                    shape = RoundedCornerShape(KbShape.card)) {
                    Text(if (reference == null) "查询设备" else "重新核对设备", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
            }
            if (!busy && device == null) saved?.let { id ->
                HorizontalDivider(color = c.divider)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton({ BathReference.parse(id)?.let(::lookup) }, enabled = enabled) { Text("常用设备 · 尾号 ${id.takeLast(4)}") }
                    TextButton(onClick = ::unlink, enabled = enabled) { Text("解除关联", color = c.mustInk) }
                }
            }
            if (device != null && saved == device.id && !busy) {
                TextButton(onClick = ::unlink, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                    Text("解除关联", color = c.mustInk)
                }
            }
            if (!busy) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                if (scanner != null) TextButton(onClick = ::openScanner, enabled = enabled) { Text("重新扫码") }
                if (reference != null || device != null) TextButton(onClick = ::reset, enabled = enabled) {
                    Text("手动输入编号")
                }
            }
        }
    }
}


/** Both entry points use the very same quote, confirmation, stop and settlement actions. */
@Composable
internal fun BathDetails(
    login: WalletLogin.Connected, water: BathControl?, state: BathState, device: BathDevice?,
    busy: Boolean, enabled: Boolean, foreground: Boolean, live: () -> Boolean,
    onDismiss: () -> Unit, inline: Boolean = false,
) {
    val c = LocalKbColors.current
    val use = state.use
    val scope = rememberCoroutineScope()
    val allowed by rememberUpdatedState(enabled)
    val preview = state.preview
    val reason = state.problem ?: preview?.block
    val heading = when {
        water == null -> "关联水控设备"
        state.work == BathWork.ENDING -> "正在请求结束用水"
        state.stopRefused -> "停水未成功"
        use != null && state.problem != null && use.canEnd -> "用水状态待核对"
        use != null -> use.title()
        state.work == BathWork.STARTING -> "正在核对开水请求"
        reason != null -> reason.title()
        busy -> "正在核对设备"
        device != null -> "确认洗浴设备"
        else -> "水控洗浴"
    }
    Text(heading, fontSize = 21.sp, color = c.text, fontWeight = FontWeight.Bold)
    Text(login.project.name, color = c.muted, fontSize = 14.sp)
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (use != null && water != null) {
        BathOrderContent(use, state, foreground,
            onCheck = { scope.launch { if (live()) water.checkOrder(manual = true) } },
            onConfirmReceipt = { scope.launch { if (live()) water.confirmReceipt(use) } },
            onEnd = { scope.launch { if (live() && water.state.value.use === use) water.end(use, live) } },
            onDismiss = onDismiss, showWalletReturn = !inline,
        )
        return
    }
    if (state.work == BathWork.STARTING) {
        Text("正在核对设备、价格和订单。请勿重复操作，关闭页面不会结束用水。", color = c.mustInk)
        return
    }
    state.problem?.let { BathProblemNote(it.hint(), state.fault) }
    if (device != null) {
        BathDeviceInfo(device, preview)
        if (preview?.ready == true && water != null) {
            Text("请核对设备编号和位置。确认后先查询实时状态，设备可用才会开水，并按以上规则从住理余额扣费。", color = c.muted,
                fontSize = 14.sp, lineHeight = 20.sp)
            Button(
                enabled = enabled && !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                shape = RoundedCornerShape(KbShape.card),
                onClick = {
                    scope.launch {
                        if (live() && water.state.value.preview === preview) water.start(preview) { live() && allowed }
                    }
                },
            ) { Text("确认开水", fontWeight = FontWeight.Bold, fontSize = 18.sp) }
        }
    }
}
