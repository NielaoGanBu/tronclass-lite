package top.nyqking.tronclasslite.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageProxy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage

/** 取景区和 Dock 共用。按下即作废在途帧，不等到横向拖动达到阈值。 */
internal fun Modifier.pauseScanOnTouch(frames: ScanFrames) = pointerInput(frames) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        frames.touch(true)
        try {
            do {
                val event = awaitPointerEvent(PointerEventPass.Final)
            } while (event.changes.any { it.pressed })
        } finally {
            frames.touch(false)
        }
    }
}

internal typealias QrPreview = @Composable (
    frames: ScanFrames, torch: Boolean, deliver: (Any, String?) -> Unit, failure: (String) -> Unit,
) -> Unit

internal val LocalQrPreview = staticCompositionLocalOf<QrPreview> { { frames, torch, deliver, failure ->
    CameraPreview(frames, torch, deliver, failure)
} }

@androidx.annotation.OptIn(markerClass = [androidx.camera.core.ExperimentalGetImage::class])
@Composable
private fun CameraPreview(
    frames: ScanFrames, torch: Boolean, deliver: (Any, String?) -> Unit, failure: (String) -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val executor = ContextCompat.getMainExecutor(context)
    val onResult by rememberUpdatedState(deliver)
    val onFailure by rememberUpdatedState(failure)
    val view = remember(context) {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
    DisposableEffect(owner, view, frames) {
        var disposed = false
        var controller: LifecycleCameraController? = null
        var scanner: com.google.mlkit.vision.barcode.BarcodeScanner? = null
        fun fail() {
            if (!disposed) onFailure("无法启动相机或识别二维码，请检查相机后重试")
        }
        try {
            val client = BarcodeScanning.getClient(BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE).build())
            scanner = client
            val camera = LifecycleCameraController(context)
            controller = camera
            camera.setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
            camera.setImageAnalysisAnalyzer(executor) { proxy: ImageProxy ->
                val ticket = frames.capture()
                if (disposed || ticket == null) {
                    proxy.close()
                    return@setImageAnalysisAnalyzer
                }
                try {
                    val image = proxy.image
                    if (image == null) {
                        proxy.close()
                        return@setImageAnalysisAnalyzer
                    }
                    // ML Kit 异步处理。完成（包括失败和取消）后再归还这一帧。
                    client.process(InputImage.fromMediaImage(image, proxy.imageInfo.rotationDegrees))
                        .addOnCompleteListener(executor) { task ->
                            try {
                                if (!disposed && ticket === frames.capture()) {
                                    if (task.isSuccessful) onResult(ticket, task.result.firstNotNullOfOrNull { it.rawValue })
                                    else if (!task.isCanceled) fail()
                                }
                            } finally { proxy.close() }
                        }
                } catch (_: Exception) {
                    proxy.close()
                    fail()
                }
            }
            view.controller = camera
            camera.bindToLifecycle(owner)
            camera.initializationFuture.addListener({
                if (!disposed) runCatching { camera.initializationFuture.get() }.onFailure { fail() }
            }, executor)
        } catch (_: Exception) { fail() }
        onDispose {
            disposed = true
            runCatching { controller?.enableTorch(false) }
            runCatching { controller?.clearImageAnalysisAnalyzer() }
            runCatching { view.controller = null }
            runCatching { controller?.unbind() }
            scanner?.close()
        }
    }
    LaunchedEffect(torch, view) { runCatching { view.controller?.enableTorch(torch) } }
}

@Composable
internal fun ScanViewfinder(
    frames: ScanFrames, active: Boolean, title: String, hint: String,
    manual: Boolean = false, error: String? = null, onClose: () -> Unit,
    onEmpty: () -> Unit = {}, onRead: (String) -> Boolean,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    fun permitted() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(permitted()) }
    var resumed by remember(owner) { mutableStateOf(owner.lifecycle.currentState == Lifecycle.State.RESUMED) }
    var requested by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var torch by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        failure = if (ok) null else "未获得相机权限，可以重新授权或前往设置"
    }
    fun requestPermission() {
        requested = true
        runCatching { permission.launch(Manifest.permission.CAMERA) }.onFailure { failure = "无法申请相机权限" }
    }
    LaunchedEffect(active, resumed) {
        if (active && resumed && !granted && !requested) requestPermission()
    }
    val showPreview = active && resumed && granted && failure == null
    val enabled by rememberUpdatedState(active)
    val read by rememberUpdatedState(onRead)
    val empty by rememberUpdatedState(onEmpty)
    val preview = LocalQrPreview.current
    fun isLive() = enabled && resumed && owner.lifecycle.currentState == Lifecycle.State.RESUMED && permitted()
    DisposableEffect(owner, frames) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    val wasGranted = granted
                    granted = permitted()
                    if (!wasGranted && granted) failure = null
                    resumed = true
                    if (enabled && granted && failure == null) frames.resume()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    frames.pause()
                    resumed = false
                    torch = false
                }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            frames.pause()
        }
    }
    DisposableEffect(showPreview, frames) {
        if (showPreview) frames.resume() else frames.pause()
        onDispose { frames.pause() }
    }
    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF0C111C))) {
        if (showPreview) {
            preview(frames, torch, { ticket, raw ->
                if (isLive() && ticket === frames.capture()) {
                    if (raw == null) empty()
                    else if (frames.accept(ticket) && !read(raw)) frames.resume()
                }
            }, { reason ->
                frames.pause()
                failure = reason
            })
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

        // 命中取景框这一层，让外层页面处理横滑，避免 PreviewView 抢先消费手势。
        if (showPreview) Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
            awaitEachGesture { awaitFirstDown(requireUnconsumed = false) }
        }) {
            val edge = size.minDimension * .66f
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
                    drawPath(corner, Color.White,
                        style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
                }
            }
            if (sweep > 0f) clipPath(mask) {
                val bottom = y + edge * sweep
                val height = 64.dp.toPx()
                val inset = 12.dp.toPx()
                drawRect(Brush.verticalGradient(listOf(Color.Transparent, blue.copy(alpha = .28f)), bottom - height, bottom),
                    Offset(x + inset, bottom - height), Size(edge - inset * 2, height))
                drawLine(blue, Offset(x + inset, bottom), Offset(x + edge - inset, bottom), 2.dp.toPx())
            }
        } else if (active) {
            Column(
                Modifier.align(Alignment.Center).padding(horizontal = 24.dp).verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(64.dp).background(Color(0xFF20314E), CircleShape),
                    contentAlignment = Alignment.Center) {
                    LiteIconView(LiteIcon.Scan, Color(0xFFAFCBFF), size = 28.dp)
                }
                Text(failure ?: "允许使用相机后即可扫码", color = Color.White, textAlign = TextAlign.Center)
                Button(onClick = {
                    failure = null
                    if (!granted) requestPermission()
                }, enabled = resumed) { Text(if (granted) "重试" else "允许使用相机") }
                if (!granted) TextButton(onClick = {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null)))
                    }.onFailure { failure = "请在系统设置中允许使用相机" }
                }) { Text("前往设置", color = Color(0xFFAFCBFF)) }
            }
        }
        if (showPreview && error == null) Text(
            hint, modifier = Modifier.align(Alignment.BottomCenter)
                .navigationBarsPadding().padding(horizontal = 20.dp, vertical = 56.dp),
            color = Color.White.copy(alpha = .9f), style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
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
                    .springClickable(onClick = { frames.pause(); onClose() }),
                contentAlignment = Alignment.Center,
            ) {
                LiteIconView(LiteIcon.Close, tint = Color.White, size = 18.dp)
            }
            Text(title, color = Color.White, style = MaterialTheme.typography.titleMedium)
            if (!showPreview) Spacer(Modifier.size(44.dp)) else Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(if (torch) Color.White else Color(0x99111827))
                    .semantics { contentDescription = if (torch) "关闭手电筒" else "打开手电筒" }
                    .springClickable {
                        torch = !torch
                    },
                contentAlignment = Alignment.Center,
            ) {
                LiteIconView(LiteIcon.Torch, tint = if (torch) Color(0xFF111827) else Color.White, size = 20.dp)
            }
        }

        if (manual) {
            androidx.compose.material3.TextButton(
                onClick = { frames.pause(); onClose() },
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                    .padding(bottom = if (error == null) 8.dp else 94.dp),
            ) { Text("手动输入设备编号", color = Color.White) }
        }
        error?.let { msg ->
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
}
