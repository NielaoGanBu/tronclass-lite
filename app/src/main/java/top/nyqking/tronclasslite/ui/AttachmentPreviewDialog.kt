package top.nyqking.tronclasslite.ui

import android.Manifest
import android.content.ClipData
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FloatExponentialDecaySpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import top.nyqking.tronclasslite.data.Fmt
import kotlinx.coroutines.awaitCancellation
import top.nyqking.tronclasslite.data.PreviewKind
import top.nyqking.tronclasslite.data.previewKind
import top.nyqking.tronclasslite.data.SessionExpiredException
import kotlinx.coroutines.CancellationException
import top.nyqking.tronclasslite.data.UploadFile

private suspend fun <T> AppState.attachmentRequest(
    onFailure: (String) -> Unit = ::showNotice,
    block: suspend () -> T,
): T? = try {
    block()
} catch (cancel: CancellationException) {
    throw cancel
} catch (_: SessionExpiredException) {
    currentCoroutineContext().ensureActive()
    handleExpired()
    null
} catch (failure: Exception) {
    currentCoroutineContext().ensureActive()
    onFailure(failure.message ?: "附件加载失败")
    null
}

@Composable
private fun rememberDownloadAction(app: AppState, action: suspend () -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    val ticket = remember(app) { app.store.sessionEpoch.capture() }
    val start: () -> Unit = {
        if (ticket == app.store.sessionEpoch.capture()) scope.launch { action() }
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return start
    val context = LocalContext.current
    val permission = Manifest.permission.WRITE_EXTERNAL_STORAGE
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) start() else app.showNotice("保存到下载目录需要存储权限")
    }
    return {
        if (ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED) start()
        else request.launch(permission)
    }
}

private suspend fun AppState.downloadAndOpen(context: Context, file: UploadFile, progress: (Float) -> Unit = {}) {
    attachmentRequest {
        val uri = api.downloadToDownloads(context, file, progress)
        showNotice("已保存到 下载/TronClassLite/")
        openUriExternally(context, uri, file.name)
    }
}

/**
 * 通用附件行：图片附件自带内联缩略图预览，全部附件均支持「在线预览」与「下载并打开」。
 */
@Composable
fun AttachmentRow(
    app: AppState,
    file: UploadFile,
    referId: Long,
    referType: String,
    onPreview: () -> Unit,
) {
    val p = LocalLiteColors.current
    val context = LocalContext.current
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    val download = rememberDownloadAction(app) {
        downloading = true
        progress = 0f
        try {
            app.downloadAndOpen(context, file) { progress = it }
        } finally {
            downloading = false
        }
    }

    val ext = remember(file.name) { file.name.substringAfterLast('.', "").lowercase() }
    val isImage = file.previewKind() == PreviewKind.Image
    var loadingThumb by remember(file.id, file.referenceId) { mutableStateOf(isImage) }
    var thumbBitmap by remember(file.id, file.referenceId) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(isImage, file.id, file.referenceId) {
        if (isImage) {
            thumbBitmap = app.attachmentRequest(onFailure = {}) {
                app.api.withAttachment(file, referId, referType, preview = true) { local ->
                    decodeAttachmentImage(local, 1024)
                }
            }
            loadingThumb = false
        }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = p.card,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(vertical = 8.dp)) {
            if (loadingThumb) {
                SkeletonBlock(Modifier.fillMaxWidth().height(160.dp), 12.dp)
                Spacer(Modifier.height(12.dp))
            }
            if (isImage && thumbBitmap != null) {
                val bmp = thumbBitmap!!
                val ratio = (bmp.width.toFloat() / bmp.height.toFloat()).coerceIn(0.6f, 2.2f)
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = file.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(ratio)
                        .clip(RoundedCornerShape(12.dp))
                        .springClickable(onClick = onPreview),
                )
                Spacer(Modifier.height(10.dp))
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp, 44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(p.cardAlt),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isImage || ext.isBlank()) LiteIconView(if (isImage) LiteIcon.Preview else LiteIcon.Clip, p.ink2, size = 18.dp)
                    else Text(ext.take(4).uppercase(Locale.ROOT), color = p.ink2, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = file.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = p.ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = Fmt.fileSize(file.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = p.ink3,
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(p.cardAlt)
                        .springClickable(onClick = onPreview)
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LiteIconView(LiteIcon.Preview, tint = p.primary, size = 16.dp)
                        Spacer(Modifier.width(5.dp))
                        Text("预览", color = p.primary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(p.primarySoft)
                        .springClickable(enabled = !downloading, onClick = download)
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LiteIconView(LiteIcon.Download, tint = p.primary, size = 16.dp)
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (downloading) "${(progress * 100).toInt()}%" else "下载并打开",
                            color = p.primary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            if (downloading) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(999.dp)),
                    color = p.primary,
                    trackColor = p.line,
                )
            }
        }
    }
}

/**
 * 全屏原生附件预览窗口：
 * - PDF / 转码后 Office 文档：直接调用系统 PdfRenderer 分页渲染 + 双指缩放
 * - 图片：高清解码 + 双指缩放平移
 * - 纯文本 / 代码：等宽阅读器
 */
@Composable
fun AttachmentPreviewDialog(
    app: AppState,
    file: UploadFile,
    referId: Long,
    referType: String,
    onDismiss: () -> Unit,
) {
    val p = LocalLiteColors.current
    val context = LocalContext.current
    val download = rememberDownloadAction(app) { app.downloadAndOpen(context, file) }

    val kind = file.previewKind()
    var loading by remember { mutableStateOf(true) }
    var progress by remember { mutableFloatStateOf(0f) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    var cachedFile by remember(file, referId, referType) { mutableStateOf<File?>(null) }
    var imageBitmap by remember(file) { mutableStateOf<Bitmap?>(null) }
    var textContent by remember(file) { mutableStateOf<String?>(null) }

    LaunchedEffect(file, referId, referType) {
        loading = true
        errorMsg = null
        app.attachmentRequest(onFailure = { errorMsg = it }) {
            app.api.withAttachment<Unit>(file, referId, referType, preview = true, onProgress = { progress = it }) { local ->
                val image = if (kind == PreviewKind.Image) decodeAttachmentImage(local, 4096) ?: error("无法读取图片") else null
                val text = if (kind == PreviewKind.Text) local.bufferedReader().use { reader ->
                    val buffer = CharArray(120_000)
                    var count = 0
                    while (count < buffer.size) {
                        val read = reader.read(buffer, count, buffer.size - count)
                        if (read < 0) break
                        count += read
                    }
                    String(buffer, 0, count)
                } else null
                withContext(Dispatchers.Main.immediate) {
                    imageBitmap = image
                    textContent = text
                    cachedFile = local
                    loading = false
                }
                // Keep the file leased while PdfRenderer or the external-open button can use it.
                awaitCancellation()
            }
        }
        loading = false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(p.canvas)
                .navigationBarsPadding(),
        ) {
            GlassTopBar(
                title = file.name,
                subtitle = Fmt.fileSize(file.size),
                onBack = onDismiss,
                actions = {
                    GlassIconButton(
                        icon = LiteIcon.Download,
                        onClick = download,
                    )
                    cachedFile?.let { local ->
                        val name = File(file.name).name.let {
                            if (kind == PreviewKind.Pdf) it.substringBeforeLast('.') + ".pdf" else it
                        }
                        ExternalFileActions(app, local, name)
                    }
                },
            )

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    loading -> {
                        Column(
                            modifier = Modifier.align(Alignment.Center).padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            CircularProgressIndicator(color = p.primary)
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = if (progress > 0f) "正在加载预览 ${(progress * 100).toInt()}%" else "正在向学校请求预览…",
                                color = p.ink2,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }

                    errorMsg != null -> {
                        EmptyPlaceholder(
                            icon = LiteIcon.Download,
                            title = "暂不支持直接预览",
                            subtitle = errorMsg ?: "",
                            actionLabel = "下载并用其他应用打开",
                            onAction = download,
                        )
                    }

                    kind == PreviewKind.Pdf && cachedFile != null -> {
                        NativePdfViewer(pdfFile = cachedFile!!)
                    }

                    kind == PreviewKind.Image && imageBitmap != null -> {
                        ZoomableImageViewer(bitmap = imageBitmap!!)
                    }

                    kind == PreviewKind.Text && textContent != null -> {
                        Text(
                            text = textContent!!,
                            color = p.ink,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 20.sp,
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(16.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun decodeAttachmentImage(file: File, maxEdge: Int): Bitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, options)
    options.inJustDecodeBounds = false
    options.inSampleSize = 1
    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > maxEdge) {
        options.inSampleSize *= 2
    }
    return BitmapFactory.decodeFile(file.absolutePath, options)
}

@Composable
private fun NativePdfViewer(pdfFile: File) {
    val p = LocalLiteColors.current
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val mutex = remember { Mutex() }
    val renderedPages = remember { mutableStateMapOf<Int, Bitmap>() }
    val ratios = remember { mutableStateMapOf<Int, Float>() }
    var pageCount by remember { mutableIntStateOf(0) }
    var pfd by remember { mutableStateOf<ParcelFileDescriptor?>(null) }
    var renderer by remember { mutableStateOf<PdfRenderer?>(null) }

    DisposableEffect(pdfFile.absolutePath) {
        val fd = runCatching { ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY) }.getOrNull()
        val r = fd?.let { runCatching { PdfRenderer(it) }.getOrNull() }
        pfd = fd
        renderer = r
        pageCount = r?.pageCount ?: 0
        onDispose {
            runCatching { r?.close() }
            runCatching { fd?.close() }
        }
    }

    val currentPage by remember {
        derivedStateOf { (listState.firstVisibleItemIndex + 1).coerceAtLeast(1) }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds(),
        contentAlignment = Alignment.TopCenter,
    ) {
        val viewportW = maxWidth
        val viewportWidthPx = with(LocalDensity.current) { viewportW.toPx() }.coerceAtLeast(1f)

        var scale by remember { mutableFloatStateOf(1f) }
        var offsetX by remember { mutableFloatStateOf(0f) }
        var flingJob by remember { mutableStateOf<Job?>(null) }
        var zoomAnimJob by remember { mutableStateOf<Job?>(null) }

        fun maxOffsetFor(s: Float): Float = ((s - 1f) * viewportWidthPx / 2f).coerceAtLeast(0f)

        fun clampX(x: Float, s: Float): Float {
            val m = maxOffsetFor(s)
            return x.coerceIn(-m, m)
        }

        fun animateZoomTo(targetScale: Float, anchorX: Float = viewportWidthPx / 2f) {
            val clamped = targetScale.coerceIn(1f, 3.5f)
            flingJob?.cancel()
            zoomAnimJob?.cancel()
            val startScale = scale
            val startX = offsetX
            val ratio = clamped / startScale.coerceAtLeast(0.01f)
            val targetX = if (clamped <= 1.01f) {
                0f
            } else {
                clampX(startX * ratio + (anchorX - viewportWidthPx / 2f) * (1f - ratio), clamped)
            }
            zoomAnimJob = scope.launch {
                val anim = Animatable(0f)
                anim.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        stiffness = Spring.StiffnessMediumLow,
                        dampingRatio = Spring.DampingRatioNoBouncy,
                    ),
                ) {
                    val t = value
                    scale = startScale + (clamped - startScale) * t
                    offsetX = startX + (targetX - startX) * t
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(viewportWidthPx) {
                    detectTapGestures(
                        onDoubleTap = { tap ->
                            animateZoomTo(if (scale > 1.15f) 1f else 2.2f, tap.x)
                        },
                    )
                }
                .pointerInput(viewportWidthPx) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        flingJob?.cancel()
                        zoomAnimJob?.cancel()
                        val velocityTracker = VelocityTracker()
                        var dragging = false
                        var hadMultiTouch = false
                        val touchSlop = viewConfiguration.touchSlop
                        var accumX = 0f
                        var accumY = 0f

                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break

                            if (pressed.size >= 2) {
                                hadMultiTouch = true
                                dragging = true
                                val zoom = event.calculateZoom()
                                val pan = event.calculatePan()
                                val centroid = event.calculateCentroid(useCurrent = true)
                                val newScale = (scale * zoom).coerceIn(1f, 3.5f)
                                val ratio = newScale / scale
                                scale = newScale
                                offsetX = if (newScale <= 1.01f) {
                                    0f
                                } else {
                                    clampX(
                                        offsetX * ratio + (centroid.x - viewportWidthPx / 2f) * (1f - ratio) + pan.x,
                                        newScale,
                                    )
                                }
                                if (pan.y != 0f || ratio != 1f) {
                                    listState.dispatchRawDelta(-pan.y + centroid.y * (ratio - 1f))
                                }
                                event.changes.forEach { it.consume() }
                            } else if (scale > 1.01f && !hadMultiTouch) {
                                val change = pressed.first()
                                val delta = change.position - change.previousPosition
                                if (!dragging) {
                                    accumX += delta.x
                                    accumY += delta.y
                                    if (hypot(accumX, accumY) > touchSlop) {
                                        dragging = true
                                        offsetX = clampX(offsetX + accumX, scale)
                                        listState.dispatchRawDelta(-accumY)
                                    }
                                } else {
                                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                                    offsetX = clampX(offsetX + delta.x, scale)
                                    listState.dispatchRawDelta(-delta.y)
                                }
                                if (dragging && change.positionChanged()) {
                                    change.consume()
                                }
                            }
                        }

                        if (dragging && !hadMultiTouch && scale > 1.01f) {
                            val v = velocityTracker.calculateVelocity()
                            flingJob = scope.launch {
                                val decay = FloatExponentialDecaySpec(frictionMultiplier = 1.6f)
                                launch {
                                    var prevX = 0f
                                    animateDecay(0f, v.x, decay) { value, _ ->
                                        offsetX = clampX(offsetX + (value - prevX), scale)
                                        prevX = value
                                    }
                                }
                                launch {
                                    var prevY = 0f
                                    animateDecay(0f, v.y, decay) { value, _ ->
                                        listState.dispatchRawDelta(-(value - prevY))
                                        prevY = value
                                    }
                                }
                            }
                        }
                    }
                },
            contentAlignment = Alignment.TopCenter,
        ) {
            // Dynamically resize LazyColumn width so proportional page height scales in layout,
            // preventing top/bottom edge clipping and allowing free vertical panning across all pages.
            LazyColumn(
                state = listState,
                userScrollEnabled = scale <= 1.01f,
                modifier = Modifier
                    .fillMaxHeight()
                    .requiredWidth(viewportW * scale)
                    .graphicsLayer { translationX = offsetX },
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(pageCount, key = { it }) { idx ->
                    val bmp = renderedPages[idx]
                    LaunchedEffect(idx, renderer) {
                        val r = renderer ?: return@LaunchedEffect
                        if (renderedPages.containsKey(idx)) return@LaunchedEffect
                        val pair = withContext(Dispatchers.IO) {
                            mutex.withLock {
                                runCatching {
                                    r.openPage(idx).use { page ->
                                        val ratio = (page.width.toFloat() / page.height.toFloat()).coerceIn(0.4f, 2.2f)
                                        val targetW = 1600
                                        val targetH = (targetW / ratio).toInt().coerceAtLeast(200)
                                        val out = createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                                        out.eraseColor(android.graphics.Color.WHITE)
                                        page.render(out, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                        ratio to out
                                    }
                                }.getOrNull()
                            }
                        }
                        if (pair != null) {
                            ratios[idx] = pair.first
                            if (renderedPages.size >= 18) {
                                renderedPages.keys.maxByOrNull { abs(it - idx) }?.let { renderedPages.remove(it) }
                            }
                            renderedPages[idx] = pair.second
                        }
                    }

                    val ratio = ratios[idx] ?: 0.707f
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color.White,
                        shadowElevation = 2.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(ratio),
                    ) {
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "第 ${idx + 1} 页",
                                contentScale = ContentScale.FillWidth,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = p.primary)
                            }
                        }
                    }
                }
            }
        }

        if (pageCount > 0) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color(0xC0111827),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 18.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = "$currentPage / $pageCount",
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(12.dp)
                            .background(Color.White.copy(alpha = 0.28f)),
                    )
                    Text(
                        text = "－",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { animateZoomTo((scale - 0.5f).coerceAtLeast(1f)) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                    Text(
                        text = "${"%.1f".format(Locale.US, scale)}x",
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { animateZoomTo(1f) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                    Text(
                        text = "＋",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { animateZoomTo((scale + 0.5f).coerceAtMost(3.5f)) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ZoomableImageViewer(bitmap: Bitmap) {
    val scope = rememberCoroutineScope()
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds(),
        contentAlignment = Alignment.Center,
    ) {
        val viewportW = with(LocalDensity.current) { maxWidth.toPx() }.coerceAtLeast(1f)
        val viewportH = with(LocalDensity.current) { maxHeight.toPx() }.coerceAtLeast(1f)
        val imgRatio = bitmap.width.toFloat() / bitmap.height.toFloat().coerceAtLeast(1f)
        val vpRatio = viewportW / viewportH.coerceAtLeast(1f)
        val fittedW = if (imgRatio > vpRatio) viewportW else viewportH * imgRatio
        val fittedH = if (imgRatio > vpRatio) viewportW / imgRatio else viewportH

        var scale by remember { mutableFloatStateOf(1f) }
        var offsetX by remember { mutableFloatStateOf(0f) }
        var offsetY by remember { mutableFloatStateOf(0f) }
        var flingJob by remember { mutableStateOf<Job?>(null) }
        var zoomAnimJob by remember { mutableStateOf<Job?>(null) }

        fun maxX(s: Float): Float = ((fittedW * s - viewportW) / 2f).coerceAtLeast(0f)
        fun maxY(s: Float): Float = ((fittedH * s - viewportH) / 2f).coerceAtLeast(0f)
        fun clampX(x: Float, s: Float): Float = x.coerceIn(-maxX(s), maxX(s))
        fun clampY(y: Float, s: Float): Float = y.coerceIn(-maxY(s), maxY(s))

        fun animateZoomTo(
            targetScale: Float,
            anchorX: Float = viewportW / 2f,
            anchorY: Float = viewportH / 2f,
        ) {
            val clamped = targetScale.coerceIn(1f, 5f)
            flingJob?.cancel()
            zoomAnimJob?.cancel()
            val startScale = scale
            val startX = offsetX
            val startY = offsetY
            val ratio = clamped / startScale.coerceAtLeast(0.01f)
            val targetX = if (clamped <= 1.01f) {
                0f
            } else {
                clampX(startX * ratio + (anchorX - viewportW / 2f) * (1f - ratio), clamped)
            }
            val targetY = if (clamped <= 1.01f) {
                0f
            } else {
                clampY(startY * ratio + (anchorY - viewportH / 2f) * (1f - ratio), clamped)
            }
            zoomAnimJob = scope.launch {
                val anim = Animatable(0f)
                anim.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        stiffness = Spring.StiffnessMediumLow,
                        dampingRatio = Spring.DampingRatioNoBouncy,
                    ),
                ) {
                    val t = value
                    scale = startScale + (clamped - startScale) * t
                    offsetX = startX + (targetX - startX) * t
                    offsetY = startY + (targetY - startY) * t
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(viewportW, viewportH) {
                    detectTapGestures(
                        onDoubleTap = { tap ->
                            animateZoomTo(if (scale > 1.15f) 1f else 2.5f, tap.x, tap.y)
                        },
                    )
                }
                .pointerInput(viewportW, viewportH) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        flingJob?.cancel()
                        zoomAnimJob?.cancel()
                        val velocityTracker = VelocityTracker()
                        var dragging = false
                        var hadMultiTouch = false
                        val touchSlop = viewConfiguration.touchSlop
                        var accumX = 0f
                        var accumY = 0f

                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break

                            if (pressed.size >= 2) {
                                hadMultiTouch = true
                                dragging = true
                                val zoom = event.calculateZoom()
                                val pan = event.calculatePan()
                                val centroid = event.calculateCentroid(useCurrent = true)
                                val newScale = (scale * zoom).coerceIn(1f, 5f)
                                val ratio = newScale / scale
                                scale = newScale
                                if (newScale <= 1.01f) {
                                    offsetX = 0f
                                    offsetY = 0f
                                } else {
                                    offsetX = clampX(
                                        offsetX * ratio + (centroid.x - viewportW / 2f) * (1f - ratio) + pan.x,
                                        newScale,
                                    )
                                    offsetY = clampY(
                                        offsetY * ratio + (centroid.y - viewportH / 2f) * (1f - ratio) + pan.y,
                                        newScale,
                                    )
                                }
                                event.changes.forEach { it.consume() }
                            } else if (scale > 1.01f && !hadMultiTouch) {
                                val change = pressed.first()
                                val delta = change.position - change.previousPosition
                                if (!dragging) {
                                    accumX += delta.x
                                    accumY += delta.y
                                    if (hypot(accumX, accumY) > touchSlop) {
                                        dragging = true
                                        offsetX = clampX(offsetX + accumX, scale)
                                        offsetY = clampY(offsetY + accumY, scale)
                                    }
                                } else {
                                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                                    offsetX = clampX(offsetX + delta.x, scale)
                                    offsetY = clampY(offsetY + delta.y, scale)
                                }
                                if (dragging && change.positionChanged()) {
                                    change.consume()
                                }
                            }
                        }

                        if (dragging && !hadMultiTouch && scale > 1.01f) {
                            val v = velocityTracker.calculateVelocity()
                            flingJob = scope.launch {
                                val decay = FloatExponentialDecaySpec(frictionMultiplier = 1.6f)
                                launch {
                                    var prevX = 0f
                                    animateDecay(0f, v.x, decay) { value, _ ->
                                        offsetX = clampX(offsetX + (value - prevX), scale)
                                        prevX = value
                                    }
                                }
                                launch {
                                    var prevY = 0f
                                    animateDecay(0f, v.y, decay) { value, _ ->
                                        offsetY = clampY(offsetY + (value - prevY), scale)
                                        prevY = value
                                    }
                                }
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offsetX
                        translationY = offsetY
                    },
            )

            if (scale > 1.05f) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color.Black.copy(alpha = 0.65f),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 18.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { animateZoomTo(1f) },
                ) {
                    Text(
                        text = "${"%.1f".format(Locale.US, scale)}x · 点按复位",
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ExternalFileActions(app: AppState, local: File, name: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var preparing by remember(local) { mutableStateOf(false) }

    fun handoff(share: Boolean) {
        if (preparing) return
        preparing = true
        scope.launch {
            try {
                app.attachmentRequest {
                    val copy = app.externalCopy(local, name)
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", copy, name)
                    if (share) {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = mimeFor(name)
                            putExtra(Intent.EXTRA_STREAM, uri)
                            clipData = ClipData.newRawUri(name, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(send, "分享 $name"))
                    } else {
                        openUriExternally(context, uri, name)
                    }
                }
            } finally {
                preparing = false
            }
        }
    }

    if (preparing) {
        CircularProgressIndicator(Modifier.padding(12.dp).size(20.dp), strokeWidth = 2.dp)
    } else {
        GlassIconButton(LiteIcon.External, onClick = { handoff(false) }, label = "用其他应用打开")
        GlassIconButton(LiteIcon.Share, onClick = { handoff(true) })
    }
}

private fun mimeFor(name: String): String =
    android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
        ?: "*/*"

private fun openUriExternally(context: Context, uri: android.net.Uri, fileName: String, mimeType: String? = null) {
    val mime = mimeType ?: mimeFor(fileName)
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mime)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(Intent.createChooser(intent, "打开 $fileName"))
}

/**
 * 富文本图文混排渲染组件：把 HTML 中的 `<img>` 解析为带学校会话鉴权的真实高清图片，
 * 避免 Android `Html.fromHtml` 把图片变成 `\uFFFC` 占位符框；支持点击放大与保存。
 */
@Composable
fun RichContentView(
    app: AppState,
    html: String,
    emptyHint: String,
    onImageClick: (String, Bitmap?) -> Unit,
) {
    val p = LocalLiteColors.current
    val blocks = remember(html, app.api.baseUrl) { Fmt.parseRichBlocks(html, app.api.baseUrl) }

    if (blocks.isEmpty()) {
        Text(
            text = emptyHint,
            style = MaterialTheme.typography.bodyMedium,
            color = p.ink3,
        )
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        blocks.forEach { block ->
            when (block) {
                is Fmt.RichBlock.Text -> {
                    Text(
                        text = block.text,
                        style = MaterialTheme.typography.bodyLarge,
                        color = p.ink,
                    )
                }

                is Fmt.RichBlock.Image -> {
                    InlineRichImage(
                        app = app,
                        url = block.url,
                        onClick = { bmp -> onImageClick(block.url, bmp) },
                    )
                }
            }
        }
    }
}

@Composable
private fun InlineRichImage(
    app: AppState,
    url: String,
    onClick: (Bitmap?) -> Unit,
) {
    val p = LocalLiteColors.current
    var bitmap by remember(url) { mutableStateOf<Bitmap?>(null) }
    var loading by remember(url) { mutableStateOf(true) }
    var failed by remember(url) { mutableStateOf(false) }
    var retryTick by remember(url) { mutableIntStateOf(0) }

    LaunchedEffect(url, retryTick) {
        loading = true
        failed = false
        val bmp = app.attachmentRequest(onFailure = {}) { app.api.fetchBitmap(url) }
        if (bmp != null) {
            bitmap = bmp
        } else {
            failed = true
        }
        loading = false
    }

    when {
        bitmap != null -> {
            val bmp = bitmap!!
            val ratio = (bmp.width.toFloat() / bmp.height.toFloat()).coerceIn(0.45f, 2.5f)
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "公告插图",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(ratio)
                    .clip(RoundedCornerShape(14.dp))
                    .background(p.cardAlt)
                    .springClickable { onClick(bmp) },
            )
        }

        loading -> {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = p.cardAlt,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(150.dp),
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = p.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("正在加载图片…", style = MaterialTheme.typography.bodySmall, color = p.ink3)
                    }
                }
            }
        }

        failed -> {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = p.cardAlt,
                modifier = Modifier
                    .fillMaxWidth()
                    .springClickable { retryTick++ },
            ) {
                Text(
                    text = "图片加载失败，点击重试",
                    style = MaterialTheme.typography.bodySmall,
                    color = p.ink3,
                    modifier = Modifier.padding(14.dp),
                )
            }
        }
    }
}

/**
 * 富文本内嵌图片全屏缩放 & 下载保存查看器。
 */
@Composable
fun InlineImageViewerDialog(
    app: AppState,
    url: String,
    initialBitmap: Bitmap?,
    onDismiss: () -> Unit,
) {
    val p = LocalLiteColors.current
    val context = LocalContext.current
    val download = rememberDownloadAction(app) {
        app.attachmentRequest {
            val image = app.api.saveImageToDownloads(context, url, "TronClass_${System.currentTimeMillis()}")
            app.showNotice("图片已保存到 下载/TronClassLite/")
            openUriExternally(context, image.uri, image.name, image.mime)
        }
    }
    var bmp by remember(url) { mutableStateOf(initialBitmap) }
    var loadError by remember(url) { mutableStateOf<String?>(null) }

    LaunchedEffect(url) {
        if (bmp == null) {
            bmp = app.attachmentRequest(onFailure = { loadError = it }) { app.api.fetchBitmap(url) }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(p.canvas)
                .navigationBarsPadding(),
        ) {
            GlassTopBar(
                title = "图片预览",
                subtitle = "双指缩放查看 · 点击右上角保存",
                onBack = onDismiss,
                actions = {
                    GlassIconButton(
                        icon = LiteIcon.Download,
                        onClick = download,
                    )
                },
            )
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val loaded = bmp
                if (loaded != null) {
                    ZoomableImageViewer(bitmap = loaded)
                } else if (loadError != null) {
                    Text(loadError.orEmpty(), Modifier.align(Alignment.Center).padding(24.dp), color = p.ink2)
                } else {
                    CircularProgressIndicator(
                        color = p.primary,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
            }
        }
    }
}
