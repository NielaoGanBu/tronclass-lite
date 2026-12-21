package top.nyqking.tronclasslite.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageProxy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.launch
import top.nyqking.kb.ShareCodec
import top.nyqking.kb.ui.LocalBathHandoff
import top.nyqking.wallet.BathReference
import top.nyqking.tronclasslite.data.AnswerOutcome
import top.nyqking.tronclasslite.data.QrRollcallParser
import top.nyqking.tronclasslite.data.QrRollcallPayload
import top.nyqking.tronclasslite.data.SessionExpiredException

@androidx.annotation.OptIn(markerClass = [androidx.camera.core.ExperimentalGetImage::class])
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanScreen(
    app: AppState,
    target: ScanTarget,
    onDeviceCode: ((String) -> Unit)? = null,
    onClose: () -> Unit,
) {
    ImmersiveBars()
    val p = LocalLiteColors.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val bathHandoff = LocalBathHandoff.current

    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        )
    }
    var pendingQr by remember { mutableStateOf<Pair<QrRollcallPayload, String>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var torch by remember { mutableStateOf(false) }

    val handled = remember { AtomicBoolean(false) }
    val executor = remember { Executors.newSingleThreadExecutor() }
    val scanner = remember {
        BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .build(),
        )
    }
    val controller = remember {
        LifecycleCameraController(context).apply {
            setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        if (!ok) errorMsg = "未授予相机权限，请在系统设置中允许使用相机"
    }

    LaunchedEffect(Unit) {
        if (!granted) permLauncher.launch(Manifest.permission.CAMERA)
    }

    fun safeClose() {
        handled.set(true)
        if (torch) {
            torch = false
            runCatching { controller.enableTorch(false) }
        }
        runCatching { controller.clearImageAnalysisAnalyzer() }
        onClose()
    }

    fun handleRawQr(raw: String) {
        if (target == ScanTarget.BathDevice) {
            if (ShareCodec.payloadFromText(raw) != null || QrRollcallParser.parse(raw) != null) {
                errorMsg = "这是签到或课表分享码，请对准水控设备二维码"
                handled.set(false)
                return
            }
            if (onDeviceCode != null) onDeviceCode(BathReference.parse(raw)?.value.orEmpty()) else safeClose()
            return
        }
        if (target == ScanTarget.Smart) {
            ShareCodec.payloadFromText(raw)?.let { payload ->
                app.pendingScheduleShare = payload
                safeClose()
                return
            }
            BathReference.display(raw)?.let { ref ->
                val origin = app.backStack.dropLast(1)
                val canNavigate = origin == listOf(Route.Home) || origin == listOf(Route.Home, Route.RollcallPage)
                if (app.currentRoute == Route.ScanPage(ScanTarget.Smart) && canNavigate &&
                    app.user != null && bathHandoff?.offer(ref) == true) {
                    safeClose()
                    if (app.currentRoute == Route.RollcallPage) app.pop()
                    app.tab = LiteTab.Tools
                } else {
                    errorMsg = "这是住理水控码，请到校园页登录住理生活后扫码洗浴"
                    handled.set(false)
                }
                return
            }
        }
        val qr = QrRollcallParser.parse(raw)
        if (qr == null) {
            errorMsg = if (target == ScanTarget.Smart) "请扫描签到或课表分享二维码" else "未识别为畅课点名二维码"
            handled.set(false)
            return
        }
        if (target is ScanTarget.RollcallQr && qr.rollcallId != target.rollcallId) {
            errorMsg = "该二维码属于其他点名（#${qr.rollcallId}）"
            handled.set(false)
            return
        }
        val matchedCourse = app.rollcalls.firstOrNull { it.id == qr.rollcallId }?.courseName
            ?: (target as? ScanTarget.RollcallQr)?.courseName
            ?: app.courses.firstOrNull { it.id == qr.courseId }?.name
            ?: "点名 #${qr.rollcallId}"
        errorMsg = null
        pendingQr = qr to matchedCourse
    }

    fun analyze(proxy: ImageProxy) {
        val media = proxy.image
        if (!granted || media == null || handled.get()) {
            proxy.close()
            return
        }
        val input = InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees)
        scanner.process(input)
            .addOnSuccessListener { codes ->
                if (handled.get()) return@addOnSuccessListener
                val raw = codes.firstOrNull { it.rawValue != null }?.rawValue ?: return@addOnSuccessListener
                if (!handled.compareAndSet(false, true)) return@addOnSuccessListener
                runCatching { handleRawQr(raw) }.onFailure {
                    errorMsg = "二维码解析失败，请重新扫描"
                    handled.set(false)
                }
            }
            .addOnCompleteListener { proxy.close() }
    }

    LaunchedEffect(granted, lifecycleOwner) {
        if (!granted) return@LaunchedEffect
        runCatching {
            controller.bindToLifecycle(lifecycleOwner)
            controller.setImageAnalysisAnalyzer(executor) { analyze(it) }
        }.onFailure {
            errorMsg = "相机启动失败，请检查权限后重试"
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            handled.set(true)
            runCatching { controller.clearImageAnalysisAnalyzer() }
            runCatching { controller.unbind() }
            executor.shutdown()
            scanner.close()
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (granted) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    PreviewView(ctx).apply {
                        // 使用 TextureView 模式参与 Compose 合成层动画，避免 SurfaceView 挖洞导致退出闪屏
                        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                        this.controller = controller
                    }
                },
            )
        }

        // 取景框与激光线
        val transition = rememberInfiniteTransition(label = "scan_line")
        val sweep by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(2200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "scan_sweep",
        )

        val acquired = pendingQr != null
        val scale by animateFloatAsState(if (acquired) .88f else 1f, tween(240), label = "qr_lock")
        if (granted) Canvas(Modifier.fillMaxSize()) {
            val edge = size.minDimension * .66f * scale
            val x = (size.width - edge) / 2
            val y = (size.height - edge) / 2.2f
            val frame = Rect(x, y, x + edge, y + edge)
            val radius = 18.dp.toPx()
            val mask = Path().apply { addRoundRect(RoundRect(frame, CornerRadius(radius))) }
            clipPath(mask, ClipOp.Difference) { drawRect(Color.Black.copy(alpha = .5f)) }
            val blue = Color(0xFF8FB3FF)
            val corner = Path().apply {
                moveTo(x, y + 30.dp.toPx())
                lineTo(x, y + radius)
                quadraticTo(x, y, x + radius, y)
                lineTo(x + 30.dp.toPx(), y)
            }
            repeat(4) {
                rotate(it * 90f, frame.center) {
                    drawPath(corner, blue.copy(alpha = .18f), style = Stroke(9.dp.toPx(), cap = StrokeCap.Round))
                    drawPath(corner, if (acquired) Color(0xFF52C98E) else Color.White,
                        style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
                }
            }
            if (!acquired && sweep > 0f) clipPath(mask) {
                val bottom = y + edge * sweep
                val height = 64.dp.toPx()
                val inset = 12.dp.toPx()
                drawRect(Brush.verticalGradient(listOf(Color.Transparent, blue.copy(alpha = .28f)), bottom - height, bottom),
                    Offset(x + inset, bottom - height), Size(edge - inset * 2, height))
                drawLine(blue, Offset(x + inset, bottom), Offset(x + edge - inset, bottom), 2.dp.toPx())
            }
        } else {
            Box(Modifier.align(Alignment.Center).size(64.dp).background(Color(0x99111827), CircleShape),
                contentAlignment = Alignment.Center) {
                LiteIconView(LiteIcon.Scan, Color.White.copy(alpha = .5f), size = 28.dp)
            }
        }
        if (granted && errorMsg == null) Text(
            when {
                target == ScanTarget.BathDevice -> "对准浴室水控设备二维码"
                target == ScanTarget.Smart && bathHandoff != null -> "对准签到、课表分享或住理水控二维码"
                target == ScanTarget.Smart -> "对准签到或课表分享二维码"
                else -> "对准教室大屏上的签到二维码"
            }, modifier = Modifier.align(Alignment.BottomCenter)
                .navigationBarsPadding().padding(bottom = 64.dp),
            color = Color.White.copy(alpha = .84f), style = MaterialTheme.typography.bodyMedium,
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Color(0x99111827))
                    .semantics { contentDescription = "关闭扫码" }
                    .springClickable(onClick = { safeClose() }),
                contentAlignment = Alignment.Center,
            ) {
                LiteIconView(LiteIcon.Close, tint = Color.White, size = 18.dp)
            }
            Text(if (target == ScanTarget.BathDevice) "扫码洗浴" else if (target == ScanTarget.Smart) "扫一扫" else "扫一扫点名二维码", color = Color.White, style = MaterialTheme.typography.titleMedium)
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(if (torch) Color.White else Color(0x99111827))
                    .semantics { contentDescription = if (torch) "关闭手电筒" else "打开手电筒" }
                    .springClickable {
                        torch = !torch
                        runCatching { controller.enableTorch(torch) }
                    },
                contentAlignment = Alignment.Center,
            ) {
                LiteIconView(LiteIcon.Torch, tint = if (torch) Color(0xFF111827) else Color.White, size = 20.dp)
            }
        }

        if (target == ScanTarget.BathDevice) {
            androidx.compose.material3.TextButton(
                onClick = { safeClose() },
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                    .padding(bottom = if (errorMsg == null) 8.dp else 94.dp),
            ) { Text("手动输入设备编号", color = Color.White) }
        }
        errorMsg?.let { msg ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color.Black.copy(alpha = 0.72f),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 28.dp),
            ) {
                Text(
                    text = msg,
                    color = Color(0xFFFFD68F),
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }
    }

    val pending = pendingQr
    if (pending != null) {
        val (qr, courseName) = pending
        ModalBottomSheet(
            onDismissRequest = {
                pendingQr = null
                handled.set(false)
            },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = p.raised,
            scrimColor = p.scrim,
            shape = RoundedCornerShape(topStart = LiteSize.sheet, topEnd = LiteSize.sheet),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("确认扫码签到", style = MaterialTheme.typography.titleLarge, color = p.ink)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CourseGlyph(qr.courseId, courseName, 36.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("课程：$courseName", style = MaterialTheme.typography.bodyLarge, color = p.ink2)
                }
                Button(
                    onClick = {
                        busy = true
                        scope.launch {
                            val result = runCatching { app.api.answerQrRollcall(qr.rollcallId, qr.data) }
                            if (result.exceptionOrNull() is SessionExpiredException) {
                                busy = false
                                pendingQr = null
                                safeClose()
                                app.handleExpired()
                                return@launch
                            }
                            val outcome = result.getOrElse { AnswerOutcome(false, it.message ?: "签到失败") }
                            busy = false
                            if (outcome.ok) {
                                app.showNotice(outcome.message)
                                app.loadRollcalls(quiet = true)
                                pendingQr = null
                                safeClose()
                            } else {
                                errorMsg = outcome.message
                                pendingQr = null
                                handled.set(false)
                            }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = p.primary,
                        contentColor = p.onPrimary,
                    ),
                ) {
                    Text(if (busy) "正在提交…" else "确认并提交签到", fontWeight = FontWeight.SemiBold)
                }
                TextButton(
                    onClick = {
                        pendingQr = null
                        handled.set(false)
                    },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text("重新扫描", color = p.ink3)
                }
                Spacer(Modifier.height(6.dp))
            }
        }
    }
}
