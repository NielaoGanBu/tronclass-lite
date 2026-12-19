package top.nyqking.kb.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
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
import java.net.URI
import top.nyqking.kb.UsstPortal

/** 学校只在其自己的网页上接收凭证。客户端不注入脚本、不读取表单、不接受外站跳转。 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun SchoolSignIn(onAuthenticated: () -> Unit, onDismiss: () -> Unit) {
    val colors = LocalKbColors.current
    val entry = UsstPortal.Service.ACADEMIC.entry
    val done by rememberUpdatedState(onAuthenticated)
    var web by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var completing by remember { mutableStateOf(false) }

    fun verify() {
        if (completing || web == null) return
        completing = true
        done()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            Modifier.fillMaxSize().background(colors.bg).statusBarsPadding().navigationBarsPadding(),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss) { Text("取消") }
                Text("学校统一身份认证", color = colors.text, fontSize = 16.sp)
                TextButton(onClick = { web?.loadUrl(entry) }) { Text("重试") }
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
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                if (!request.isForMainFrame) return false
                                val raw = request.url.toString()
                                val target = UsstPortal.schoolNavigation(raw)
                                if (target == raw) return false
                                if (target != null && request.method == "GET") view.loadUrl(target) else {
                                    error = "未打开校外页面，请从学校入口重试"
                                    loading = false
                                }
                                return true
                            }

                            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                if (web !== view) return
                                loading = true
                                error = null
                            }

                            override fun onReceivedError(view: WebView, request: WebResourceRequest, failure: WebResourceError) {
                                if (web === view && request.isForMainFrame) {
                                    error = "学校页面加载失败，请检查网络后重试"
                                    loading = false
                                }
                            }

                            override fun onPageFinished(view: WebView, url: String) {
                                if (web !== view || view.url != url) return
                                loading = false
                                if (error != null || !UsstPortal.trusted(url)) return
                                val uri = URI(url)
                                if (uri.host == UsstPortal.Service.ACADEMIC.host &&
                                    uri.path.orEmpty().startsWith("/jwglxt/") && "login" !in uri.path
                                ) verify()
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
                Text(error ?: "如已完成学校认证，可手动继续", color = colors.muted,
                    fontSize = 13.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = ::verify, enabled = !completing) { Text("我已登录") }
            }
        }
    }
}
