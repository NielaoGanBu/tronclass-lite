package top.nyqking.tronclasslite.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.net.URL
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import top.nyqking.kb.CampusSession
import top.nyqking.kb.ui.SchedulePages
import top.nyqking.tronclasslite.R
import top.nyqking.tronclasslite.data.SchoolSession
import top.nyqking.tronclasslite.data.SessionExpiredException
import top.nyqking.tronclasslite.data.Store

/**
 * 直连学校统一身份认证登录：
 * - 通过内置 WebView 直接访问学校 `/login`，全程直连学校服务器，不经任何中转；
 * - 检测到成功跳回学校主页后同步 Cookie 并校验会话，立即进入主界面。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun LoginScreen(
    app: AppState,
    campus: SchedulePages,
    reauth: Boolean = false,
    onCancel: () -> Unit = {},
) {
    val p = LocalLiteColors.current
    val context = LocalContext.current

    var baseUrl by remember { mutableStateOf(app.store.baseUrl) }
    var showSiteDialog by remember { mutableStateOf(!SchoolSession.validSite(baseUrl)) }
    var showWebLogin by remember { mutableStateOf(app.sessionExpired || reauth) }
    var webProgress by remember(baseUrl) { mutableIntStateOf(0) }
    val ticket = remember(baseUrl) { app.store.sessionEpoch.capture() }
    var checking by remember(baseUrl) { mutableStateOf(false) }
    var statusText by remember(baseUrl) { mutableStateOf<String?>(null) }
    var webViewRef by remember(baseUrl) { mutableStateOf<WebView?>(null) }
    var cleaned by remember(baseUrl) { mutableStateOf(false) }
    var cleanupFailed by remember(baseUrl) { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }

    // 课表先登录时必须保留同一所学校的 CAS 会话。退出、换站和未验证的历史 Cookie 仍先清理。
    LaunchedEffect(baseUrl, attempt) {
        if (CampusSession.isUsst(baseUrl) && CampusSession.hasVerifiedSession(context)) {
            cleaned = true
            return@LaunchedEffect
        }
        cleanupFailed = false
        try {
            val cm = CookieManager.getInstance()
            WebStorage.getInstance().deleteAllData()
            suspendCancellableCoroutine { done ->
                cm.removeAllCookies { done.resume(Unit) }
            }
            withContext(Dispatchers.IO) { cm.flush() }
            cleaned = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            cleanupFailed = true
        }
    }

    fun leaveLogin() {
        if (reauth) onCancel()
        showWebLogin = false
        statusText = null
    }
    BackHandler(enabled = showWebLogin && !showSiteDialog, onBack = ::leaveLogin)

    // 清理 WebView 失败或仍在进行时，只阻止创建新的校方登录页。
    if (showWebLogin && !cleaned) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (cleanupFailed) {
                    Button(onClick = { attempt++ }) { Text("清除旧会话失败，点击重试") }
                } else {
                    LinearProgressIndicator()
                }
                Spacer(Modifier.height(24.dp))
                TextButton(onClick = ::leaveLogin) { Text("返回") }
            }
        }
        return
    }

    // 每次新导航取消旧校验，页面完成和 history 跳转共用一次防抖校验。
    var checkRequest by remember(baseUrl, showWebLogin) { mutableIntStateOf(0) }
    LaunchedEffect(webViewRef, checkRequest, showWebLogin) {
        val view = webViewRef
        fun current() = showWebLogin && view != null && view === webViewRef &&
            ticket == app.store.sessionEpoch.capture()
        if (checkRequest == 0 || !current()) return@LaunchedEffect
        delay(250)
        if (!current()) return@LaunchedEffect
        checking = true
        statusText = "正在同步学校会话…"
        try {
            val info = SchoolSession.verifyAfterReturn { app.api.verifySession() }
            if (!current()) return@LaunchedEffect
            if (!app.compatibleProfile(info)) {
                statusText = "本机课表属于其他账号，请返回设置备份并退出原账号"
                return@LaunchedEffect
            }
            val sealed = app.store.prepareBinding(info.id)
            if (current()) {
                app.onAuthenticated(ticket, info, sealed)
                if (reauth) onCancel()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SessionExpiredException) {
            if (current()) statusText = "请先完成学校登录"
        } catch (_: Exception) {
            if (current()) statusText = "验证失败，请检查网络后点「我已登录」重试"
        } finally {
            checking = false
        }
    }

    if (!showWebLogin) {
        ImmersiveBars()
        CampusWelcome(
            onMessages = { app.messageTarget = 0L },
            host = runCatching { URL(baseUrl).host }.getOrDefault(baseUrl),
            expired = app.sessionExpired,
            usst = CampusSession.isUsst(baseUrl),
            onChooseSite = { showSiteDialog = true },
            onClassroom = {
                if (SchoolSession.validSite(baseUrl)) showWebLogin = true else showSiteDialog = true
            },
            campus = campus,
        )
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
                onBack = ::leaveLogin,
                actions = {
                    if (!reauth) GlassIconButton(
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
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    webProgress = newProgress
                                }
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    if (!request.isForMainFrame || !CampusSession.isUsst(baseUrl)) return false
                                    val original = request.url.toString()
                                    val target = CampusSession.loginDestination(original)
                                    if (target == original) return false
                                    if (target != null && request.method == "GET") view.loadUrl(target)
                                    else statusText = "学校认证跳转异常，请重试"
                                    return true
                                }

                                override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                                    if (view !== webViewRef) return
                                    checkRequest = 0
                                    statusText = null
                                }

                                private fun checkReturn(view: WebView, url: String?) {
                                    if (view !== webViewRef || !SchoolSession.sameOrigin(baseUrl, url.orEmpty())) return
                                    // 上理 CAS 的 service 本身就是 /login，不可按路径跳过。
                                    checkRequest++
                                }

                                override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                                    checkReturn(view, url)
                                }

                                override fun onPageFinished(view: WebView, url: String?) {
                                    checkReturn(view, url)
                                }

                                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                                    if (view === webViewRef && request.isForMainFrame) {
                                        checkRequest = 0
                                        statusText = "登录页加载失败，请检查网络后点右上角刷新"
                                    }
                                }
                            }
                            webViewRef = this
                            loadUrl("$baseUrl/login")
                        }
                    },
                    onReset = null,
                    onRelease = { view ->
                        if (webViewRef === view) webViewRef = null
                        view.stopLoading()
                        view.destroy()
                    },
                )
            }

            Surface(
                color = p.glass,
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
                        text = statusText ?: "登录后自动跳转，若未跳转请点右侧按钮",
                        style = MaterialTheme.typography.bodySmall,
                        color = p.ink3,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(10.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(p.primary)
                            .springClickable(enabled = !checking) { checkRequest++ }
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
            containerColor = p.raised,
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
                        isError = !SchoolSession.validSite(Store.normalizeUrl(input)),
                        supportingText = { Text("请使用学校的 HTTPS 地址，不含账号、查询参数或锚点") },
                        placeholder = { Text(Store.DEFAULT_BASE_URL) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = SchoolSession.validSite(Store.normalizeUrl(input)),
                    onClick = {
                        val normalized = Store.normalizeUrl(input)
                        if (normalized != baseUrl) {
                            app.changeSite(normalized)
                        }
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
private fun CampusWelcome(
    onMessages: () -> Unit,
    host: String,
    expired: Boolean,
    usst: Boolean,
    onChooseSite: () -> Unit,
    onClassroom: () -> Unit,
    campus: SchedulePages,
) {
    val dark = LocalLiteColors.current.dark
    var more by remember { mutableStateOf(false) }
    val entrance = remember { Animatable(0f) }
    LaunchedEffect(entrance) { entrance.animateTo(1f, tween(240)) }
    Box(
        Modifier.fillMaxSize()
            .background(
                Brush.verticalGradient(
                    if (dark) listOf(Color(0xFF102657), Color(0xFF050D24))
                    else listOf(Color(0xFF1946A3), Color(0xFF112E75), Color(0xFF0C1D45)),
                )
            )
            .drawBehind {
                val light = Color(0xFF5AABFF).copy(alpha = if (dark) .18f else .32f)
                drawRect(Brush.radialGradient(listOf(light, Color.Transparent),
                    Offset(size.width * .82f, size.height * .08f), 320.dp.toPx()))
                val center = Offset(size.width * .5f, size.height * .36f)
                repeat(4) { i ->
                    drawCircle(Color.White.copy(.065f - .01f * i), (124 + i * 56).dp.toPx(),
                        center, style = Stroke(1.dp.toPx()))
                }
            }.statusBarsPadding().navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier.widthIn(max = 500.dp).fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.align(Alignment.End)) {
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(.12f))
                        .springClickable { more = true }
                        .semantics { contentDescription = "更多选项" },
                    contentAlignment = Alignment.Center,
                ) { LiteIconView(LiteIcon.More, Color.White, size = 22.dp) }
                DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                    DropdownMenuItem(text = { Text("畅课站点设置") }, onClick = { more = false; onChooseSite() })
                    if (usst) {
                        DropdownMenuItem(text = { Text("从本地备份恢复") }, onClick = { more = false; campus.restore() })
                        DropdownMenuItem(text = { Text("打开课表分享链接") }, onClick = { more = false; campus.importLink() })
                        campus.loadDemo?.let { demo ->
                            DropdownMenuItem(text = { Text("加载演示数据") }, onClick = { more = false; demo() })
                        }
                    }
                    DropdownMenuItem(text = { Text("消息中心") }, onClick = { more = false; onMessages() })
                    DropdownMenuItem(text = { Text("关于与开源许可") }, onClick = { more = false; campus.about() })
                }
            }
            Column(
                Modifier.padding(vertical = 42.dp).graphicsLayer {
                    alpha = entrance.value
                    translationY = (1f - entrance.value) * 10.dp.toPx()
                },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CampusMark(96.dp)
                Spacer(Modifier.height(22.dp))
                Text(stringResource(R.string.app_name), color = Color.White,
                    fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Spacer(Modifier.height(6.dp))
                Text(if (usst) "上海理工大学" else host, color = Color(0xFFCEE1FF), fontSize = 15.sp)
            }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (expired) {
                    Text("畅课会话已失效，请重新登录", color = Color(0xFFFFDE85), fontSize = 13.sp)
                }
                Button(
                    onClick = onClassroom,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF143477)),
                    modifier = Modifier.fillMaxWidth().height(58.dp),
                    shape = RoundedCornerShape(18.dp),
                ) {
                    LiteIconView(LiteIcon.School, Color(0xFF164BCE), size = 22.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(if (usst) "学校统一登录" else "登录畅课", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                }
                Text(
                    if (usst) "一次登录，同步课程、作业、课表与成绩" else "自定义站点仅使用畅课功能",
                    color = Color(0xFFC6D8FA), fontSize = 13.sp, lineHeight = 20.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 12.dp),
                )
            }
        }
    }
}
