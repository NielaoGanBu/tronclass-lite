package top.nyqking.kb.ui

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.nyqking.kb.CampusSession
import top.nyqking.kb.SelectionRead
import top.nyqking.kb.SelectionReads
import top.nyqking.kb.SelectionRound
import top.nyqking.kb.SelectionScope
import top.nyqking.kb.SelectionSnapshot
import top.nyqking.kb.UsstPortal
import top.nyqking.kb.selectionBlock

/** 与认证窗口完全分开。只允许既有教务会话、固定首页和查询资源，不给网页暴露原生桥。 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun SelectionReadWindow(scope: SelectionScope, dismiss: () -> Unit, accept: (SelectionSnapshot) -> Unit) {
    val ctx = LocalContext.current.applicationContext
    val c = LocalKbColors.current
    val jobs = rememberCoroutineScope()
    var web by remember { mutableStateOf<WebView?>(null) }
    var script by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(true) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(scope) {
        try {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                error = "请更新 Android 系统 WebView 后再打开只读查询。"
                busy = false
                return@LaunchedEffect
            }
            script = CampusSession.selectionRead(ctx, scope, recover = true) { _, _ ->
                ctx.assets.open("kb_selection_read.js").bufferedReader().use { it.readText() }
            }
        } catch (e: Exception) {
            error = if (e is CancellationException) "账号已变更，请返回校园页。"
                else selectionBlock(e).label + "。请先同步课表，必要时在「官网选课」重新登录。"
            busy = false
        }
    }

    fun collect() {
        val view = web ?: return
        if (!loaded || busy || view.url?.substringBefore('#') != SelectionRound.ENTRY) return
        busy = true
        error = null
        view.evaluateJavascript("window.__kbReadPage ? window.__kbReadPage() : null") { raw ->
            if (web !== view || view.url?.substringBefore('#') != SelectionRound.ENTRY) return@evaluateJavascript
            jobs.launch {
                try {
                    if (raw.isNullOrBlank() || raw == "null" || raw.length > 2_000_000) {
                        error = "未识别选课页面，请重新打开。"
                        return@launch
                    }
                    // 网页已经遇到限流、验证或登录页时，不再发送额外的账号核对请求。
                    withContext(Dispatchers.Default) { SelectionReads.checkResponse(SelectionReads.json(raw).asJsonObject) }
                    val result = CampusSession.selectionRead(ctx, scope) { _, student ->
                        SelectionReads.snapshot(raw, scope, student)
                    }
                    if (web === view && view.url?.substringBefore('#') == SelectionRound.ENTRY) accept(result)
                } catch (e: Exception) {
                    error = if (e is CancellationException) "登录状态已变化，请重新验证。" else selectionBlock(e).label
                } finally { busy = false }
            }
        }
    }

    Dialog(onDismissRequest = dismiss, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false, securePolicy = SecureFlagPolicy.SecureOn,
    )) {
        Column(Modifier.fillMaxSize().background(c.bg).statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth()) {
                TextButton(dismiss) { Text("关闭") }
                Text("官网只读查询", Modifier.weight(1f).padding(vertical = 13.dp), color = c.text, fontSize = 16.sp)
                TextButton(::collect, enabled = loaded && !busy) { Text("读取结果") }
            }
            Text(error ?: "在官网点「查询」，展开所需课程及完整已选列表后点「读取结果」。此窗口只供查询。",
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                color = if (error == null) c.muted else c.mustInk, fontSize = 13.sp, lineHeight = 19.sp)
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            script?.let { observer ->
                AndroidView(modifier = Modifier.fillMaxWidth().weight(1f), factory = { context ->
                    WebView(context).apply {
                        web = this
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        settings.cacheMode = WebSettings.LOAD_NO_CACHE
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                request.isForMainFrame || !SelectionRead.allowedResource(request.url.toString(), request.method)

                            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                val raw = request.url.toString()
                                if (SelectionRead.allowedResource(raw, request.method) &&
                                    (!request.isForMainFrame || raw == SelectionRound.ENTRY)) return null
                                if (request.isForMainFrame) view.post {
                                    if (web === view) {
                                        error = "请先在「官网选课」重新验证学校账号。"
                                        busy = false
                                        loaded = false
                                    }
                                }
                                return WebResourceResponse("text/plain", "UTF-8", 403, "Read only", emptyMap(),
                                    ByteArrayInputStream(ByteArray(0)))
                            }

                            override fun onPageFinished(view: WebView, url: String) {
                                if (web !== view) return
                                loaded = url.substringBefore('#') == SelectionRound.ENTRY && view.url == url
                                if (!loaded) error = "会话已失效，请在「官网选课」重新认证。"
                                busy = false
                            }

                            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                                if (web !== view || (!request.isForMainFrame && response.statusCode != 429)) return
                                error = if (response.statusCode == 429) "请求受限，请稍后再试。" else "学校未允许本次查询，请先登录官网。"
                                busy = false
                                loaded = false
                            }
                        }
                        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                            WebViewCompat.addDocumentStartJavaScript(this, observer, setOf(UsstPortal.JWGL))
                            loadUrl(SelectionRound.ENTRY)
                        } else {
                            error = "系统 WebView 暂不支持只读查询。"
                            busy = false
                        }
                    }
                }, onReset = null, onRelease = {
                    web = null
                    it.stopLoading()
                    it.destroy()
                })
            }
        }
    }
}
