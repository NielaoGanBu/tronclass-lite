package top.nyqking.tronclasslite.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.launch
import top.nyqking.tronclasslite.data.Store
import java.net.URL

/**
 * 直连学校统一身份认证登录：
 * - 通过内置 WebView 直接访问学校 `/login`，全程直连学校服务器，不经任何中转；
 * - 检测到成功跳回学校主页后同步 Cookie 并校验会话，立即进入主界面。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LoginScreen(app: AppState) {
    val p = LocalLiteColors.current
    val scope = rememberCoroutineScope()

    var baseUrl by remember { mutableStateOf(app.store.baseUrl) }
    var showSiteDialog by remember { mutableStateOf(false) }
    var showWebLogin by remember { mutableStateOf(app.sessionExpired) }
    var webProgress by remember { mutableIntStateOf(0) }
    val ticket = remember(baseUrl) { app.store.sessionEpoch.capture() }
    var checking by remember(baseUrl) { mutableStateOf(false) }
    var statusText by remember(baseUrl) { mutableStateOf<String?>(null) }
    var webViewRef by remember(baseUrl) { mutableStateOf<WebView?>(null) }
    fun current() = showWebLogin && ticket == app.store.sessionEpoch.capture()

    fun finishLoginCheck() {
        if (checking || !current()) return
        checking = true
        statusText = "正在同步学校会话…"
        scope.launch {
            if (!current()) {
                checking = false
                statusText = null
                return@launch
            }
            val cm = CookieManager.getInstance()
            cm.flush()
            val cookie = cm.getCookie(baseUrl).orEmpty()
            if (cookie.isNotBlank()) app.store.cookie = cookie
            val ok = runCatching { app.api.verifySession() }.getOrNull()
            checking = false
            statusText = null
            if (ok != null && current()) app.onAuthenticated(ok)
        }
    }

    if (!showWebLogin) {
        // 欢迎引导屏：液态玻璃深邃渐变 + 现代卡片操作区
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        if (p.dark) {
                            listOf(Color(0xFF1A2640), Color(0xFF111829), Color(0xFF0A0D15))
                        } else {
                            listOf(Color(0xFF283A5A), Color(0xFF1C2B46), Color(0xFF131D31))
                        },
                    ),
                )
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 22.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.White.copy(alpha = 0.14f))
                            .springClickable { showSiteDialog = true }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LiteIconView(LiteIcon.School, tint = Color.White, size = 15.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = runCatching { URL(baseUrl).host }.getOrDefault(baseUrl),
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .size(80.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(Color.White.copy(alpha = 0.28f), Color.White.copy(alpha = 0.10f)),
                                ),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        LiteIconView(LiteIcon.Book, tint = Color.White, size = 38.dp, strokeWidthDp = 1.9f)
                    }
                    Spacer(Modifier.height(20.dp))
                    Text(
                        text = "畅课 Lite",
                        color = Color.White,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "精简直连版 · 仅保留最核心的课堂功能",
                        color = Color.White.copy(alpha = 0.78f),
                        fontSize = 14.sp,
                    )
                    Spacer(Modifier.height(26.dp))

                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = Color.White.copy(alpha = 0.12f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            FeatureBullet(LiteIcon.Radar, "课堂签到", "数字、二维码、自主、GPS 与蓝牙雷达")
                            FeatureBullet(LiteIcon.Task, "作业与附件", "上传草稿、正式提交及文档图片高清预览")
                            FeatureBullet(LiteIcon.Exam, "测验与讨论", "随堂测试成绩、讨论区发帖与即时回复")
                            FeatureBullet(LiteIcon.Poll, "问卷与点名记录", "课堂投票互动、课程公告及出勤统计")
                        }
                    }
                }

                Column(modifier = Modifier.fillMaxWidth()) {
                    if (app.sessionExpired) {
                        Text(
                            text = "登录会话已失效，请重新验证统一身份认证",
                            color = Color(0xFFFDE68A),
                            fontSize = 12.5.sp,
                            modifier = Modifier.padding(bottom = 10.dp),
                        )
                    }
                    Button(
                        onClick = { showWebLogin = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFFDFBF7),
                            contentColor = Color(0xFF1D2C48),
                        ),
                    ) {
                        Text("登录学校一网畅学", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "直连 $baseUrl，账号密码仅提交给学校认证页",
                        color = Color.White.copy(alpha = 0.62f),
                        fontSize = 11.5.sp,
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    } else {
        // 学校认证 WebView 页
        val targetHost = remember(baseUrl) { runCatching { URL(baseUrl).host }.getOrDefault("") }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(p.canvas)
                .navigationBarsPadding(),
        ) {
            GlassTopBar(
                title = "学校统一身份认证",
                subtitle = statusText ?: targetHost,
                onBack = { showWebLogin = false },
                actions = {
                    GlassIconButton(
                        icon = LiteIcon.School,
                        onClick = { showSiteDialog = true },
                    )
                    GlassIconButton(
                        icon = LiteIcon.Refresh,
                        onClick = { webViewRef?.loadUrl("$baseUrl/login") },
                    )
                },
            )

            if (webProgress in 1..99 || checking) {
                LinearProgressIndicator(
                    progress = { if (checking) 0.85f else webProgress / 100f },
                    modifier = Modifier.fillMaxWidth().height(2.5.dp),
                    color = p.primary,
                    trackColor = p.primarySoft,
                )
            }

            key(baseUrl) {
                AndroidView(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            val cm = CookieManager.getInstance()
                            cm.setAcceptCookie(true)
                            cm.setAcceptThirdPartyCookies(this, true)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    webProgress = newProgress
                                }
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean = false

                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    super.onPageStarted(view, url, favicon)
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    val u = url.orEmpty()
                                    val host = runCatching { URL(u).host }.getOrDefault("")
                                    val path = runCatching { URL(u).path }.getOrDefault("")
                                    if (host == targetHost && !path.startsWith("/login") && !path.startsWith("/auth")) {
                                        view?.evaluateJavascript(
                                            "(function(){var e=document.getElementById('userId');return e?e.getAttribute('data-id'):'';})()",
                                        ) { raw ->
                                            if (!current() || view !== webViewRef) return@evaluateJavascript
                                            val uid = raw?.trim('"', ' ')?.toLongOrNull()
                                            if (uid != null && uid > 0L) app.store.userId = uid
                                            finishLoginCheck()
                                        }
                                    }
                                }
                            }
                            loadUrl("$baseUrl/login")
                            webViewRef = this
                        }
                    },
                )
            }

            Surface(
                color = p.card,
                tonalElevation = 0.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "登录完成后会自动跳转，若未跳转请点右侧按钮",
                        style = MaterialTheme.typography.bodySmall,
                        color = p.ink3,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(10.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(p.primary)
                            .springClickable(enabled = !checking) { finishLoginCheck() }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = if (checking) "验证中…" else "我已登录",
                            color = p.onPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }

    if (showSiteDialog) {
        var input by remember(baseUrl) { mutableStateOf(baseUrl) }
        AlertDialog(
            onDismissRequest = { showSiteDialog = false },
            containerColor = p.card,
            title = { Text("设置学校 TronClass 地址", color = p.ink) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "默认直连上海理工大学一网畅学，也可改成你所在学校的 TronClass 域名：",
                        style = MaterialTheme.typography.bodySmall,
                        color = p.ink2,
                    )
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        singleLine = true,
                        placeholder = { Text(Store.DEFAULT_BASE_URL) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val normalized = Store.normalizeUrl(input)
                        // 切站时由 key(baseUrl) 重建 WebView，旧页面回调不能接管新站。
                        app.store.baseUrl = normalized
                        baseUrl = normalized
                        showSiteDialog = false
                    },
                ) { Text("保存", color = p.primary, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showSiteDialog = false }) { Text("取消", color = p.ink3) }
            },
        )
    }
}

@Composable
private fun FeatureBullet(icon: LiteIcon, title: String, desc: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            LiteIconView(icon, tint = Color.White, size = 16.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(desc, color = Color.White.copy(alpha = 0.72f), fontSize = 12.sp)
        }
    }
}
