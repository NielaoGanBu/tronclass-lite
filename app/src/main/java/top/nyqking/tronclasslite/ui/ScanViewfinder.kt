package top.nyqking.tronclasslite.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Size as CameraSize
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageProxy
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ZoomState
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.calculateZoom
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
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.Locale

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

internal class ScanZoom {
    var ratio by mutableFloatStateOf(1f)
        private set
    var maximum by mutableFloatStateOf(1f)
        private set
    private var minimum = 1f
    private var requested = 1f
    private var changing = false
    var applyRatio: ((Float) -> Unit)? = null

    fun sync(current: Float, min: Float, max: Float) {
        if (!min.isFinite() || !max.isFinite() || min <= 0f || max < min || !current.isFinite()) return
        minimum = 1f.coerceIn(min, max)
        maximum = max
        ratio = current
        if (!changing) requested = current
    }

    fun scale(factor: Float) {
        if (maximum <= minimum || !factor.isFinite() || factor <= 0f) return
        // CameraX 回报倍率可能落后数帧，连续手势按上次请求累乘。
        val next = (requested * factor).coerceIn(minimum, maximum)
        changing = true
        if (next != requested) {
            requested = next
            applyRatio?.invoke(next)
        }
    }

    fun finish() {
        changing = false
        requested = ratio
    }

    fun toggle() {
        applyRatio?.invoke((if (ratio > 1.01f) 1f else 2f).coerceIn(minimum, maximum))
    }
}

internal typealias QrPreview = @Composable (
    frames: ScanFrames, torch: Boolean, zoom: ScanZoom, deliver: (Any, String?) -> Unit, failure: (String) -> Unit,
) -> Unit

internal val LocalQrPreview = staticCompositionLocalOf<QrPreview> { { frames, torch, zoom, deliver, failure ->
    CameraPreview(frames, torch, zoom, deliver, failure)
} }

@androidx.annotation.OptIn(markerClass = [androidx.camera.core.ExperimentalGetImage::class])
@Composable
private fun CameraPreview(
    frames: ScanFrames, torch: Boolean, zoom: ScanZoom, deliver: (Any, String?) -> Unit, failure: (String) -> Unit,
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
    DisposableEffect(owner, view, frames, zoom) {
        var disposed = false
        var controller: LifecycleCameraController? = null
        val zoomObserver = Observer<ZoomState> { state ->
            if (!disposed && state != null) zoom.sync(state.zoomRatio, state.minZoomRatio, state.maxZoomRatio)
        }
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
            camera.isPinchToZoomEnabled = false // Compose handles the overlay; do not double-scale.
            camera.setImageAnalysisBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            camera.setImageAnalysisResolutionSelector(ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(ResolutionStrategy(
                    CameraSize(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER,
                )).build())
            camera.zoomState.observe(owner, zoomObserver)
            zoom.applyRatio = { value -> if (!disposed) camera.setZoomRatio(value) }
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
            zoom.applyRatio = null
            controller?.zoomState?.removeObserver(zoomObserver)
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
    parentHandlesTouch: Boolean = false,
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
    val zoom = remember(showPreview, owner, frames) { ScanZoom() }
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
    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF0C111C))
        .then(if (parentHandlesTouch) Modifier else Modifier.pauseScanOnTouch(frames))) {
        if (showPreview) {
            preview(frames, torch, zoom, { ticket, raw ->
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

        // 单指仍交给外层横滑。第二根手指按下后，整轮手势（包括剩余单指）只用于变焦。
        if (showPreview) Canvas(Modifier.fillMaxSize().pointerInput(zoom) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                var pinching = false
                try {
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.count { it.pressed } >= 2) {
                            pinching = true
                            zoom.scale(event.calculateZoom())
                        }
                        if (pinching) event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                } finally {
                    if (pinching) zoom.finish()
                }
            }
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
        if (showPreview && error == null) Column(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                .padding(horizontal = 20.dp).padding(bottom = if (manual) 62.dp else 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (zoom.maximum > 1f) {
                val enlarged = zoom.ratio > 1.01f
                val label = if (enlarged) "点按还原" else "双指缩放"
                val ratio = String.format(Locale.ROOT, "%.1f×", zoom.ratio)
                Box(Modifier.heightIn(min = 44.dp).clip(CircleShape).background(Color(0xB3111827))
                    .clickable(onClickLabel = if (enlarged) "还原倍率" else "放大二维码", onClick = zoom::toggle)
                    .padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                    Text("$ratio  ·  $label", color = Color.White, style = MaterialTheme.typography.labelLarge)
                }
            }
            Text(hint, color = Color.White.copy(alpha = .9f), style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center)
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
