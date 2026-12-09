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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import kotlinx.coroutines.launch
import top.nyqking.tronclasslite.data.BeaconScanner
import top.nyqking.tronclasslite.data.Fmt
import top.nyqking.tronclasslite.data.Locator
import top.nyqking.tronclasslite.data.RollcallItem
import top.nyqking.tronclasslite.data.RollcallKind

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RollcallScreen(app: AppState) {
    val p = LocalLiteColors.current
    val scope = rememberCoroutineScope()

    var activeSheetTarget by remember { mutableStateOf<RollcallItem?>(null) }
    var useBeaconForTarget by remember { mutableStateOf(false) }

    fun openRollcallSheet(item: RollcallItem) {
        if (item.kind == RollcallKind.QR) {
            app.openScan(ScanTarget.RollcallQr(item.id, item.courseName))
            return
        }
        useBeaconForTarget = item.useBeacon
        activeSheetTarget = item
        if (item.kind == RollcallKind.RADAR) {
            scope.launch {
                val detail = runCatching { app.api.rollcallDetail(item.id, item.courseName) }.getOrNull()
                if (detail != null && activeSheetTarget?.id == item.id) {
                    useBeaconForTarget = detail.useBeacon
                }
            }
        }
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
                                        text = if (live.isNotEmpty()) "进行中 ${live.size} 场" else "每 4 秒自动监测",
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
                        trailing = "${live.size} 场 · 自动同步",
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
                                    text = if (!app.hasLoadedRollcalls && app.loadingRollcalls) {
                                        "正在同步今日点名…"
                                    } else {
                                        "当前没有进行中的点名"
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = p.ink,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "数字、二维码、自主或雷达点名发起后会自动显示",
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
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { activeSheetTarget = null },
            sheetState = sheetState,
            containerColor = p.card,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        ) {
            RollcallActionSheet(
                app = app,
                item = target,
                useBeacon = useBeaconForTarget,
                onDismiss = { activeSheetTarget = null },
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
    useBeacon: Boolean,
    onDismiss: () -> Unit,
) {
    val p = LocalLiteColors.current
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

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { _ ->
        if (locator.hasPermission()) {
            scope.launch {
                locating = true
                location = locator.locate()
                locating = false
            }
        }
        if (useBeacon && beaconScanner.hasPermission()) {
            val err = beaconScanner.start { hit ->
                if (hit.rollcallId == item.id) {
                    beaconHit = hit
                    beaconStatus = "已收到教室广播（信号 ${hit.rssi} dBm）"
                }
            }
            if (err != null) beaconStatus = err
        }
    }

    LaunchedEffect(item.id, item.kind, useBeacon) {
        if (item.kind != RollcallKind.RADAR) return@LaunchedEffect
        val needPerms = buildList {
            if (!locator.hasPermission()) {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
            }
            if (useBeacon && !beaconScanner.hasPermission()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    add(Manifest.permission.BLUETOOTH_SCAN)
                } else {
                    add(Manifest.permission.ACCESS_FINE_LOCATION)
                }
            }
        }
        if (needPerms.isNotEmpty()) {
            permissionLauncher.launch(needPerms.toTypedArray())
        } else {
            locating = true
            location = locator.locate()
            locating = false
            if (useBeacon) {
                val err = beaconScanner.start { hit ->
                    if (hit.rollcallId == item.id) {
                        beaconHit = hit
                        beaconStatus = "已收到教室广播（信号 ${hit.rssi} dBm）"
                    }
                }
                if (err != null) beaconStatus = err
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
                        if (useBeacon) {
                            Text(
                                text = "教室蓝牙广播：$beaconStatus",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (beaconHit != null) p.ok else p.amber,
                            )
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
            RollcallKind.RADAR -> !busy && location != null && (!useBeacon || beaconHit != null)
            else -> false
        }

        Button(
            onClick = {
                busy = true
                feedback = null
                scope.launch {
                    val outcome = runCatching {
                        when (item.kind) {
                            RollcallKind.NUMBER -> app.api.answerNumberRollcall(item.id, numberCode)
                            RollcallKind.SELF_REGISTRATION -> app.api.answerSelfRollcall(item.id)
                            RollcallKind.RADAR -> {
                                val loc = location!!
                                val hit = beaconHit
                                app.api.answerRadarRollcall(
                                    rollcallId = item.id,
                                    lat = loc.latitude,
                                    lng = loc.longitude,
                                    accuracy = loc.accuracy,
                                    beaconMessage = hit?.message,
                                    beaconTimestampMs = hit?.timestamp,
                                )
                            }
                            else -> throw IllegalStateException("不支持的签到方式")
                        }
                    }.getOrElse { e ->
                        top.nyqking.tronclasslite.data.AnswerOutcome(false, e.message ?: "请求失败")
                    }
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
                    else -> "确认签到"
                },
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}
