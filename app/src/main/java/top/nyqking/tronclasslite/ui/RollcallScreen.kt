package top.nyqking.tronclasslite.ui

import android.Manifest
import android.location.Location
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import top.nyqking.tronclasslite.data.AnswerOutcome
import top.nyqking.tronclasslite.data.BeaconScanner
import top.nyqking.tronclasslite.data.Fmt
import top.nyqking.tronclasslite.data.Locator
import top.nyqking.tronclasslite.data.RadarFix
import top.nyqking.tronclasslite.data.RollcallItem
import top.nyqking.tronclasslite.data.RollcallKind
import top.nyqking.tronclasslite.data.RollcallProtocol
import top.nyqking.tronclasslite.data.SessionExpiredException

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RollcallScreen(app: AppState) {
    val p = LocalLiteColors.current
    val scope = rememberCoroutineScope()

    var activeSheetTarget by remember { mutableStateOf<RollcallItem?>(null) }
    // /lite 详情状态：成功时记录其 use_beacon（可能缺失为 null）；最终三态由列表最新值实时推导
    var liteSucceeded by remember { mutableStateOf(false) }
    var liteValue by remember { mutableStateOf<Boolean?>(null) }
    // 本次弹窗会话中已观测到的列表显式 use_beacon（true > false > null 单调保留），后续轮询缺字段不会把它退回 null
    var observedListUseBeacon by remember { mutableStateOf<Boolean?>(null) }
    var detailLoading by remember { mutableStateOf(false) }
    var detailFailed by remember { mutableStateOf(false) }
    var manualBluetooth by remember { mutableStateOf(false) }
    var detailJob by remember { mutableStateOf<Job?>(null) }
    // 详情请求令牌：重试会取消旧请求，旧请求的结果与 finally 都不得改写新请求的状态
    var detailToken by remember { mutableStateOf(0L) }

    fun loadRadarDetail(item: RollcallItem) {
        detailJob?.cancel()
        val token = ++detailToken
        detailLoading = true
        detailFailed = false
        fun current() = token == detailToken && activeSheetTarget?.id == item.id
        detailJob = scope.launch {
            try {
                val detail = app.api.rollcallDetail(item.id, item.courseName)
                if (current()) {
                    liteValue = detail.useBeacon
                    liteSucceeded = true
                    detailFailed = false
                }
            } catch (_: SessionExpiredException) {
                // 会话过期：不回退、不允许提交，直接重新登录
                if (token == detailToken) {
                    activeSheetTarget = null
                    app.handleExpired()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (current()) {
                    liteSucceeded = false
                    liteValue = null
                    detailFailed = true
                }
            } finally {
                if (token == detailToken) detailLoading = false
            }
        }
    }

    fun openRollcallSheet(item: RollcallItem) {
        if (item.kind == RollcallKind.QR) {
            app.openScan(ScanTarget.RollcallQr(item.id, item.courseName))
            return
        }
        detailJob?.cancel()
        detailToken++
        liteSucceeded = false
        liteValue = null
        observedListUseBeacon = item.useBeacon
        manualBluetooth = false
        detailFailed = false
        detailLoading = false
        activeSheetTarget = item
        if (item.kind == RollcallKind.RADAR) loadRadarDetail(item)
    }

    val live = app.rollcalls.filter { Fmt.attendanceBucket(it) == Fmt.AttendanceBucket.IN_PROGRESS }
    val history = app.rollcalls.filter { Fmt.attendanceBucket(it) != Fmt.AttendanceBucket.IN_PROGRESS }
    val totalCards = (1 + (if (live.isNotEmpty()) live.size else 1) + history.size).coerceAtLeast(2)

    LiteElasticOverscrollBox(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 顶部快捷扫码重点卡（SpotCard）
            item(key = "scan_banner") {
                LiteElasticCard(index = 0, totalCount = totalCards) {
                    SpotCard(onClick = { app.openScan(ScanTarget.Smart) }) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(if (live.isNotEmpty()) p.signal else Color(0xFF66C28F)),
                                    )
                                    Text(
                                        text = when {
                                            app.rollcallError != null -> "同步异常，列表可能不是最新"
                                            live.isNotEmpty() -> "进行中 ${live.size} 场"
                                            else -> "每 4 秒自动监测"
                                        },
                                        color = p.spotMute,
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                                Text(
                                    text = "点击扫码 →",
                                    color = p.spotMute,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Color.White.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    LiteIconView(LiteIcon.Scan, tint = p.spotInk, size = 22.dp)
                                }
                                Spacer(Modifier.width(13.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "扫一扫点名二维码",
                                        color = p.spotInk,
                                        fontSize = 16.5.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        text = "对准教室大屏二维码，确认后直连学校提交",
                                        color = p.spotMute,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (live.isNotEmpty()) {
                item(key = "live_head") {
                    SectionLabel(
                        title = "正在进行",
                        trailing = if (app.rollcallError != null) "上次同步结果" else "${live.size} 场 · 自动同步",
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                items(live.size, key = { idx -> "live_${live[idx].id}" }) { idx ->
                    val item = live[idx]
                    LiteElasticCard(index = 1 + idx, totalCount = totalCards) {
                        RollcallCard(item = item, isLive = true, onAction = { openRollcallSheet(item) })
                    }
                }
            } else {
                // 固定单一空态卡片：刷新时原地更新按钮文案，绝不卸载/重建卡片导致闪烁
                item(key = "live_empty_card") {
                    LiteElasticCard(index = 1, totalCount = totalCards) {
                        GlassCard {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 22.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Surface(
                                    modifier = Modifier.size(46.dp),
                                    shape = CircleShape,
                                    color = p.cardAlt,
                                    border = BorderStroke(0.75.dp, p.line),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        LiteIconView(LiteIcon.Radar, tint = p.primary, size = 21.dp)
                                    }
                                }
                                Spacer(Modifier.height(12.dp))
                                Text(
                                    text = app.rollcallError ?: when {
                                        app.hasLoadedRollcalls -> "当前没有进行中的点名"
                                        app.loadingRollcalls || app.loadingCourses -> "正在同步今日点名…"
                                        else -> "尚未同步今日点名"
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = p.ink,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = if (app.rollcallError != null) {
                                        "暂时无法确认有无进行中的点名"
                                    } else {
                                        "数字、二维码、自主或雷达点名发起后会自动显示"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = p.ink3,
                                )
                                Spacer(Modifier.height(14.dp))
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = p.primarySoft,
                                    border = BorderStroke(0.75.dp, p.primary.copy(alpha = 0.22f)),
                                    modifier = Modifier
                                        .widthIn(min = 108.dp)
                                        .springClickable(enabled = !app.loadingRollcalls) {
                                            app.loadRollcalls(quiet = false)
                                        },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                    ) {
                                        if (app.loadingRollcalls) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(12.dp),
                                                strokeWidth = 1.7.dp,
                                                color = p.primary,
                                            )
                                            Spacer(Modifier.width(6.dp))
                                        }
                                        Text(
                                            text = if (app.loadingRollcalls) "刷新中" else "立即刷新",
                                            color = p.primary,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (history.isNotEmpty()) {
                val baseIdx = 1 + if (live.isNotEmpty()) live.size else 1
                item(key = "history_head") {
                    SectionLabel(
                        title = "今日点名记录",
                        trailing = "${history.size} 场",
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                items(history.size, key = { idx -> "hist_${history[idx].id}" }) { idx ->
                    val item = history[idx]
                    LiteElasticCard(index = baseIdx + idx, totalCount = totalCards) {
                        RollcallCard(item = item, isLive = false, onAction = { openRollcallSheet(item) })
                    }
                }
            }
        }
    }

    val target = activeSheetTarget
    if (target != null) {
        // 弹窗按点名 ID 动态读取列表最新条目：后续刷新补回的显式 use_beacon 会实时生效（true > false > null）
        val latestListUseBeacon = app.rollcalls.firstOrNull { it.id == target.id }?.useBeacon
        val observed = RollcallProtocol.mergeUseBeacon(observedListUseBeacon, latestListUseBeacon)
        SideEffect {
            if (observedListUseBeacon != observed) observedListUseBeacon = observed
        }
        val resolvedUseBeacon = RollcallProtocol.resolveSheetUseBeacon(
            openedListValue = observed,
            latestListValue = latestListUseBeacon,
            liteSucceeded = liteSucceeded,
            liteValue = liteValue,
            liteFailed = detailFailed,
        )
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = {
                detailJob?.cancel()
                activeSheetTarget = null
            },
            sheetState = sheetState,
            containerColor = p.card,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        ) {
            RollcallActionSheet(
                app = app,
                item = target,
                resolvedUseBeacon = resolvedUseBeacon,
                detailLoading = detailLoading,
                detailFailed = detailFailed,
                manualBluetooth = manualBluetooth,
                onManualBluetoothChange = { manualBluetooth = it },
                onRetryDetail = { loadRadarDetail(target) },
                onDismiss = {
                    detailJob?.cancel()
                    activeSheetTarget = null
                },
            )
        }
    }
}

@Composable
private fun RollcallCard(
    item: RollcallItem,
    isLive: Boolean,
    onAction: () -> Unit,
) {
    val p = LocalLiteColors.current
    val bucket = Fmt.attendanceBucket(item)
    val statusColor = when (bucket) {
        Fmt.AttendanceBucket.ON_CALL -> p.ok
        Fmt.AttendanceBucket.LATE -> p.amber
        Fmt.AttendanceBucket.LEAVE -> p.accent
        Fmt.AttendanceBucket.ABSENT -> p.signal
        Fmt.AttendanceBucket.IN_PROGRESS -> p.primary
        Fmt.AttendanceBucket.OTHER -> p.ink3
    }
    val statusBg = when (bucket) {
        Fmt.AttendanceBucket.ON_CALL -> p.okSoft
        Fmt.AttendanceBucket.LATE -> p.amberSoft
        Fmt.AttendanceBucket.LEAVE -> p.accentSoft
        Fmt.AttendanceBucket.ABSENT -> p.signalSoft
        Fmt.AttendanceBucket.IN_PROGRESS -> p.primarySoft
        Fmt.AttendanceBucket.OTHER -> p.cardAlt
    }

    GlassCard(onClick = if (isLive && item.kind != RollcallKind.MANUAL) onAction else null) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(courseColorOf(item.courseId)),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = item.courseName.ifBlank { "课程 #${item.courseId}" },
                        style = MaterialTheme.typography.titleMedium,
                        color = p.ink,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                Spacer(Modifier.width(8.dp))
                GlassBadge(
                    text = Fmt.rollcallStatusLabel(item.status, item.statusDetail),
                    fg = statusColor,
                    bg = statusBg,
                )
            }

            Spacer(Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GlassBadge(
                    text = Fmt.rollcallKindLabel(item.kind),
                    fg = p.ink2,
                    bg = p.cardAlt,
                )
                if (item.startAt != null) {
                    Text(
                        text = Fmt.shortDateTime(item.startAt),
                        style = MaterialTheme.typography.bodySmall,
                        color = p.ink3,
                    )
                }
            }

            if (isLive && item.kind != RollcallKind.MANUAL) {
                Spacer(Modifier.height(14.dp))
                val cta = when (item.kind) {
                    RollcallKind.NUMBER -> "输入数字口令签到"
                    RollcallKind.QR -> "打开相机扫码签到"
                    RollcallKind.SELF_REGISTRATION -> "一键自主签到"
                    RollcallKind.RADAR -> "获取定位雷达签到"
                    else -> "去签到"
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(p.primary)
                        .springClickable(onClick = onAction)
                        .padding(vertical = 11.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(cta, color = p.onPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun RollcallActionSheet(
    app: AppState,
    item: RollcallItem,
    resolvedUseBeacon: Boolean?,
    detailLoading: Boolean,
    detailFailed: Boolean,
    manualBluetooth: Boolean,
    onManualBluetoothChange: (Boolean) -> Unit,
    onRetryDetail: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalLiteColors.current
    // 提交守卫与 radarSignal 签名生成共用同一条件
    val useBeacon = RollcallProtocol.effectiveUseBeacon(resolvedUseBeacon, manualBluetooth)
    val beaconUnknown = item.kind == RollcallKind.RADAR && resolvedUseBeacon == null
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var numberCode by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    // 雷达定位 & 蓝牙广播状态
    val locator = remember { Locator(context) }
    val beaconScanner = remember { BeaconScanner(context) }
    var location by remember { mutableStateOf<Location?>(null) }
    var locating by remember { mutableStateOf(false) }
    var beaconHit by remember { mutableStateOf<BeaconScanner.Hit?>(null) }
    var beaconStatus by remember { mutableStateOf("等待教室蓝牙广播…") }

    fun startBeaconScan() {
        val err = beaconScanner.start { hit ->
            if (hit.rollcallId == item.id) {
                beaconHit = hit
                beaconStatus = "已收到教室广播（信号 ${hit.rssi} dBm）"
            }
        }
        if (err != null) beaconStatus = err
    }

    // 权限状态：定位是否已获批；蓝牙扫描权限是否已在本弹窗内申请过（拒绝后不再自动重复申请，避免死循环）
    var locationGranted by remember { mutableStateOf(locator.hasPermission()) }
    var beaconPermRequested by remember { mutableStateOf(false) }
    var beaconPermDenied by remember { mutableStateOf(false) }
    var permissionRequestInFlight by remember { mutableStateOf(false) }

    fun missingPermissions(): List<String> = RollcallProtocol.missingRadarPermissions(
        sdkInt = Build.VERSION.SDK_INT,
        hasLocation = locator.hasPermission(),
        needBeacon = useBeacon,
        hasBeaconPermission = beaconScanner.hasPermission(),
    )

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { _ ->
        permissionRequestInFlight = false
        // 回调里的 useBeacon 是最新值（launcher 回调随重组更新），据此决定后续动作
        locationGranted = locator.hasPermission()
        if (locationGranted && location == null && !locating) {
            scope.launch {
                locating = true
                location = locator.locate()
                locating = false
            }
        }
        if (useBeacon) {
            if (beaconScanner.hasPermission()) {
                beaconPermDenied = false
                startBeaconScan()
            } else if (beaconPermRequested) {
                beaconPermDenied = true
                beaconStatus = "未授予蓝牙扫描（附近的设备）权限，无法接收教室广播；请点「重新申请蓝牙权限」或到系统设置中开启"
            }
            // 尚未申请过蓝牙权限时，由下方 effect 在 locationGranted 变化后补申请
        }
    }

    fun requestPermissions(perms: List<String>) {
        if (perms.isEmpty() || permissionRequestInFlight) return
        if (perms.any { it == Manifest.permission.BLUETOOTH_SCAN } || (useBeacon && !beaconScanner.hasPermission())) {
            beaconPermRequested = true
        }
        permissionRequestInFlight = true
        permissionLauncher.launch(perms.toTypedArray())
    }

    // 定位只随点名变化启动一次；蓝牙要求变化不重启定位
    LaunchedEffect(item.id, item.kind) {
        if (item.kind != RollcallKind.RADAR) return@LaunchedEffect
        if (!locator.hasPermission()) {
            requestPermissions(missingPermissions())
        } else {
            locating = true
            location = locator.locate()
            locating = false
        }
    }

    // 蓝牙扫描随本场实际提交方式（effectiveUseBeacon）与定位授权状态启停；
    // 定位刚获批而 /lite 期间才得知需要蓝牙时，在这里补申请 BLUETOOTH_SCAN
    LaunchedEffect(item.id, item.kind, useBeacon, locationGranted) {
        if (item.kind != RollcallKind.RADAR) return@LaunchedEffect
        if (!useBeacon) {
            beaconScanner.stop()
            return@LaunchedEffect
        }
        // 定位权限尚未授予：等待定位授权回调，避免同时弹出两个权限请求
        if (!locationGranted) return@LaunchedEffect
        when {
            beaconScanner.hasPermission() -> {
                beaconPermDenied = false
                startBeaconScan()
            }
            !beaconPermRequested -> requestPermissions(missingPermissions())
            else -> {
                beaconPermDenied = true
                beaconStatus = "未授予蓝牙扫描（附近的设备）权限，无法接收教室广播；请点「重新申请蓝牙权限」或到系统设置中开启"
            }
        }
    }

    DisposableEffect(item.id) {
        onDispose { beaconScanner.stop() }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = item.courseName.ifBlank { Fmt.rollcallKindLabel(item.kind) },
            style = MaterialTheme.typography.titleLarge,
            color = p.ink,
        )
        Text(Fmt.rollcallKindLabel(item.kind), style = MaterialTheme.typography.bodySmall, color = p.ink3)

        when (item.kind) {
            RollcallKind.NUMBER -> {
                OutlinedTextField(
                    value = numberCode,
                    onValueChange = { if (it.length <= 8) numberCode = it.filter(Char::isDigit) },
                    label = { Text("输入老师公布的 4 位数字口令") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            RollcallKind.SELF_REGISTRATION -> {
                Text("老师开启了自主点名，点击下方按钮立即登记出勤。", color = p.ink2, style = MaterialTheme.typography.bodyMedium)
            }

            RollcallKind.RADAR -> {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = p.cardAlt,
                    border = BorderStroke(0.75.dp, p.line),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = when {
                                locating -> "正在获取手机 GPS 位置…"
                                location != null -> "已定位：精度 ±${location!!.accuracy.toInt()} 米（将自动转 GCJ-02 提交）"
                                else -> "尚未拿到定位，请确认位置服务与权限已开启"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (location != null) p.ok else p.ink2,
                        )
                        when {
                            detailLoading && !useBeacon -> Text(
                                text = "正在确认本场是否需要教室蓝牙…",
                                style = MaterialTheme.typography.bodySmall,
                                color = p.ink3,
                            )
                            useBeacon -> {
                                Text(
                                    text = "教室蓝牙广播：$beaconStatus",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (beaconHit != null) p.ok else p.amber,
                                )
                                if (beaconPermDenied) {
                                    OutlinedButton(onClick = {
                                        beaconPermDenied = false
                                        beaconStatus = "等待教室蓝牙广播…"
                                        requestPermissions(missingPermissions())
                                    }) {
                                        Text("重新申请蓝牙权限", fontSize = 12.5.sp)
                                    }
                                }
                            }
                            resolvedUseBeacon == false -> Text(
                                text = "本场无需教室蓝牙，按普通 GPS 雷达签到",
                                style = MaterialTheme.typography.bodySmall,
                                color = p.ink3,
                            )
                        }
                    }
                }
                if (beaconUnknown && !detailLoading) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = p.amberSoft,
                        border = BorderStroke(0.75.dp, p.amber.copy(alpha = 0.3f)),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = if (detailFailed) {
                                    "无法确认是否需要蓝牙：读取点名详情失败。可重试，或手动选择提交方式。"
                                } else {
                                    "无法确认是否需要蓝牙，请手动选择提交方式。"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = p.amber,
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedButton(onClick = onRetryDetail) {
                                    Text("重试获取详情", fontSize = 12.5.sp)
                                }
                                OutlinedButton(onClick = { onManualBluetoothChange(!manualBluetooth) }) {
                                    Text(
                                        text = if (manualBluetooth) "需要蓝牙：已开启" else "需要蓝牙：未开启",
                                        fontSize = 12.5.sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            else -> Unit
        }

        feedback?.let { (ok, msg) ->
            Surface(shape = RoundedCornerShape(12.dp), color = if (ok) p.okSoft else p.signalSoft) {
                Text(
                    text = msg,
                    color = if (ok) p.ok else p.signal,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                )
            }
        }

        val readyToSubmit = when (item.kind) {
            RollcallKind.NUMBER -> numberCode.isNotBlank() && !busy
            RollcallKind.SELF_REGISTRATION -> !busy
            RollcallKind.RADAR -> RollcallProtocol.radarReadyToSubmit(
                busy = busy,
                hasLocation = location != null,
                detailLoading = detailLoading,
                effectiveUseBeacon = useBeacon,
                hasBeaconHit = beaconHit != null,
            )
            else -> false
        }

        Button(
            onClick = {
                if (item.kind == RollcallKind.RADAR) {
                    RollcallProtocol.radarSubmitBlockReason(useBeacon, app.store.userId)?.let { reason ->
                        feedback = false to reason
                        return@Button
                    }
                }
                busy = true
                feedback = null
                scope.launch {
                    val result = runCatching {
                        when (item.kind) {
                            RollcallKind.NUMBER -> app.api.answerNumberRollcall(item.id, numberCode)
                            RollcallKind.SELF_REGISTRATION -> app.api.answerSelfRollcall(item.id)
                            RollcallKind.RADAR -> {
                                val loc = location!!
                                val hit = beaconHit
                                app.api.answerRadarRollcall(
                                    rollcallId = item.id,
                                    fix = loc.toRadarFix(),
                                    effectiveUseBeacon = useBeacon,
                                    beaconMessage = hit?.message,
                                    beaconTimestampMs = hit?.timestamp,
                                )
                            }
                            else -> throw IllegalStateException("不支持的签到方式")
                        }
                    }
                    if (result.exceptionOrNull() is SessionExpiredException) {
                        busy = false
                        onDismiss()
                        app.handleExpired()
                        return@launch
                    }
                    val outcome = result.getOrElse { e -> AnswerOutcome(false, e.message ?: "请求失败") }
                    busy = false
                    feedback = outcome.ok to outcome.message
                    if (outcome.ok) {
                        app.showNotice(outcome.message)
                        app.loadRollcalls(quiet = true)
                        onDismiss()
                    }
                }
            },
            enabled = readyToSubmit,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = p.primary,
                contentColor = p.onPrimary,
            ),
        ) {
            Text(
                text = when {
                    busy -> "正在提交签到…"
                    item.kind == RollcallKind.RADAR && useBeacon && beaconHit == null -> "等待教室蓝牙广播…"
                    item.kind == RollcallKind.RADAR && location == null -> "正在定位…"
                    item.kind == RollcallKind.RADAR && detailLoading -> "正在确认蓝牙要求…"
                    beaconUnknown && !useBeacon -> "按普通 GPS 提交"
                    else -> "确认签到"
                },
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}

/** 把系统定位转为雷达提交参数；没有对应传感器值时保留为 null，提交时传 JSON null。 */
private fun Location.toRadarFix(): RadarFix = RadarFix(
    latitude = latitude,
    longitude = longitude,
    accuracy = accuracy,
    altitude = if (hasAltitude()) altitude else null,
    altitudeAccuracy = if (hasVerticalAccuracy()) verticalAccuracyMeters else null,
    heading = if (hasBearing()) bearing else null,
    speed = if (hasSpeed()) speed else null,
)
