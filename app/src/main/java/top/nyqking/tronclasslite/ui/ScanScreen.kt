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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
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
import kotlinx.coroutines.launch
import top.nyqking.tronclasslite.data.AnswerOutcome
import top.nyqking.tronclasslite.data.QrRollcallParser
import top.nyqking.tronclasslite.data.QrRollcallPayload
import top.nyqking.tronclasslite.data.SessionExpiredException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@androidx.annotation.OptIn(markerClass = [androidx.camera.core.ExperimentalGetImage::class])
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanScreen(
    app: AppState,
    target: ScanTarget,
    onClose: () -> Unit,
) {
    val p = LocalLiteColors.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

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
        val qr = QrRollcallParser.parse(raw)
        if (qr == null) {
            errorMsg = "未识别为 TronClass 点名二维码"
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
                handled.set(true)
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
            errorMsg = "相机启动失败：${it.message ?: "设备不支持"}"
        }
    }

    DisposableEffect(Unit) {
        onDispose {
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

        Canvas(modifier = Modifier.fillMaxSize()) {
            val frameSize = size.minDimension * 0.66f
            val left = (size.width - frameSize) / 2f
            val top = (size.height - frameSize) / 2.2f
            val corner = 28.dp.toPx()
            val strokePx = 3.5.dp.toPx()
            val accent = Color(0xFF608BFF)

            drawLine(accent, Offset(left, top + corner), Offset(left, top), strokePx, StrokeCap.Round)
            drawLine(accent, Offset(left, top), Offset(left + corner, top), strokePx, StrokeCap.Round)
            drawLine(accent, Offset(left + frameSize - corner, top), Offset(left + frameSize, top), strokePx, StrokeCap.Round)
            drawLine(accent, Offset(left + frameSize, top), Offset(left + frameSize, top + corner), strokePx, StrokeCap.Round)
            drawLine(accent, Offset(left, top + frameSize - corner), Offset(left, top + frameSize), strokePx, StrokeCap.Round)
            drawLine(accent, Offset(left, top + frameSize), Offset(left + corner, top + frameSize), strokePx, StrokeCap.Round)
            drawLine(accent, Offset(left + frameSize - corner, top + frameSize), Offset(left + frameSize, top + frameSize), strokePx, StrokeCap.Round)
            drawLine(accent, Offset(left + frameSize, top + frameSize), Offset(left + frameSize, top + frameSize - corner), strokePx, StrokeCap.Round)

            val y = top + frameSize * sweep
            drawLine(
                brush = Brush.horizontalGradient(listOf(Color.Transparent, accent, Color.Transparent)),
                start = Offset(left + 12f, y),
                end = Offset(left + frameSize - 12f, y),
                strokeWidth = 2.5.dp.toPx(),
            )
        }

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
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f))
                    .springClickable(onClick = { safeClose() }),
                contentAlignment = Alignment.Center,
            ) {
                LiteIconView(LiteIcon.Close, tint = Color.White, size = 18.dp)
            }
            Text("扫一扫点名二维码", color = Color.White, style = MaterialTheme.typography.titleMedium)
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(if (torch) p.primary else Color.Black.copy(alpha = 0.45f))
                    .springClickable {
                        torch = !torch
                        runCatching { controller.enableTorch(torch) }
                    },
                contentAlignment = Alignment.Center,
            ) {
                LiteIconView(LiteIcon.Torch, tint = Color.White, size = 18.dp)
            }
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
                    color = Color(0xFFFCA5A5),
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
            containerColor = p.card,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("确认扫码签到", style = MaterialTheme.typography.titleLarge, color = p.ink)
                Text("课程：$courseName", style = MaterialTheme.typography.bodyMedium, color = p.ink2)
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
