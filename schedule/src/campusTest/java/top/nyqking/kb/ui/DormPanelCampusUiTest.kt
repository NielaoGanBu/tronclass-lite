package top.nyqking.kb.ui

import android.graphics.Bitmap
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.drawToBitmap
import java.io.File
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import top.nyqking.kb.CampusSession
import top.nyqking.kb.DormElectricity
import top.nyqking.kb.DormEndpoint
import top.nyqking.kb.DormNetwork
import top.nyqking.kb.ScheduleApi
import top.nyqking.kb.ScheduleStore
import top.nyqking.kb.UsstPortal

/** 校方 WebView 使用 Robolectric Shadow，协议请求始终交给合成传输层。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w400dp-h600dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DormPanelCampusUiTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val context get() = ui.activity.applicationContext
    private val student = "00001001"
    private var profile by mutableStateOf<String?>("example-01")
    private var offline by mutableStateOf(false)
    private val calls = AtomicInteger()
    private var networkChange by mutableStateOf(0)
    private var foreground by mutableStateOf(true)
    private var signIns = 0
    private var verifications = 0
    @Volatile private var reply = "ok"

    private val fake = object : UsstPortal.Transport {
        override fun getCookies(url: String) = ""
        override fun setCookie(url: String, value: String) = Unit
        override fun send(url: String, body: String?, cookies: String): UsstPortal.Response {
            assertNull(body)
            calls.incrementAndGet()
            if (url == UsstPortal.Service.DORM.entry) return UsstPortal.Response(302, "https://ids6.usst.edu.cn/authserver/login", "")
            if (url == "https://ids6.usst.edu.cn/authserver/login") return UsstPortal.Response(200, null, """<input type="password">""")
            if (url == "https://ssgl.usst.edu.cn/default.aspx?ticket=example") {
                return UsstPortal.Response(200, null, "<html>模拟宿舍系统</html>")
            }
            assertEquals(UsstPortal.DORM_FEES, url)
            val json = when (reply) {
                "timeout" -> throw SocketTimeoutException()
                "anonymous" -> """{"Success":true,"Status":999,"Data":null}"""
                "wrong" -> """{"Success":true,"Status":200,"Data":{"StudentId":"1","SurplusZMMoney":"765.43 元"}}"""
                "empty" -> """{"Success":true,"Status":"200","Data":{"StudentId":"$student"}}"""
                "partial" -> """{"Success":true,"Status":"200","Data":{"StudentId":"$student","SurplusZM":0,"SurplusKTMoney":"0.00 元"}}"""
                else -> """{"Success":true,"Status":200,"Data":{"StudentId":"$student","SurplusZMMoney":"36.50 元","SurplusZM":"57.40 度","SurplusKTMoney":"12.00 元","SurplusKT":18.87}}"""
            }
            return UsstPortal.Response(200, null, json, contentType = "application/json")
        }
    }

    @Before fun setup() {
        CampusSession.clearBrowserSession(context)
        ScheduleStore.save(context, ScheduleApi.demo(context), student)
        val owner = checkNotNull(DormElectricity.owner(profile, student))
        context.getSharedPreferences("usst_sso", 0).edit().putBoolean("verified_school_session", true)
            .putString("classroom_profile", profile).putString("verified_dorm_owner", owner).apply()
        runBlocking { CampusSession.linkClassroom(context, checkNotNull(profile), fresh = false) { true } }
    }

    @After fun clear() {
        CampusSession.clearBrowserSession(context)
        CampusSession.forgetLocalProfile(context)
        ScheduleStore.clear(context)
    }

    private fun render(
        font: Float = 1f,
        dark: Boolean = false,
        network: DormNetwork = DormNetwork.Direct,
        onPair: () -> Unit = {},
    ) {
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, font)) {
                KbTheme(darkTheme = dark) {
                    val colors = LocalKbColors.current
                    val panel = rememberDormPanel(
                        student, profile, offline, CampusSession.Status.Idle, visible = true,
                        onVerifyStudent = { verifications++ }, transport = fake, network = network,
                        onPairingRequested = onPair, connectivity = networkChange, foreground = foreground,
                    )
                    Column(
                        Modifier.fillMaxSize().background(colors.bg).verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("校园", color = colors.text, fontSize = 22.sp)
                        DormElectricityCard(panel) { signIns++ }
                    }
                }
            }
        }
    }

    private fun await(text: String) {
        ui.waitUntil(timeoutMillis = 8_000) {
            ui.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        ui.waitForIdle()
    }

    private fun authenticationPage(): WebView {
        val dialog = checkNotNull(ShadowDialog.getLatestDialog())
        fun web(v: android.view.View): WebView? {
            if (v is WebView) return v
            if (v is android.view.ViewGroup) return (0 until v.childCount).firstNotNullOfOrNull { web(v.getChildAt(it)) }
            return null
        }
        return checkNotNull(web(checkNotNull(dialog.window).decorView))
    }

    private fun capture(name: String) {
        val output = File(System.getProperty("campus.artifacts"), "$name.png")
        output.parentFile?.mkdirs()
        val bitmap = ui.runOnIdle { ui.activity.window.decorView.drawToBitmap() }
        output.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    @Test fun approvedConnectionRefreshesOnEntryAndRetriesOnceAfterNetworkChange() {
        val endpoint = checkNotNull(DormEndpoint.parse("relay.example.org", "9443", "8.8.8.8"))
        reply = "timeout"
        render(network = DormNetwork.Automatic(endpoint, checkNotNull(profile)))
        await("无法连接校方认证站")
        assertEquals(1, calls.get())
        reply = "ok"
        ui.runOnIdle { networkChange++ }
        ui.mainClock.advanceTimeBy(800)
        await("更新于 ")
        assertEquals(2, calls.get())
        ui.runOnIdle { networkChange++ }
        ui.mainClock.advanceTimeBy(800)
        ui.waitForIdle()
        assertEquals(2, calls.get())
    }

    @Test fun directNetworkChangeDoesNotStartUnrequestedQueries() {
        render()
        ui.runOnIdle { networkChange++ }
        ui.mainClock.advanceTimeBy(800)
        ui.waitForIdle()
        assertEquals(0, calls.get())
    }

    @Test fun explicitQueryThenOfflineRetainsOnlyTheMatchedTimestampedValues() {
        render()
        ui.onNodeWithText("查询余额").assertIsDisplayed()
        assertEquals(0, calls.get())
        capture("dorm-before")
        ui.onNodeWithText("查询余额").performClick()
        await("更新于 ")
        assertEquals(1, calls.get())
        ui.onNodeWithText("36.50 元").assertIsDisplayed()
        ui.onNodeWithText("剩余 18.87 度").assertIsDisplayed()
        capture("dorm-success")
        reply = "timeout"
        ui.onNodeWithText("刷新电费").performClick()
        await("请接入校园网后重试")
        ui.onNodeWithText("上次读数", substring = true).assertIsDisplayed()
        ui.onNodeWithText("36.50 元").assertIsDisplayed()
        capture("dorm-timeout")
        ui.runOnIdle { offline = true }
        ui.onNodeWithText("重新验证").performClick()
        ui.onNodeWithText("12.00 元").assertIsDisplayed()
        assertEquals(1, signIns)
        assertEquals(2, calls.get())
        capture("dorm-offline")
        ui.runOnIdle { profile = "other" }
        ui.onNodeWithText("12.00 元").assertDoesNotExist()
        ui.runOnIdle { offline = false }
        ui.onNodeWithText("同步课表").performClick()
        assertEquals(1, verifications)
        assertEquals(2, calls.get())
    }

    @Test fun directFailureOnlyOffersPairingAndDoesNotContactARelayBeforeConsent() {
        reply = "timeout"
        var prompts = 0
        render(onPair = { prompts++ })
        assertEquals(0, prompts)
        ui.onNodeWithText("查询余额").performClick()
        await("学校直连失败")
        assertEquals(1, prompts)
        assertEquals(1, calls.get())
        assertEquals(0, context.getSharedPreferences("dorm_transport", 0).all.size)
        assertEquals(0, context.getSharedPreferences("dorm_device_leaf", 0).all.size)
    }

    @Test fun completedPairingResumesTheUsersReadOnlyOnce() {
        val endpoint = checkNotNull(DormEndpoint.parse("relay.example.org", "9443", "8.8.8.8"))
        val network = DormNetwork.Automatic(endpoint, checkNotNull(profile))
        var pending by mutableStateOf(true)
        ui.setContent {
            KbTheme {
                val panel = rememberDormPanel(
                    student, profile, false, CampusSession.Status.Idle, visible = true,
                    onVerifyStudent = {}, transport = fake, network = network, retryAfterPairing = pending,
                    consumeRetry = { pending = false },
                )
                DormElectricityCard(panel) {}
            }
        }
        await("刷新电费")
        assertEquals(false, pending)
        assertEquals(1, calls.get())
        ui.onNodeWithText("36.50 元").assertIsDisplayed()
    }

    @Test fun returnAfterExternalSchoolRenewalRetriesOnceWithoutAWebView() {
        reply = "anonymous"
        render()
        ui.onNodeWithText("查询余额").performClick()
        await("宿舍登录已失效")
        ui.runOnIdle { foreground = false }
        ui.waitForIdle()
        reply = "ok"
        ui.runOnIdle { foreground = true }
        await("刷新电费")
        assertEquals(4, calls.get())
        ui.onNodeWithText("学校统一身份认证").assertDoesNotExist()
        ui.onNodeWithText("36.50 元").assertIsDisplayed()
    }

    @Test fun anonymousResponseOffersVisibleSchoolPageNoAutomaticPopupAndCancelIsLocal() {
        reply = "anonymous"
        render()
        ui.onNodeWithText("查询余额").performClick()
        await("宿舍登录已失效")
        ui.onNodeWithText("学校统一身份认证").assertDoesNotExist()
        assertEquals(3, calls.get())
        ui.onNodeWithText("学校认证").performClick()
        ui.onNodeWithText("学校统一身份认证").assertIsDisplayed()
        val page = authenticationPage()
        assertEquals(UsstPortal.Service.DORM.entry, shadowOf(page).lastLoadedUrl)
        ui.onNodeWithText("取消").performClick()
        ui.onNodeWithText("学校认证").assertIsDisplayed()
        assertEquals(3, calls.get())
        assertEquals(0, signIns)
    }

    @Test fun schoolCallbackHidesDormHtmlAndChecksTheApiBeforeDisplayingReadings() {
        reply = "anonymous"
        render()
        ui.onNodeWithText("查询余额").performClick()
        await("宿舍登录已失效")
        ui.onNodeWithText("学校认证").performClick()
        ui.onNodeWithText("学校统一身份认证").assertIsDisplayed()
        val page = authenticationPage()
        val entry = UsstPortal.Service.DORM.entry
        val login = "https://ids6.usst.edu.cn/authserver/login"
        ui.runOnIdle {
            page.webViewClient.onPageStarted(page, entry, null)
            assertEquals(android.view.View.INVISIBLE, page.visibility)
            page.loadUrl(login)
            page.webViewClient.onPageFinished(page, login)
            assertEquals(android.view.View.VISIBLE, page.visibility)
        }
        assertEquals(3, calls.get())
        reply = "ok"
        ui.runOnIdle {
            page.loadUrl(entry)
            page.webViewClient.onPageFinished(page, entry)
            page.webViewClient.onPageFinished(page, entry)
        }
        await("刷新电费")
        ui.onNodeWithText("36.50 元").assertIsDisplayed()
        ui.onNodeWithText("学校统一身份认证").assertDoesNotExist()
        assertEquals(4, calls.get())
    }

    @Test fun wrongStudentNeverAppearsAndPreviousValuesAreHidden() {
        render()
        ui.onNodeWithText("查询余额").performClick()
        await("更新于 ")
        reply = "wrong"
        ui.onNodeWithText("刷新电费").performClick()
        await("账号不一致")
        ui.onNodeWithText("765.43 元").assertDoesNotExist()
        ui.onNodeWithText("36.50 元").assertDoesNotExist()
        capture("dorm-mismatch")
    }

    @Test fun isolatedCasGoesDirectAndConsumesDormCallbackWithoutLoadingItInWebView() {
        reply = "anonymous"
        val endpoint = checkNotNull(DormEndpoint.parse("relay.example.org", "9443", "8.8.8.8"))
        render(network = DormNetwork.Automatic(endpoint, checkNotNull(profile)))
        await("宿舍登录已失效")
        assertEquals(3, calls.get())
        ui.onNodeWithText("学校认证").performClick()
        ui.onNodeWithText("学校统一身份认证").assertIsDisplayed()
        ui.onNodeWithText("我已登录").assertDoesNotExist()
        val page = authenticationPage()
        assertEquals(UsstPortal.DORM_LOGIN, shadowOf(page).lastLoadedUrl)
        val destination = object : WebResourceRequest {
            override fun getUrl(): Uri = Uri.parse("https://ssgl.usst.edu.cn/default.aspx?ticket=example")
            override fun isForMainFrame() = true
            override fun isRedirect() = true
            override fun hasGesture() = false
            override fun getMethod() = "GET"
            override fun getRequestHeaders() = emptyMap<String, String>()
        }
        reply = "ok"
        ui.runOnIdle {
            assertEquals(true, page.webViewClient.shouldOverrideUrlLoading(page, destination))
            assertEquals(true, page.webViewClient.shouldOverrideUrlLoading(page, destination))
            assertEquals(UsstPortal.DORM_LOGIN, shadowOf(page).lastLoadedUrl)
        }
        await("刷新电费")
        ui.onNodeWithText("36.50 元").assertIsDisplayed()
        assertEquals(5, calls.get())
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h568dp-night-xhdpi")
    fun largeFontPartialZeroVersusMissingAndEmptyResponse() {
        reply = "empty"
        render(font = 1.4f, dark = true)
        ui.onNodeWithText("查询余额").performClick()
        await("暂未返回读数")
        ui.onNodeWithText("0.00 元").assertDoesNotExist()
        reply = "partial"
        ui.onNodeWithText("重试").performClick()
        await("更新于 ")
        ui.onNodeWithText("暂无余额读数").assertIsDisplayed()
        ui.onNodeWithText("剩余 0 度").assertIsDisplayed()
        ui.onNodeWithText("0.00 元").assertIsDisplayed()
        ui.onNodeWithText("暂无电量读数").performScrollTo().assertIsDisplayed()
        capture("dorm-large-dark")
    }
}
