package top.nyqking.kb.ui

import android.app.Activity
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.drawToBitmap
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import top.nyqking.wallet.*

/** Only a synthetic camera callback and a local service. No camera, real account, valve or money. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w400dp-h860dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BathCampusUiTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val id = "0000042"
    private val owner = WalletId("sample", "demo", "wallet", "merchant")
    private val connected = WalletLogin.Connected(owner, ProjectItem("demo", "示例校区"))
    private var front by mutableStateOf(true)
    private var visible by mutableStateOf(true)
    private var resume by mutableIntStateOf(0)
    private var scanned: String? = "  http://zhuli.whxinna.com/#$id"
    private var block: BathProblem? = null
    private var failure: BathState? = null
    private var starts = 0
    private var stops = 0
    private var looks = 0
    private var noticesHeld = false
    private var reads = 0
    private var saved: String? = null
    private var onCheck: BathUse? = null
    private var handoff: BathScanHandoff? = null
    private var nextStart = BathUse(id, BathStage.ACTIVE, 15, true)
    private val service = object : WalletAccess, BathWaterAccess, BathControl {
        override val profile = "synthetic"
        override val login = MutableStateFlow<WalletLogin>(connected)
        override val state = MutableStateFlow(BathState())
        override fun waterFor(login: WalletLogin.Connected): BathControl = this
        override suspend fun signIn(activity: Activity) = error("no authorisation")
        override suspend fun verifyPhone(activity: Activity) = error("no authorisation")
        override suspend fun bindProject(projectId: String) = error("no project change")
        override suspend fun disconnect() { login.value = WalletLogin.SignedOut }
        override suspend fun balance(owner: WalletId) = Balance(owner, 625L)
        override suspend fun create(purchase: Purchase) = error("no recharge")
        override suspend fun receipt(order: Order) = error("no cashier")
        override fun savedBathId(owner: WalletId) = saved
        override fun saveBathDevice(owner: WalletId, device: BathDevice?) { saved = device?.id }
        override suspend fun findBathDevice(owner: WalletId, reference: BathReference) = error("use authenticated quote")
        override suspend fun inspect(reference: BathReference) {
            assertEquals(id, reference.value)
            looks++
            failure?.let { state.value = it; return }
            state.value = BathState(preview = BathPreview(BathDevice(id, "模拟淋浴", "", "正常"),
                if (block == null) BathTerms(6, "升", 300, 200, 625) else null, block))
        }
        override suspend fun checkOrder(manual: Boolean) {
            reads++
            if (manual) onCheck?.let { state.value = BathState(use = it) }
        }
        override suspend fun start(preview: BathPreview, foreground: () -> Boolean) {
            assertTrue(foreground())
            assertSame(state.value.preview, preview)
            starts++
            state.value = BathState(use = nextStart)
        }
        override suspend fun end(use: BathUse, foreground: () -> Boolean) {
            assertTrue(foreground())
            assertTrue(use.canEnd)
            stops++
            state.value = BathState(use = BathUse(id, BathStage.END_UNKNOWN))
        }
        override suspend fun confirmReceipt(use: BathUse) {
            assertEquals(BathStage.REVIEW_RECEIPT, use.stage)
            state.value = BathState(use = BathUse(id, BathStage.FINISHED, use.feeFen, true))
        }
        override fun leave(dismissReceipt: Boolean) {
            state.value = BathState(use = state.value.use?.takeUnless { dismissReceipt && it.terminal })
        }
    }

    private fun render(scale: Float = 1f, dark: Boolean = false) {
        ui.setContent {
            val fakeCamera: BathScanner = { accept, close ->
                LaunchedEffect(Unit) {
                    val payload = scanned
                    if (payload == null) close() else {
                        accept(payload)
                        accept(payload)
                        close()
                    }
                }
            }
            CompositionLocalProvider(LocalDensity provides Density(2f, scale), LocalBathScanner provides fakeCamera) {
                KbTheme(darkTheme = dark) {
                    ProvideZhuliWallet(service) {
                        val bridge = LocalBathHandoff.current
                        val held = campusNoticesHeld()
                        SideEffect { handoff = bridge; noticesHeld = held }
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                            .background(LocalKbColors.current.bg).padding(16.dp)) {
                            ZhuliWalletCard(service.profile, false, false, visible, resume, {}, {}, foreground = front)
                        }
                    }
                }
            }
        }
        await("6.25 元")
    }

    private fun await(label: String) {
        ui.waitUntil(6_000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
    }

    private fun click(label: String) {
        await(label)
        ui.onNodeWithText(label).performScrollTo().assertIsEnabled().performClick()
        ui.waitForIdle()
    }

    private fun capture(name: String) {
        ui.waitForIdle()
        val bitmap = ui.runOnIdle { checkNotNull(ShadowDialog.getLatestDialog().window).decorView.drawToBitmap() }
        val file = java.io.File(System.getProperty("campus.artifacts"), "water-synthetic-$name.png")
        file.parentFile?.mkdirs()
        file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    private fun walletShot(name: String) {
        ui.waitForIdle()
        val bitmap = ui.runOnIdle { ui.activity.window.decorView.drawToBitmap() }
        val file = java.io.File(System.getProperty("campus.artifacts"), "water-wallet-$name.png")
        file.parentFile?.mkdirs()
        file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h600dp-night-xhdpi")
    fun compactDarkWalletKeepsBothActionsAvailableAtLargeScale() {
        render(scale = 1.4f, dark = true)
        ui.onNodeWithText("扫码洗浴").assertIsDisplayed().assertIsEnabled()
        ui.onNodeWithText("充值").assertIsDisplayed().assertIsEnabled()
        walletShot("dark")
    }

    @Test fun licensesPreserveBothCopyrightsAndFullTextsWithoutRepositoryNames() {
        ui.setContent { KbTheme(darkTheme = false) { ScheduleAboutSheet("3.0.3") {} } }
        ui.onNodeWithText("开源许可与署名").performScrollTo().assertIsDisplayed()
        capture("licenses")
        for (name in listOf("course-schedule", "whxinna-kmp")) {
            val original = ui.activity.assets.open("$name-LICENSE.txt").bufferedReader().use { it.readText() }
            ui.onNodeWithText(original).assertExists()
            ui.onNodeWithText(name, substring = true).assertDoesNotExist()
        }
    }

    @Test fun cancellationReentryAndPassiveErrorsStayQuietUntilAnOrderExists() {
        scanned = null
        render()
        click("扫码洗浴")
        await("水控洗浴")
        assertTrue(noticesHeld)
        ui.runOnIdle {
            (ShadowDialog.getLatestDialog() as androidx.activity.ComponentDialog).onBackPressedDispatcher.onBackPressed()
        }
        ui.waitForIdle()
        ui.runOnIdle { front = false; visible = false }
        ui.waitForIdle()
        ui.runOnIdle { front = true; visible = true; resume++ }
        await("6.25 元")
        ui.runOnIdle { service.state.value = BathState(problem = BathProblem.NETWORK) }
        ui.onNodeWithText("用水状态", substring = true).assertDoesNotExist()
        ui.onNodeWithText("仍在计费", substring = true).assertDoesNotExist()
        ui.onNodeWithText("扫码洗浴").assertIsEnabled()
        assertFalse(noticesHeld)
        walletShot("light")
        ui.runOnIdle { service.state.value = BathState(use = BathUse(id, BathStage.END_UNKNOWN), problem = BathProblem.NETWORK) }
        ui.onNodeWithText("可能仍在计费", substring = true).assertIsDisplayed()
        ui.onNodeWithText("充值").assertIsNotEnabled()
        assertTrue(noticesHeld)
        assertEquals(0, looks)
        assertEquals(0, starts)
        assertEquals(0, stops)
    }

    @Test fun scanReviewSingleExplicitStartEndAndCheckSettlement() {
        render()
        click("扫码洗浴")
        await("确认洗浴设备")
        ui.onNodeWithText("设备编号  $id").assertIsDisplayed()
        ui.onNodeWithText("¥0.06 / 升").assertIsDisplayed()
        ui.onNodeWithText("住理余额扣费  ·  可用 ¥6.25").assertIsDisplayed()
        ui.onNodeWithText("预扣 ¥3.00  ·  最低余额 ¥2.00").assertIsDisplayed()
        assertEquals(1, looks)
        assertEquals(0, starts)
        assertNull(saved)
        capture("confirm")
        click("确认开水")
        await("正在用水")
        ui.onNodeWithText("账单暂计  ¥0.15").assertIsDisplayed()
        assertEquals(1, starts)
        assertEquals(0, stops)
        capture("active")
        click("结束用水")
        await("停水结果待核对")
        ui.onNodeWithText("确认开水").assertDoesNotExist()
        ui.onNodeWithText("结束用水").assertDoesNotExist()
        ui.onNodeWithText("用水已结算").assertDoesNotExist()
        capture("pending")
        onCheck = BathUse(id, BathStage.FINISHED, 127, true)
        click("核对用水订单")
        await("用水已结算")
        ui.onNodeWithText("实际结算  ¥1.27").assertIsDisplayed()
        capture("settled")
        click("完成")
        assertEquals(1, starts)
        assertEquals(1, stops)
        assertNull(saved)
    }

    /** The page must say which request failed and what the service answered, not only "check your network". */
    @Test fun failedCheckNamesTheReasonAndTheRequestThatFailed() {
        failure = BathState(problem = BathProblem.REJECTED, fault = BathFault("RULE-REFUSED", "该设备未配置计费规则"))
        render()
        click("扫码洗浴")
        await("住理未接受请求")
        ui.onNodeWithText("住理回复：该设备未配置计费规则").assertIsDisplayed()
        ui.onNodeWithText("检查网络", substring = true).assertDoesNotExist()
        ui.onNodeWithText("确认开水").assertDoesNotExist()
        capture("refused")
        click("诊断码 RULE-REFUSED")
        ui.onNodeWithText("已复制").assertExists()
        val clip = ui.activity.getSystemService(android.content.ClipboardManager::class.java)!!.primaryClip!!
        assertEquals("洗浴诊断码 RULE-REFUSED\n该设备未配置计费规则", clip.getItemAt(0).text.toString())
        failure = null
        click("重新核对设备")
        await("确认开水")
        assertEquals(0, starts)
    }

    @Test fun refusedStopSaysWaterIsStillRunningAndKeepsTheStopButton() {
        service.state.value = BathState(use = nextStart, problem = BathProblem.REJECTED, fault = BathFault("STOP-REFUSED"))
        render()
        click("核对用水")
        await("停水未成功")
        ui.onNodeWithText("仍在用水和计费", substring = true).assertIsDisplayed()
        ui.onNodeWithText("未下单", substring = true).assertDoesNotExist()
        ui.onNodeWithText("结束用水").assertIsDisplayed().assertIsEnabled()
        capture("stop-refused")
        // The same refusal on a plain status check proves nothing about the valve.
        ui.runOnIdle { service.state.value = BathState(use = nextStart, problem = BathProblem.REJECTED, fault = BathFault("ORDERS-REFUSED")) }
        await("用水状态待核对")
        ui.onNodeWithText("未下单", substring = true).assertDoesNotExist()
    }

    @Test fun returningToWalletAndResumingOnlyReadsExistingOrder() {
        service.state.value = BathState(use = nextStart)
        render()
        click("查看并结束")
        await("结束用水")
        click("返回钱包")
        ui.runOnIdle { front = false }
        ui.waitForIdle()
        ui.runOnIdle { front = true; resume++ }
        ui.waitForIdle()
        ui.runOnIdle { visible = false }
        ui.waitForIdle()
        ui.runOnIdle { visible = true }
        click("查看并结束")
        await("结束用水")
        assertTrue(reads >= 2)
        assertEquals(0, starts)
        assertEquals(0, stops)
        assertEquals(0, looks)
    }

    @Test fun ambiguousCreationOffersOnlyReconciliationEvenAfterResume() {
        nextStart = BathUse(id, BathStage.START_UNKNOWN)
        render()
        click("扫码洗浴")
        click("确认开水")
        await("开水结果待核对")
        ui.runOnIdle { front = false }
        ui.waitForIdle()
        ui.runOnIdle { front = true; resume++ }
        click("核对用水订单")
        ui.onNodeWithText("确认开水").assertDoesNotExist()
        ui.onNodeWithText("结束用水").assertDoesNotExist()
        assertEquals(1, starts)
        assertEquals(0, stops)
    }

    @Test fun pauseInvalidatesPreviewAndOtherLoginDropsSheet() {
        render()
        click("扫码洗浴")
        await("确认开水")
        ui.runOnIdle { front = false }
        ui.waitForIdle()
        ui.runOnIdle { front = true; resume++ }
        ui.waitForIdle()
        ui.onNodeWithText("确认开水").assertDoesNotExist()
        click("重新核对设备")
        await("确认开水")
        ui.runOnIdle { service.login.value = WalletLogin.SignedOut }
        ui.waitForIdle()
        ui.onNodeWithText("确认开水").assertDoesNotExist()
        assertEquals(0, starts)
        assertEquals(0, stops)
    }

    @Test fun receiptCandidateIsNotTreatedAsSettlementUntilPersonallyVerified() {
        service.state.value = BathState(use = BathUse(id, BathStage.REVIEW_RECEIPT, 77, true, "2026-01-01 10:30:00"))
        render()
        click("核对用水")
        await("核对同设备账单")
        ui.onNodeWithText("确认开水").assertDoesNotExist()
        ui.onNodeWithText("用水已结算").assertDoesNotExist()
        click("我已在住理核实这笔账单")
        await("实际结算  ¥0.77")
        assertEquals(0, starts)
        assertEquals(0, stops)
    }

    @Test fun invalidOrOtherCodeNeverReachesServiceAndManualNumberStillWorks() {
        scanned = "https://kb.nyqking.top/s/#fake123"
        render(1.25f)
        click("扫码洗浴")
        await("设备编号或 MAC")
        assertEquals(0, looks)
        ui.onNode(hasSetTextAction()).performTextInput(id)
        click("查询设备")
        await("确认开水")
        assertEquals(1, looks)
        click("保存为常用设备")
        assertEquals(id, saved)
        click("解除关联")
        assertNull(saved)
        assertEquals(0, starts)
    }

    @Test fun unsupportedDeviceShowsFallbackAndNeverOffersPaidAction() {
        block = BathProblem.UNSUPPORTED
        saved = "old-device1"
        render()
        click("扫码洗浴")
        await("模拟淋浴")
        ui.onNodeWithText("现场按键", substring = true).assertIsDisplayed()
        ui.onNodeWithText("确认开水").assertDoesNotExist()
        assertEquals("old-device1", saved)
        assertEquals(1, looks)
        assertEquals(0, starts)
    }

    @Test fun scannerDismissalOffersManualInputAndSavedDeviceWithoutOrdering() {
        saved = id
        scanned = null
        render()
        click("扫码洗浴")
        await("设备编号或 MAC")
        click("常用设备 · 尾号 ${id.takeLast(4)}")
        await("确认开水")
        assertEquals(0, starts)
        assertEquals(1, looks)
    }

    @Test fun sharedScanOnlyHandsOffToSameLoginOnceAndNeverStarts() {
        render()
        val ref = checkNotNull(BathReference.display(checkNotNull(scanned)))
        val current = ui.runOnIdle { checkNotNull(handoff).also { assertTrue(it.offer(ref)) } }
        await("确认洗浴设备")
        ui.runOnIdle {
            assertNull(current.take(connected))
            service.login.value = WalletLogin.Connected(owner, connected.project)
            assertFalse(current.offer(ref))
        }
        ui.waitForIdle()
        ui.onNodeWithText("确认开水").assertDoesNotExist()
        assertEquals(1, looks)
        assertEquals(0, starts)
    }
}
