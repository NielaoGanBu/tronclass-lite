package top.nyqking.kb.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.ByteArrayInputStream
import java.net.URI
import top.nyqking.kb.SelectionRound
import top.nyqking.kb.UsstPortal

internal enum class AcademicPage(val title: String, val hint: String) {
    SELECTION("校方自主选课", "这是教务官网，请自行核对账号、学期和选课结果。"),
    PLAN("校方教务首页", "信息查询 → 教学计划执行查看 → 勾选专业 → 课程信息 → 选择学年学期"),
}

/** 学校只在其自己的网页上接收凭证。客户端不注入脚本、不读取表单、不接受外站跳转。 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun SchoolSignIn(
    onAuthenticated: () -> Unit,
    onDismiss: () -> Unit,
    service: UsstPortal.Service = UsstPortal.Service.ACADEMIC,
    onPrivateDormReturn: ((String) -> Unit)? = null,
    academicPage: AcademicPage? = null,
) {
    require(academicPage == null || service == UsstPortal.Service.ACADEMIC)
    val colors = LocalKbColors.current
    val dorm = service == UsstPortal.Service.DORM
    val privateDorm = dorm && onPrivateDormReturn != null
    val entry = if (privateDorm) UsstPortal.DORM_LOGIN else service.entry
    val dormReturn by rememberUpdatedState(onPrivateDormReturn)
    val done by rememberUpdatedState(onAuthenticated)
    var web by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var completing by remember { mutableStateOf(false) }
    var openSelection by remember { mutableStateOf(academicPage == AcademicPage.SELECTION) }

    fun verify() {
        if (privateDorm || completing || web == null || error != null) return
        completing = true
        done()
    }

    fun consumeReturn(view: WebView, url: String) {
        if (web !== view || !privateDorm || completing || !service.returned(url)) return
        completing = true
        view.stopLoading()
        dormReturn?.invoke(url)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            securePolicy = androidx.compose.ui.window.SecureFlagPolicy.SecureOn,
        ),
    ) {
        Column(
            Modifier.fillMaxSize().background(colors.bg).statusBarsPadding().navigationBarsPadding(),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss) { Text(if (academicPage == null) "取消" else "关闭") }
                Text(academicPage?.title ?: "学校统一身份认证", color = colors.text, fontSize = 16.sp)
                TextButton(onClick = {
                    openSelection = academicPage == AcademicPage.SELECTION
                    web?.loadUrl(entry)
                }) { Text("重试") }
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            AndroidView(
                modifier = Modifier.fillMaxWidth().weight(1f),
                factory = { context ->
                    WebView(context).apply {
                        web = this
                        CookieManager.getInstance().setAcceptCookie(true)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        if (academicPage != null) {
                            settings.setSupportZoom(true)
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                        }
                        if (dorm || academicPage != null) {
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                            settings.cacheMode = WebSettings.LOAD_NO_CACHE
                            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                        }
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        webViewClient = object : WebViewClient() {
                            private fun showAuthentication(view: WebView, url: String) {
                                if (!dorm) return
                                // 重定向链有时只收到首个 onPageStarted，页面提交和加载完成时也核对最终站点。
                                val auth = service.navigation(url) != null && URI(url).host != service.host
                                view.visibility = if (auth) View.VISIBLE else View.INVISIBLE
                            }

                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                if (!request.isForMainFrame) return false
                                val raw = request.url.toString()
                                if (privateDorm && service.returned(raw)) {
                                    if (request.method == "GET") consumeReturn(view, raw)
                                    else error = "校方回调格式已变化，请重试"
                                    return true
                                }
                                val target = service.navigation(raw)
                                if (privateDorm && target != null && URI(target).host == service.host) {
                                    error = "校方回调地址已变化，请重试"
                                    return true
                                }
                                if (target == raw) return false
                                if (target != null && request.method == "GET") view.loadUrl(target) else {
                                    error = "未打开校外页面，请从学校入口重试"
                                    loading = false
                                }
                                return true
                            }

                            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                // WebView 的 POST 不一定触发 shouldOverrideUrlLoading。仅让校方页面处理表单。
                                val raw = request.url.toString()
                                if (privateDorm && request.url.host == service.host) {
                                    if (request.isForMainFrame && request.method == "GET" && service.returned(raw)) {
                                        view.post { consumeReturn(view, raw) }
                                    }
                                    return WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(byteArrayOf()))
                                }
                                if ((dorm || academicPage != null) && request.isForMainFrame && service.navigation(raw) == null) {
                                    return WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(byteArrayOf()))
                                }
                                return null
                            }

                            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                if (web !== view) return
                                if (privateDorm && service.returned(url)) {
                                    consumeReturn(view, url)
                                    return
                                }
                                loading = true
                                error = null
                                // 只展示认证页，宿舍首页可能带有上一位登录者的姓名或房间信息。
                                showAuthentication(view, url)
                            }

                            override fun onPageCommitVisible(view: WebView, url: String) {
                                if (web === view && view.url == url) showAuthentication(view, url)
                            }

                            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                                if (web === view && request.isForMainFrame) {
                                    error = "校方页面暂时不可用，请稍后重试"
                                    loading = false
                                }
                            }

                            override fun onReceivedError(view: WebView, request: WebResourceRequest, failure: WebResourceError) {
                                if (web === view && request.isForMainFrame) {
                                    error = if (dorm && !privateDorm) "无法连接宿舍系统，请接入校园网后重试"
                                        else "学校认证页面加载失败，请检查网络后重试"
                                    loading = false
                                }
                            }

                            override fun onPageFinished(view: WebView, url: String) {
                                if (web !== view || view.url != url) return
                                showAuthentication(view, url)
                                loading = false
                                if (error == null && service.returned(url)) {
                                    if (academicPage == null) verify()
                                    else if (openSelection) {
                                        // 只从教务认证落地页导航一次。之后完全交由校方页面和用户操作。
                                        openSelection = false
                                        if (url != SelectionRound.ENTRY) view.loadUrl(SelectionRound.ENTRY)
                                    }
                                }
                            }
                        }
                        loadUrl(entry)
                    }
                },
                onReset = null,
                onRelease = { view ->
                    web = null
                    view.stopLoading()
                    view.destroy()
                },
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(error ?: academicPage?.hint ?: if (privateDorm) "校方认证后自动通过私有接入返回宿舍系统" else "如已完成学校认证，可手动继续", color = colors.muted,
                    fontSize = 13.sp, modifier = Modifier.weight(1f))
                if (academicPage == AcademicPage.SELECTION) {
                    TextButton(onClick = { openSelection = false; web?.loadUrl(SelectionRound.ENTRY) }) { Text("选课入口") }
                } else if (!privateDorm && academicPage == null) {
                    TextButton(onClick = ::verify, enabled = !completing && error == null) { Text("我已登录") }
                }
            }
        }
    }
}
