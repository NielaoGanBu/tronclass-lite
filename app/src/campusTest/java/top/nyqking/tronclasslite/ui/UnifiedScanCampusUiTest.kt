package top.nyqking.tronclasslite.ui

import android.Manifest
import android.app.Activity
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.drawToBitmap
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import top.nyqking.kb.ui.ProvideZhuliWallet
import top.nyqking.kb.ui.ScheduleHost
import top.nyqking.tronclasslite.data.*
import top.nyqking.wallet.*

/** Fake camera, school and wallet. No live API, credentials, device or payment. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w400dp-h860dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UnifiedScanCampusUiTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private lateinit var app: AppState
    private var front by mutableStateOf(true)
    private var bindings = 0
    private var releases = 0
    private var answers = 0
    private var refreshes = 0
    private var failSign = false
    private var cameraFailure = false
    private var left: DockPage? = null
    private lateinit var frames: ScanFrames
    private lateinit var deliver: (Any, String?) -> Unit
    private val water = FakeWater()
    private val display = "  http://zhuli.whxinna.com/#0000042"
    private lateinit var zoom: ScanZoom
    private val camera: QrPreview = { gate, _, scale, callback, fail ->
        DisposableEffect(gate) {
            bindings++
            zoom = scale
            scale.sync(1f, .5f, 4f)
            scale.applyRatio = { scale.sync(it, .5f, 4f) }
            onDispose { scale.applyRatio = null; releases++ }
        }
        SideEffect { frames = gate; deliver = callback }
        if (cameraFailure) LaunchedEffect(Unit) { fail("相机不可用") }
        Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF253B50), Color(0xFF516777)))))
    }

    @Before fun setup() {
        shadowOf(ui.activity.application).grantPermissions(Manifest.permission.CAMERA)
        app = AppState(Store(ui.activity.applicationContext)).apply {
            booting = false
            user = UserInfo(55, "演示同学")
            rollcalls = listOf(RollcallItem(17, 8, "工程光学", "课堂签到", RollcallKind.QR, status = "in_progress"))
            hasLoadedRollcalls = true
        }
    }

    @After fun dispose() { ui.runOnIdle { app.dispose() } }

    private fun home() {
        ui.setContent {
            CompositionLocalProvider(LocalQrPreview provides camera) { ClassroomContent(app, foreground = front) }
        }
        ui.waitForIdle()
    }

    private fun scanPage() {
        app.openScan(ScanTarget.Unified)
        ui.setContent {
            val scope = rememberCoroutineScope()
            val actions = remember {
                ScanActions(scope, { 1L }, { qr ->
                    answers++
                    assertEquals(17L, qr.rollcallId)
                    assertEquals("fixture", qr.data!!.asString)
                    if (failSign) throw java.io.IOException("private")
                    AnswerOutcome(true, "扫码签到成功")
                }, { refreshes++ })
            }
            CompositionLocalProvider(LocalQrPreview provides camera) {
                TronClassLiteTheme(themeMode = app.themeMode, courseTones = app.courseTones) {
                    ProvideZhuliWallet(water) {
                        ScheduleHost(
                            enabled = false, relayDigest = "", relayHost = "", relayIp = "", classroomProfile = null,
                            offlineRestore = false, showingHome = false, allowSharePreview = false,
                            showingWeek = false, showingCampus = false, dark = false, themeMode = app.themeMode,
                            onTheme = {}, requestedShare = null, onConsumeShare = {}, appVersion = "3.0.4",
                            onShowToast = {}, onLogout = {}, onNavigateWeek = {}, resumeCount = 0, foreground = front,
                            classroomSummary = {}, classroomCourse = { null },
                        ) {
                            if (app.currentRoute is Route.ScanPage) UnifiedScanPage(
                                app, front, onLeave = { left = it; app.pop() }, actions = actions,
                            ) { leave ->
                                LiquidGlassDock(DockItem.Scan, 0, 0, { if (it is DockPage) leave(it) },
                                    Modifier.align(Alignment.BottomCenter), 2f, DockPage.dock(true))
                            }
                        }
                    }
                }
            }
        }
        ui.waitForIdle()
    }

    private fun tab(text: String) = ui.onNode(hasText(text) and
        SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
    private fun click(label: String) = ui.onNodeWithText(label).performScrollTo().performClick()
    private fun doubleClick(label: String) {
        val node = ui.onNodeWithText(label).performScrollTo().assertIsEnabled().fetchSemanticsNode()
        val action = checkNotNull(node.config[SemanticsActions.OnClick].action)
        ui.runOnIdle { action(); action() }
        ui.waitForIdle()
    }
    private fun back() { ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }
    private fun capture(name: String) {
        ui.waitForIdle()
        val bitmap = ui.runOnIdle { ui.activity.window.decorView.drawToBitmap() }
        val file = File(System.getProperty("campus.artifacts"), "scan-" + name + ".png")
        file.parentFile?.mkdirs()
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
    private fun emit(raw: String?) {
        ui.runOnIdle {
            val ticket = checkNotNull(frames.capture())
            deliver(ticket, raw)
            if (raw != null) deliver(ticket, raw)
        }
        ui.waitForIdle()
    }

    @Test fun pagerAndDockDragSkipCameraAndExplicitTapOwnsOneRoute() {
        home()
        val positions = listOf("今天", "课表", "扫码", "学习", "校园").map {
            tab(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center
        }
        assertEquals(positions, positions.sortedBy { it.x })
        tab("课表").performClick()
        ui.onRoot().performTouchInput { swipeLeft() }
        tab("学习").assertIsSelected()
        tab("课程").performClick()
        ui.onRoot().performTouchInput { swipeRight() }
        tab("课表").assertIsSelected()
        assertEquals(LiteTab.Schedule, app.tab)
        ui.onRoot().performTouchInput { swipe(positions[1], positions[2], 280) }
        ui.waitForIdle()
        assertEquals(LiteTab.Courses, app.tab)
        tab("学习").assertIsSelected()
        assertEquals(0, bindings)
        tab("扫码").performTouchInput { click() }
        tab("扫码").assertIsSelected()
        assertEquals(1, bindings)
        tab("扫码").performClick()
        assertEquals(2, app.backStack.size)
        assertEquals(1, bindings)
        capture("camera")
        ui.onRoot().performTouchInput { swipeRight() }
        tab("课表").assertIsSelected()
        assertEquals(1, releases)
        tab("今天").performClick()
        tab("今天").assertIsSelected()
        assertEquals(LiteTab.Today, app.tab)
        tab("扫码").performClick()
        tab("扫码").assertIsSelected()
        ui.onRoot().performTouchInput { swipeLeft() }
        ui.waitForIdle()
        assertEquals(Route.Home, app.currentRoute)
        assertEquals(LiteTab.Courses, app.tab)
        tab("学习").assertIsSelected()
        tab("课程").assertIsSelected()
        tab("校园").performClick()
        tab("扫码").performClick()
        back()
        tab("校园").assertIsSelected()
        assertEquals(3, releases)
        assertEquals(Route.Home, app.currentRoute)
        assertNull(shadowOf(ui.activity).nextStartedActivity)
    }

    @Test fun pinchDoesNotNavigateEvenWhenOneFingerContinuesDragging() {
        home()
        tab("扫码").performClick()
        val old = ui.runOnIdle { checkNotNull(frames.capture()) }
        ui.onRoot().performTouchInput {
            down(0, Offset(350f, 550f))
            down(1, Offset(450f, 550f))
            moveTo(0, Offset(170f, 550f))
            moveTo(1, Offset(630f, 550f))
        }
        ui.runOnIdle {
            assertNull(frames.capture())
            assertEquals(4f, zoom.ratio, .01f)
        }
        ui.onRoot().performTouchInput {
            up(1)
            moveTo(0, Offset(680f, 550f))
            up(0)
        }
        tab("扫码").assertIsSelected()
        ui.runOnIdle {
            assertNotNull(frames.capture())
            assertNotSame(old, frames.capture())
        }
        capture("zoom")
        ui.onNodeWithText("点按还原", substring = true).performClick()
        ui.runOnIdle { assertEquals(1f, zoom.ratio, .01f) }
        ui.onNodeWithText("双指缩放", substring = true).performClick()
        ui.runOnIdle { assertEquals(2f, zoom.ratio, .01f) }
        ui.onRoot().performTouchInput {
            down(0, Offset(150f, 550f))
            down(1, Offset(650f, 550f))
            moveTo(0, Offset(370f, 550f))
            moveTo(1, Offset(430f, 550f))
            up(0)
            up(1)
        }
        ui.runOnIdle { assertEquals(1f, zoom.ratio, .01f) }
        assertEquals(1, bindings)
        ui.onRoot().performTouchInput { swipeRight() }
        tab("课表").assertIsSelected()
        assertEquals(1, releases)
    }

    @Test fun foregroundAndTouchInvalidateStaleFramesAndEveryExitReleases() {
        home()
        tab("扫码").performClick()
        val stale = ui.runOnIdle { checkNotNull(frames.capture()) }
        ui.onRoot().performTouchInput { down(Offset(400f, 550f)); moveBy(Offset(20f, 0f)) }
        ui.runOnIdle {
            assertNull(frames.capture())
            deliver(stale, "https://example.org/fake")
        }
        ui.onRoot().performTouchInput { up() }
        ui.runOnIdle { front = false }
        ui.waitForIdle()
        assertEquals(1, releases)
        ui.runOnIdle { front = true }
        ui.runOnIdle { deliver(stale, "https://example.org/fake") }
        assertNull(shadowOf(ui.activity).nextStartedActivity)
        tab("扫码").assertIsSelected()
        tab("学习").performClick()
        tab("学习").assertIsSelected()
        assertEquals(2, releases)
    }

    @Test fun cameraPermissionHasRetryAndSettingsWithoutBinding() {
        shadowOf(ui.activity.application).denyPermissions(Manifest.permission.CAMERA)
        home()
        tab("扫码").performClick()
        ui.onNodeWithText("前往设置").assertIsDisplayed()
        ui.onNodeWithText("允许使用相机").assertIsDisplayed()
        assertEquals(0, bindings)
        capture("permission")
        back()
        tab("今天").assertIsSelected()
    }

    @Test fun cameraFailureCanRetryWithoutRestacking() {
        cameraFailure = true
        home()
        tab("扫码").performClick()
        ui.onNodeWithText("相机不可用").assertIsDisplayed()
        cameraFailure = false
        ui.onNodeWithText("重试").performClick()
        ui.onNodeWithContentDescription("打开手电筒").assertExists()
        assertEquals(2, bindings)
        assertEquals(1, releases)
        back()
        assertEquals(2, releases)
    }

    @Test fun permissionChangeWhilePausedInvalidatesTheCameraAndRebindsOnResume() {
        home()
        tab("扫码").performClick()
        ui.waitForIdle()
        val scenario = ui.activityRule.scenario
        scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        shadowOf(ui.activity.application).denyPermissions(Manifest.permission.CAMERA)
        scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        ui.onNodeWithText("前往设置").assertIsDisplayed()
        assertEquals(1, releases)
        scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        shadowOf(ui.activity.application).grantPermissions(Manifest.permission.CAMERA)
        scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        ui.onNodeWithContentDescription("打开手电筒").assertExists()
        assertEquals(2, bindings)
    }

    @Test fun oldAttendanceEntryStillChecksTargetAndRequiresConfirmation() {
        home()
        ui.runOnIdle { app.openRollcall(); app.openScan(ScanTarget.RollcallQr(17, "工程光学")) }
        emit("""{"rollcallId":42}""")
        ui.onNodeWithText("该二维码属于其他点名", substring = true).assertIsDisplayed()
        emit("""{"rollcallId":17}""")
        ui.onNodeWithText("确认并提交签到").assertIsDisplayed()
        ui.onNodeWithText("重新扫描").performClick()
        back()
        assertEquals(Route.RollcallPage, app.currentRoute)
        assertEquals(0, answers)
    }

    @Test fun automaticAttendanceNeverLeavesScannerAndReentryDoesNotResubmit() {
        scanPage()
        val raw = """{"rollcallId":17,"data":"fixture"}"""
        emit(raw)
        ui.onNodeWithText("扫码签到成功").assertIsDisplayed()
        ui.onNodeWithText("工程光学").assertIsDisplayed()
        tab("扫码").assertIsSelected()
        capture("attendance")
        assertEquals(1, answers)
        assertEquals(1, refreshes)
        assertEquals(1, releases)
        click("继续扫码")
        emit(raw)
        ui.onNodeWithText("扫码签到成功").assertDoesNotExist()
        repeat(3) { emit(null) }
        emit(raw)
        ui.onNodeWithText("本次点名已签到").assertIsDisplayed()
        assertEquals(1, answers)
        assertEquals(LiteTab.Today, app.tab)
    }

    @Test fun signFailureAndLoggedOutDeviceNeverFallThroughToBrowser() {
        failSign = true
        water.login.value = WalletLogin.SignedOut
        scanPage()
        emit("https://lms.example/j?p=4~17!3~fixture")
        ui.onNodeWithText("未能确认签到结果", substring = true).assertIsDisplayed()
        ui.onNodeWithText("private", substring = true).assertDoesNotExist()
        click("继续扫码")
        emit(display)
        ui.onNodeWithText("请先在校园页登录住理生活", substring = true).assertIsDisplayed()
        capture("login")
        click("去校园页登录")
        assertEquals(DockPage.Campus, left)
        assertNull(shadowOf(ui.activity).nextStartedActivity)
        assertEquals(0, water.looks)
        assertEquals(0, water.starts)
    }

    @Test fun browserOpensOnceAndUnsupportedSchemesAreCopiedExactly() {
        scanPage()
        val link = "https://example.org/path?q=hello#part"
        emit(link)
        val intent = shadowOf(ui.activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(link, intent.dataString)
        assertTrue(intent.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertNull(shadowOf(ui.activity).nextStartedActivity)
        click("继续扫码")
        emit(link)
        assertNull(shadowOf(ui.activity).nextStartedActivity)
        val text = "  intent://example.org/路径 \n第二行  "
        emit(text)
        ui.onNodeWithText(text).assertIsDisplayed()
        capture("plain")
        click("复制内容")
        ui.onNodeWithText("已复制").assertIsDisplayed()
        val clipboard = ui.activity.getSystemService(ClipboardManager::class.java)!!
        assertEquals(text, clipboard.primaryClip!!.getItemAt(0).text.toString())
        assertNull(shadowOf(ui.activity).nextStartedActivity)
    }

    @Test fun samePageBathRequiresExplicitStartAndReconcilesBeforeNewScan() {
        scanPage()
        emit(display)
        ui.onNodeWithText("设备编号  0000042").assertIsDisplayed()
        ui.onNodeWithText("¥0.06 / 升").assertIsDisplayed()
        ui.onNodeWithText("住理余额扣费  ·  可用 ¥6.25").assertIsDisplayed()
        assertEquals(1, water.looks)
        assertEquals(0, water.starts)
        capture("quote")
        doubleClick("确认开水")
        ui.onNodeWithText("正在用水").assertIsDisplayed()
        assertEquals(1, water.starts)
        assertEquals(0, water.stops)
        capture("active")
        back()
        ui.onNodeWithText("用水订单待核对").assertIsDisplayed()
        ui.onNodeWithText("继续核对").performClick()
        doubleClick("结束用水")
        ui.onNodeWithText("停水结果待核对").assertIsDisplayed()
        ui.onNodeWithText("确认开水").assertDoesNotExist()
        ui.onNodeWithText("继续扫码").assertDoesNotExist()
        capture("pending")
        click("核对用水订单")
        ui.onNodeWithText("实际结算  ¥1.27").assertIsDisplayed()
        capture("settled")
        click("继续扫码")
        tab("扫码").assertIsSelected()
        assertEquals(1, water.starts)
        assertEquals(1, water.stops)
        assertEquals(1, water.manualChecks)
        assertEquals(LiteTab.Today, app.tab)
        assertNull(shadowOf(ui.activity).nextStartedActivity)
    }

    @Test fun quoteExpiresOnPauseAndNoActionNeverShowsABillingWarning() {
        scanPage()
        emit(display)
        ui.onNodeWithText("确认开水").assertIsDisplayed()
        ui.runOnIdle { front = false }
        ui.waitForIdle()
        ui.runOnIdle { front = true }
        ui.onNodeWithText("确认开水").assertDoesNotExist()
        assertEquals(1, water.looks)
        click("重新核对设备")
        ui.onNodeWithText("确认开水").assertExists()
        back()
        assertEquals(Route.Home, app.currentRoute)
        ui.onNodeWithText("用水订单待核对").assertDoesNotExist()
        assertEquals(0, water.starts)
        assertEquals(0, water.stops)
    }

    @Test fun existingUnknownOrderAndLoginChangeCannotStartAnotherDevice() {
        water.state.value = BathState(use = BathUse("0000011", BathStage.START_UNKNOWN), problem = BathProblem.NETWORK)
        scanPage()
        emit(display)
        ui.onNodeWithText("开水结果待核对").assertIsDisplayed()
        ui.onNodeWithText("确认开水").assertDoesNotExist()
        assertEquals(0, water.looks)
        ui.runOnIdle { water.login.value = WalletLogin.SignedOut }
        ui.onNodeWithText("请先在校园页登录住理生活", substring = true).assertIsDisplayed()
        assertEquals(0, water.starts)
        assertEquals(0, water.stops)
    }

    private class FakeWater : WalletAccess, BathWaterAccess, BathControl {
        private val owner = WalletId("test", "demo", "wallet", "merchant")
        override val profile = "synthetic"
        override val login = MutableStateFlow<WalletLogin>(WalletLogin.Connected(owner, ProjectItem("demo", "示例校区")))
        override val state = MutableStateFlow(BathState())
        var looks = 0
        var starts = 0
        var stops = 0
        var manualChecks = 0
        override fun waterFor(login: WalletLogin.Connected): BathControl = this
        override suspend fun signIn(activity: Activity) = error("no authentication")
        override suspend fun verifyPhone(activity: Activity) = error("no authentication")
        override suspend fun bindProject(projectId: String) = error("no binding")
        override suspend fun disconnect() = error("no authentication")
        override suspend fun balance(owner: WalletId) = error("no payment")
        override suspend fun create(purchase: Purchase) = error("no payment")
        override suspend fun receipt(order: Order) = error("no payment")
        override fun savedBathId(owner: WalletId): String? = null
        override fun saveBathDevice(owner: WalletId, device: BathDevice?) = error("no write")
        override suspend fun findBathDevice(owner: WalletId, reference: BathReference) = error("no lookup")
        override suspend fun inspect(reference: BathReference) {
            assertEquals("0000042", reference.value)
            looks++
            state.value = BathState(preview = BathPreview(BathDevice(reference.value, "淋浴 42", "示例浴室", "正常"),
                BathTerms(6, "升", 300, 200, 625)))
        }
        override suspend fun start(preview: BathPreview, foreground: () -> Boolean) {
            assertTrue(foreground())
            assertSame(state.value.preview, preview)
            starts++
            state.value = BathState(use = BathUse(preview.device.id, BathStage.ACTIVE, 15, true))
        }
        override suspend fun end(use: BathUse, foreground: () -> Boolean) {
            assertTrue(foreground())
            assertSame(state.value.use, use)
            assertTrue(use.canEnd)
            stops++
            state.value = BathState(use = BathUse(use.deviceId, BathStage.END_UNKNOWN))
        }
        override suspend fun checkOrder(manual: Boolean) {
            if (manual) {
                manualChecks++
                state.value = BathState(use = BathUse("0000042", BathStage.FINISHED, 127, true))
            }
        }
        override suspend fun confirmReceipt(use: BathUse) = error("no receipt")
        override fun leave(dismissReceipt: Boolean) {
            state.value = BathState(use = state.value.use?.takeUnless { dismissReceipt && it.terminal })
        }
    }
}
