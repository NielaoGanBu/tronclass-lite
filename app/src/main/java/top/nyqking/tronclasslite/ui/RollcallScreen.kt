package top.nyqking.tronclasslite.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.nyqking.tronclasslite.data.AnswerOutcome
import top.nyqking.tronclasslite.data.BeaconScanner
import top.nyqking.tronclasslite.data.Fmt
import top.nyqking.tronclasslite.data.LocationProblem
import top.nyqking.tronclasslite.data.LocationResult
import top.nyqking.tronclasslite.data.Locator
import top.nyqking.tronclasslite.data.RollcallItem
import top.nyqking.tronclasslite.data.RollcallKind
import top.nyqking.tronclasslite.data.RollcallProtocol
import top.nyqking.tronclasslite.data.SessionExpiredException
import top.nyqking.tronclasslite.data.locate
import top.nyqking.tronclasslite.data.problemFor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RollcallScreen(app: AppState, state: LazyListState, hasDock: Boolean = true) {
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
    var detailToken by remember { mutableLongStateOf(0L) }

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
            state = state,
            contentPadding = homePadding(hasDock),
            verticalArrangement = Arrangement.spacedBy(LiteSize.gap),
        ) {
            item(key = "scan_banner") {
                LiteElasticCard(index = 0, totalCount = totalCards) {
                    ScanBanner(live.size, app.rollcallError != null) { app.openScan(ScanTarget.Smart) }
                }
            }

            if (live.isNotEmpty()) {
                item(key = "live_head") {
                    SectionLabel(
                        title = "正在进行",
                        trailing = if (app.rollcallError != null) "上次同步结果" else "${live.size} 场 · 自动同步",
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
                items(live.size, key = { idx -> live[idx].id }) { idx ->
                    val item = live[idx]
                    LiteElasticCard(1 + idx, totalCards, Modifier.animateItem(placementSpec = spring(.78f, 360f))) {
                        RollcallCard(item = item, isLive = true, glow = idx < 2, onAction = { openRollcallSheet(item) })
                    }
                }
            } else {
                // 固定单一空态卡片：刷新时原地更新按钮文案，绝不卸载/重建卡片导致闪烁
                item(key = "live_empty_card") {
                    LiteElasticCard(index = 1, totalCount = totalCards) {
                        GlassCard(radius = LiteSize.hero, modifier = Modifier.animateItem()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                RadarArt(64.dp)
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
                                        .widthIn(min = 112.dp).heightIn(min = 40.dp)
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
                        modifier = Modifier.padding(top = 16.dp),
                    )
                }
                items(history.size, key = { idx -> history[idx].id }) { idx ->
                    val item = history[idx]
                    LiteElasticCard(baseIdx + idx, totalCards, Modifier.animateItem(placementSpec = spring(.78f, 360f))) {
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
            containerColor = p.raised,
            scrimColor = p.scrim,
            shape = RoundedCornerShape(topStart = LiteSize.sheet, topEnd = LiteSize.sheet),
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
    glow: Boolean = false,
    onAction: () -> Unit,
) {
    val p = LocalLiteColors.current
    val bucket = Fmt.attendanceBucket(item)
    val statusColor = when (bucket) {
        Fmt.AttendanceBucket.ON_CALL -> p.ok
        Fmt.AttendanceBucket.LATE -> p.amber
        Fmt.AttendanceBucket.LEAVE -> p.accent
        Fmt.AttendanceBucket.ABSENT -> p.amber
        Fmt.AttendanceBucket.IN_PROGRESS -> p.signal
        Fmt.AttendanceBucket.OTHER -> p.ink3
    }
    val statusBg = when (bucket) {
        Fmt.AttendanceBucket.ON_CALL -> p.okSoft
        Fmt.AttendanceBucket.LATE -> p.amberSoft
        Fmt.AttendanceBucket.LEAVE -> p.accentSoft
        Fmt.AttendanceBucket.ABSENT -> p.amberSoft
        Fmt.AttendanceBucket.IN_PROGRESS -> p.signalSoft
        Fmt.AttendanceBucket.OTHER -> p.cardAlt
    }

    val canAct = isLive && item.kind != RollcallKind.MANUAL
    val name = item.courseName.ifBlank { "课程 #${item.courseId}" }
    val kind = Fmt.rollcallKindLabel(item.kind)
    val icon = when (item.kind) {
        RollcallKind.QR -> LiteIcon.Scan
        RollcallKind.NUMBER -> LiteIcon.Grid
        RollcallKind.SELF_REGISTRATION -> LiteIcon.Check
        else -> LiteIcon.Radar
    }
    GlassCard(
        modifier = Modifier.animateContentSize(tween(260)), radius = if (isLive) LiteSize.hero else LiteSize.card,
        onClick = if (canAct) onAction else null, glow = glow,
    ) {
        Column(Modifier.fillMaxWidth().padding(if (isLive) 18.dp else 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CourseGlyph(item.courseId, name, if (isLive) 28.dp else 36.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(name, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = if (isLive) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall)
                    if (!isLive) {
                        Spacer(Modifier.height(4.dp))
                        Text(listOf(kind, Fmt.shortDateTime(item.startAt)).filter { it.isNotEmpty() }.joinToString(" · "),
                            color = p.ink3, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Spacer(Modifier.width(8.dp))
                GlassBadge(if (isLive) "进行中" else Fmt.rollcallStatusLabel(item.status, item.statusDetail),
                    statusColor, statusBg, live = isLive)
            }
            if (isLive) {
                val now = minuteClock()
                val start = Fmt.parseInstant(item.startAt)
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LiteIconView(icon, p.ink2, size = 16.dp)
                    Spacer(Modifier.width(6.dp))
                    val detail = if (start == null) kind else {
                        val minutes = ((now - start.toEpochMilli()) / 60_000).coerceAtLeast(0)
                        "$kind · ${Fmt.shortDateTime(item.startAt)} 开始 · 已进行 $minutes 分钟"
                    }
                    Text(detail, style = MaterialTheme.typography.bodyMedium, color = p.ink2)
                }
            }
            if (canAct) {
                Spacer(Modifier.height(16.dp))
                ActionLabel(icon, when (item.kind) {
                    RollcallKind.NUMBER -> "输入数字口令签到"
                    RollcallKind.QR -> "打开相机扫码签到"
                    RollcallKind.SELF_REGISTRATION -> "一键自主签到"
                    RollcallKind.RADAR -> "获取定位雷达签到"
                    else -> "去签到"
                })
            }
        }
    }
}

@Composable
private fun ActionLabel(icon: LiteIcon, text: String) {
    val p = LocalLiteColors.current
    Row(
        Modifier.fillMaxWidth().background(p.primary, RoundedCornerShape(LiteSize.button)).heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LiteIconView(icon, p.onPrimary, size = 18.dp)
        Text(text, color = p.onPrimary, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun ScanBanner(count: Int, error: Boolean, onClick: () -> Unit) {
    val p = LocalLiteColors.current
    SpotCard(Modifier.animateContentSize(tween(260)), radius = if (count > 0) 16.dp else 20.dp, onClick = onClick) {
        @Composable
        fun Status() {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (count > 0 && !error) SignalDot()
                else Box(Modifier.size(6.dp).background(if (error) p.amberFill else p.ok, CircleShape))
                Text(when {
                    error -> "同步异常，列表可能不是最新"
                    count > 0 -> "进行中 $count 场"
                    else -> "每 4 秒自动监测"
                }, color = p.ink2, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (count > 0) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(36.dp).background(p.primarySoft, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                    LiteIconView(LiteIcon.Scan, p.primary, size = 18.dp)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("扫一扫点名二维码", style = MaterialTheme.typography.titleSmall, color = p.ink)
                    Status()
                }
                LiteIconView(LiteIcon.ChevronRight, p.ink3, size = 16.dp)
            }
        } else {
            Column(Modifier.padding(20.dp)) {
                Status()
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("扫一扫点名二维码", style = MaterialTheme.typography.titleLarge, color = p.ink)
                        Spacer(Modifier.height(4.dp))
                        Text("对准教室大屏二维码，确认后直连学校提交", style = MaterialTheme.typography.bodyMedium, color = p.ink2)
                    }
                    Spacer(Modifier.width(12.dp))
                    RadarArt(88.dp)
                }
                Spacer(Modifier.height(16.dp))
                ActionLabel(LiteIcon.Scan, "打开扫码")
            }
        }
    }
}

@Composable
private fun RadarArt(diameter: Dp) {
    val color = LocalLiteColors.current.primary
    val angle by rememberInfiniteTransition(label = "radar").animateFloat(
        0f, 360f, infiniteRepeatable(tween(4000, easing = LinearEasing)), label = "sweep",
    )
    Canvas(Modifier.size(diameter)) {
        val radius = size.width / 2f
        repeat(3) {
            drawCircle(color.copy(alpha = .12f + it * .07f), radius * (1f - it * .32f), style = Stroke(1.dp.toPx()))
        }
        rotate(angle) {
            drawArc(Brush.sweepGradient(0f to color.copy(alpha = .2f), .167f to Color.Transparent,
                1f to Color.Transparent), 0f, 60f, true)
        }
        drawCircle(color, 3.dp.toPx())
    }
}

// 默认展示四格，沿用原有非空、最多八位的输入约束，保留前导零。
private const val MaxNumberDigits = 8

internal enum class RollcallKey(val label: String) {
    One("1"), Two("2"), Three("3"),
    Four("4"), Five("5"), Six("6"),
    Seven("7"), Eight("8"), Nine("9"),
    Clear("清空"), Zero("0"), Backspace("退格");

    fun canEdit(code: String): Boolean = when (this) {
        Clear, Backspace -> code.isNotEmpty()
        else -> code.length < MaxNumberDigits
    }

    fun edit(code: String): String = when {
        !canEdit(code) -> code
        this == Clear -> ""
        this == Backspace -> code.dropLast(1)
        else -> code + label
    }
}

private val dialRows = RollcallKey.entries.chunked(3)

@Composable
private fun RollcallNumberPad(
    code: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onKey: (RollcallKey) -> Unit,
) {
    val p = LocalLiteColors.current
    val expanded = code.length > 4
    val shape = RoundedCornerShape(LiteSize.well)
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("输入老师公布的 4 位数字口令", style = MaterialTheme.typography.bodyMedium, color = p.ink2)
        Row(
            modifier = Modifier.padding(bottom = 8.dp).widthIn(max = if (expanded) 400.dp else 254.dp).fillMaxWidth()
                .semantics(mergeDescendants = true) { contentDescription = "数字口令，已输入 ${code.length} 位" },
            horizontalArrangement = Arrangement.spacedBy(if (expanded) 5.dp else 10.dp),
        ) {
            repeat(code.length.coerceAtLeast(4)) { index ->
                val filled = index < code.length
                val current = enabled && index == code.length
                Box(
                    Modifier.weight(1f).heightIn(min = 56.dp)
                        .background(if (filled) p.primarySoft else p.cardAlt, shape)
                        .then(if (current) Modifier.border(2.dp, p.primary, shape) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    if (filled) {
                        Text(
                            code[index].toString(), color = p.primary, maxLines = 1,
                            style = MaterialTheme.typography.displaySmall.copy(fontSize = if (expanded) 24.sp else 30.sp),
                        )
                    } else if (current) {
                        Box(Modifier.size(2.dp, 24.dp).background(p.primary, CircleShape))
                    }
                }
            }
        }
        dialRows.forEach { row ->
            Row(
                modifier = Modifier.widthIn(max = 400.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { key ->
                    val active = enabled && key.canEdit(code)
                    val editKey = key == RollcallKey.Clear || key == RollcallKey.Backspace
                    val tint = when {
                        !active -> p.ink3
                        editKey -> p.primary
                        else -> p.ink
                    }
                    Box(
                        modifier = Modifier.weight(1f).heightIn(min = 52.dp)
                            .clip(shape)
                            .semantics {
                                role = Role.Button
                                if (key == RollcallKey.Backspace) contentDescription = key.label
                            }
                            .springClickable(enabled = active, scaleTarget = .96f, pressedColor = p.line) { onKey(key) }
                            .background(if (editKey && active) p.primarySoft else p.cardAlt),
                        contentAlignment = Alignment.Center,
                    ) {
                        when (key) {
                            RollcallKey.Backspace -> LiteIconView(LiteIcon.Backspace, tint, size = 24.dp)
                            RollcallKey.Clear -> Text(key.label, style = MaterialTheme.typography.titleSmall, color = tint)
                            else -> Text(
                                key.label, color = tint,
                                style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = TabularNums),
                            )
                        }
                    }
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

    var numberCode by remember(item.id) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    // 雷达定位 & 蓝牙广播状态
    val locator = remember { Locator(context) }
    val beaconScanner = remember { BeaconScanner(context) }
    var locationResult by remember(item.id) { mutableStateOf<LocationResult?>(null) }
    var locationAttempt by remember(item.id) { mutableLongStateOf(0L) }
    val location = locationResult as? LocationResult.Found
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
    var locationGranted by remember(item.id) { mutableStateOf(locator.hasPermission()) }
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
        if (!locationGranted) locationResult = LocationProblem.PERMISSION_REQUIRED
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

    // 仅在弹窗初次出现时自动申请，拒绝后由用户主动重试。
    LaunchedEffect(item.id, item.kind) {
        if (item.kind == RollcallKind.RADAR && !locationGranted) {
            requestPermissions(missingPermissions())
        }
    }

    // 关闭弹窗、切换点名或重试时自动取消上一轮监听，蓝牙需求变化不重启定位。
    LaunchedEffect(item.id, item.kind, locationGranted, locationAttempt) {
        if (item.kind != RollcallKind.RADAR || !locationGranted) return@LaunchedEffect
        locationResult = null
        locationResult = locator.locate()
        if (locationResult == LocationProblem.PERMISSION_REQUIRED) locationGranted = false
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
            .then(
                if (item.kind == RollcallKind.NUMBER) Modifier
                else Modifier.imePadding().verticalScroll(rememberScrollState()),
            )
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CourseGlyph(item.courseId, item.courseName)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(item.courseName.ifBlank { Fmt.rollcallKindLabel(item.kind) },
                    style = MaterialTheme.typography.titleLarge, color = p.ink)
                Text(Fmt.rollcallKindLabel(item.kind), style = MaterialTheme.typography.bodyMedium, color = p.ink2)
            }
        }

        when (item.kind) {
            RollcallKind.NUMBER -> {
                // 矮屏上仅滚动拨号盘，给状态提示与确认按钮留出空间。
                RollcallNumberPad(
                    code = numberCode,
                    enabled = !busy && feedback?.first != true,
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    onKey = { key ->
                        if (!busy && feedback?.first != true) numberCode = key.edit(numberCode)
                    },
                )
            }

            RollcallKind.SELF_REGISTRATION -> {
                Text("老师开启了自主点名，点击下方按钮立即登记出勤。", color = p.ink2, style = MaterialTheme.typography.bodyMedium)
            }

            RollcallKind.RADAR -> {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = p.cardAlt,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        LiteIconView(LiteIcon.Pin, if (location != null) p.ok else p.primary, size = 18.dp)
                        Text(
                            text = when (val result = locationResult) {
                                null -> if (locationGranted) "正在获取手机位置…" else "等待定位授权…"
                                is LocationResult.Found -> {
                                    val label = if (result.cached) "使用近期定位" else "已定位"
                                    "$label，精度 ±${result.fix.accuracy.toInt()} 米（将自动转 GCJ-02 提交）"
                                }
                                LocationProblem.PERMISSION_REQUIRED -> "未获得定位权限，请授权或在系统设置中允许访问位置。"
                                LocationProblem.PERMISSION_CHANGED -> "定位权限已更改，请重新定位。"
                                LocationProblem.DISABLED -> "系统定位服务已关闭，请开启后重新定位。"
                                LocationProblem.NO_PROVIDER -> "没有可用的定位来源，请检查系统定位设置后重试。"
                                LocationProblem.TIMEOUT -> "定位超时，请检查网络或移至窗边后重试。"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (location != null) p.ok else p.ink2,
                        )
                        if (locationResult is LocationProblem) {
                            OutlinedButton(
                                enabled = !permissionRequestInFlight && !busy,
                                onClick = {
                                    locationGranted = locator.hasPermission()
                                    if (locationGranted) {
                                        locationResult = null
                                        locationAttempt++
                                    } else {
                                        locationResult = LocationProblem.PERMISSION_REQUIRED
                                        requestPermissions(missingPermissions())
                                    }
                                },
                            ) {
                                Text(if (locationGranted) "重新定位" else "重新申请定位权限", fontSize = 12.5.sp)
                            }
                        }
                        LiteIconView(LiteIcon.Bluetooth, if (beaconHit != null) p.ok else p.primary, size = 18.dp)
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
                                text = "本场无需教室蓝牙，使用手机定位签到",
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
            Surface(shape = RoundedCornerShape(12.dp), color = if (ok) p.okSoft else p.amberSoft) {
                Text(
                    text = msg,
                    color = if (ok) p.ok else p.amber,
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
                if (busy || feedback?.first == true) return@Button
                if (item.kind == RollcallKind.RADAR) {
                    val found = location ?: return@Button
                    locator.problemFor(found.access)?.let { problem ->
                        locationResult = problem
                        locationGranted = locator.hasPermission()
                        return@Button
                    }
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
                                val hit = beaconHit
                                app.api.answerRadarRollcall(
                                    rollcallId = item.id,
                                    fix = requireNotNull(location).fix,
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
                        delay(360)
                        onDismiss()
                    }
                }
            },
            enabled = readyToSubmit && feedback?.first != true,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                disabledContainerColor = if (feedback?.first == true) p.ok else p.wellStrong,
                containerColor = p.primary,
                contentColor = p.onPrimary,
            ),
        ) {
            if (feedback?.first == true) {
                val draw = remember { Animatable(0f) }
                LaunchedEffect(draw) { draw.animateTo(1f, tween(240, easing = LinearEasing)) }
                Canvas(Modifier.size(24.dp)) {
                    val start = Offset(size.width * .12f, size.height * .51f)
                    val bend = Offset(size.width * .4f, size.height * .78f)
                    val end = Offset(size.width * .9f, size.height * .24f)
                    val progress = draw.value
                    drawLine(p.card, start, start + (bend - start) * (progress * 3).coerceAtMost(1f),
                        2.5.dp.toPx(), StrokeCap.Round)
                    if (progress > 1f / 3f) {
                        drawLine(p.card, bend, bend + (end - bend) * ((progress * 3 - 1) / 2),
                            2.5.dp.toPx(), StrokeCap.Round)
                    }
                }
            } else Text(
                text = when {
                    busy -> "正在提交签到…"
                    item.kind == RollcallKind.RADAR && locationResult is LocationProblem -> "等待重新定位"
                    item.kind == RollcallKind.RADAR && useBeacon && beaconHit == null -> "等待教室蓝牙广播…"
                    item.kind == RollcallKind.RADAR && location == null -> "正在定位…"
                    item.kind == RollcallKind.RADAR && detailLoading -> "正在确认蓝牙要求…"
                    beaconUnknown && !useBeacon -> "按普通定位提交"
                    else -> "确认签到"
                },
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}
