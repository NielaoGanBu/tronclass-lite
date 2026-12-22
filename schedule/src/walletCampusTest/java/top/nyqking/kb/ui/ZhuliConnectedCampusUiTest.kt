package top.nyqking.kb.ui

import android.app.Activity
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.drawToBitmap
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import top.nyqking.kb.WalletEntry
import top.nyqking.kb.WalletKind
import top.nyqking.kb.WalletSource
import top.nyqking.kb.ZhuliWallet
import top.nyqking.wallet.Balance
import top.nyqking.wallet.Cashier
import top.nyqking.wallet.Checkout
import top.nyqking.wallet.ClientResult
import top.nyqking.wallet.Order
import top.nyqking.wallet.ProjectItem
import top.nyqking.wallet.Purchase
import top.nyqking.wallet.Receipt
import top.nyqking.wallet.RechargeOptions
import top.nyqking.wallet.RechargeQuotaItem
import top.nyqking.wallet.Settlement
import top.nyqking.wallet.WalletAccess
import top.nyqking.wallet.WalletId
import top.nyqking.wallet.WalletInfo
import top.nyqking.wallet.WalletLogin

/** Test source set only. No real payment SDK, sign-in page, service, credentials or network. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w400dp-h860dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ZhuliConnectedCampusUiTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val context get() = ui.activity.applicationContext
    private val project = ProjectItem("synthetic-project", "测试学校", "示例路", "东校区")
    private val owner = WalletId("synthetic-account", project.id, "synthetic-wallet", "synthetic-merchant")
    private val price = RechargeQuotaItem("twenty", 2_000, 100)
    private val local = "synthetic-profile"
    private var profile by mutableStateOf<String?>(local)
    private var offline by mutableStateOf(false)
    private var demo by mutableStateOf(false)
    private var foreground by mutableStateOf(true)
    private var visible by mutableStateOf(true)
    private var resumeCount by mutableIntStateOf(0)

    private inner class TestAccess : WalletAccess {
        override val profile = local
        override val login = MutableStateFlow<WalletLogin>(WalletLogin.SignedOut)
        var bound = project
        var amount: Long? = 0
        var readonly = false
        var loginError = false
        var wrongOwner = false
        var quotaList = listOf(price, RechargeQuotaItem("fifty", 5_000))
        val orders = mutableListOf<Order>()
        var outstanding: Order? = null
        var balanceReads = 0
        var launches = 0
        var checks = 0
        var signIns = 0
        var gate: CompletableDeferred<Unit>? = null
        var nextState = Settlement.PAID
        var mismatch = false
        var creditDelay = false
        val cashier = Cashier {
            assertEquals(outstanding, it.order)
            assertEquals("NOT-A-PAYMENT", it.signedPayload)
            launches++
            ClientResult.SUBMITTED
        }

        fun connect() { login.value = WalletLogin.Connected(owner.copy(project = bound.id), bound) }
        override suspend fun signIn(activity: Activity) {
            assertEquals(ui.activity, activity)
            signIns++
            if (loginError) error("test-error-detail-must-not-surface")
            login.value = WalletLogin.VerifyPhone
        }
        override suspend fun verifyPhone(activity: Activity) {
            login.value = WalletLogin.ChooseProject(listOf(project, project.copy(id = "", name = "无效学校")))
        }
        override suspend fun bindProject(projectId: String) {
            assertEquals(project.id, projectId)
            connect()
        }
        override suspend fun disconnect() { login.value = WalletLogin.SignedOut }
        override suspend fun balance(owner: WalletId): Balance {
            assertEquals(this@ZhuliConnectedCampusUiTest.owner, owner)
            balanceReads++
            gate?.await()
            if (creditDelay && nextState == Settlement.CREDITED) delay(100)
            val returnedOwner = if (wrongOwner) owner.copy(wallet = "wrong-wallet") else owner
            return Balance(returnedOwner, amount, WalletInfo(giftBalanceFen = 100, cashCouponCount = 2))
        }
        override suspend fun rechargeOptions(owner: WalletId, requestId: String?): RechargeOptions? {
            return if (readonly) null else RechargeOptions(owner, quotaList, outstanding)
        }
        override suspend fun create(purchase: Purchase): Checkout {
            check(outstanding == null)
            assertEquals(price.id, purchase.quotaId)
            assertEquals(price.quotaFen, purchase.amountFen)
            assertEquals(owner, purchase.owner)
            val order = Order(purchase, "test-order", "test-trade", "CNY")
            orders += order
            outstanding = order
            return Checkout(order, "NOT-A-PAYMENT")
        }
        override suspend fun receipt(order: Order): Receipt {
            checks++
            assertEquals(outstanding, order)
            if (mismatch) return Receipt(order.copy(tradeNo = "wrong"), Settlement.CREDITED, "wrong-ledger")
            if (nextState == Settlement.CREDITED || nextState == Settlement.CLOSED) outstanding = null
            return Receipt(order, nextState, "synthetic-ledger".takeIf { nextState == Settlement.CREDITED })
        }
    }

    private val provider = TestAccess()
    private var connectivity by mutableStateOf(0)

    @Test fun networkReturnsAfterFailedWalletReadWithoutOpeningCashier() {
        provider.connect()
        provider.amount = null
        render()
        await("暂未取得余额")
        provider.amount = 1276L
        ui.runOnIdle { connectivity++ }
        ui.mainClock.advanceTimeBy(800)
        await("12.76 元")
        assertEquals(2, provider.balanceReads)
        assertEquals(0, provider.launches)
        assertTrue(provider.orders.isEmpty())
    }


    private fun render(dark: Boolean = false, fontScale: Float = 1f) {
        ui.setContent {
            CompositionLocalProvider(
                LocalWalletCashier provides provider.cashier,
                LocalDensity provides Density(2f, fontScale),
            ) {
                KbTheme(darkTheme = dark) {
                    ProvideZhuliWallet(provider) {
                        Column(
                            Modifier.fillMaxSize().background(LocalKbColors.current.bg)
                                .verticalScroll(rememberScrollState()).padding(16.dp),
                        ) {
                            ZhuliWalletCard(profile, offline, demo, visible, resumeCount, {}, {}, foreground, connectivity)
                        }
                    }
                }
            }
        }
        ui.waitForIdle()
    }

    private fun capture(name: String, dialog: Boolean = false) {
        val file = File(System.getProperty("campus.artifacts"), "wallet-test-$name.png")
        file.parentFile?.mkdirs()
        ui.waitForIdle()
        val bitmap = ui.runOnIdle {
            val window = if (dialog) checkNotNull(ShadowDialog.getLatestDialog().window) else ui.activity.window
            window.decorView.drawToBitmap()
        }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    private fun click(text: String) {
        ui.onNodeWithText(text).performScrollTo().assertIsEnabled().performClick()
        ui.waitForIdle()
    }

    private fun await(text: String) {
        ui.waitUntil(timeoutMillis = 8_000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
    }

    private fun startPayment() {
        click("充值")
        ui.onNodeWithText("核对充值金额").assertIsNotEnabled()
        click("¥20.00 送¥1.00")
        click("核对充值金额")
        ui.onNodeWithText("充值金额 ¥20.00").assertIsDisplayed()
        assertEquals(0, provider.launches)
        assertTrue(provider.orders.isEmpty())
    }

    @Test fun signInSelectProjectRefreshPayCheckSameOrderAndSignOut() {
        render()
        ui.onNode(hasSetTextAction()).assertDoesNotExist()
        click("登录住理")
        ui.onNode(hasSetTextAction()).assertDoesNotExist()
        click("前往住理验证手机")
        ui.onNodeWithText("东校区 · 示例路").assertIsDisplayed()
        ui.onNodeWithText("无效学校").assertDoesNotExist()
        capture("project", true)
        click("绑定")
        await("0.00 元")
        ui.onNodeWithText("补贴 ¥1.00").assertIsDisplayed()
        ui.onNodeWithText("代金券 2 张").assertIsDisplayed()
        provider.amount = 1234
        click("刷新余额")
        await("12.34 元")
        capture("connected")
        startPayment()
        capture("confirm", true)
        click("确认并前往支付宝")
        await("已支付，等待住理入账")
        ui.onNodeWithText("充值已到账").assertDoesNotExist()
        ui.onNodeWithText("核对充值金额").assertDoesNotExist()
        assertEquals(1, provider.launches)
        assertTrue(provider.orders.single().purchase.requestId.isNotBlank())
        assertEquals(2, provider.balanceReads)
        capture("pending", true)
        provider.nextState = Settlement.CREDITED
        provider.amount = 3187 // deliberately different from previous balance plus the amount
        click("再次核对订单")
        await("充值已到账")
        await("31.87 元")
        ui.onNodeWithText("32.34 元").assertDoesNotExist()
        assertEquals(1, provider.orders.size)
        assertNull(provider.outstanding)
        assertTrue(ZhuliWallet.read(context, local).isEmpty())
        assertNull(shadowOf(ui.activity.application).nextStartedActivity)
        ui.onNodeWithText("当前可用余额 31.87 元").assertIsDisplayed()
        capture("credited", true)
        click("完成")
        click("更多")
        click("退出住理")
        await("登录住理")
        ui.onNodeWithText("31.87 元").assertDoesNotExist()
    }

    @Test fun wrongReceiptNeverShowsSuccessAndAccountSwitchClosesSheet() {
        provider.connect()
        provider.mismatch = true
        render()
        startPayment()
        click("确认并前往支付宝")
        await("订单核对未通过，请在住理核实，勿重复支付")
        ui.onNodeWithText("充值已到账").assertDoesNotExist()
        assertEquals(1, provider.checks)
        ui.runOnIdle { profile = "other-school-user" }
        ui.onNodeWithText("钱包充值（支付宝）").assertDoesNotExist()
        ui.onNodeWithText("0.00 元").assertDoesNotExist()
        ui.onNodeWithText("登录住理").assertDoesNotExist()
        assertEquals(1, provider.launches)
    }

    @Test fun wrongWalletOnRefreshRemovesItsBalanceAndStopsNativePayment() {
        provider.connect()
        provider.amount = 801
        render()
        await("8.01 元")
        provider.wrongOwner = true
        provider.amount = 923
        click("刷新余额")
        await("余额归属不符，请退出住理后重新关联")
        ui.onNodeWithText("8.01 元").assertDoesNotExist()
        ui.onNodeWithText("9.23 元").assertDoesNotExist()
        ui.onNodeWithText("充值").assertIsNotEnabled()
        ui.onNodeWithText("钱包充值（支付宝）").assertDoesNotExist()
        assertTrue(provider.orders.isEmpty())
    }

    @Test fun explicitZeroMustReplacePreviousPositiveBalance() {
        provider.connect()
        provider.amount = 3899
        render()
        await("38.99 元")
        provider.amount = 0
        click("刷新余额")
        await("0.00 元")
        ui.onNodeWithText("38.99 元").assertDoesNotExist()
        provider.amount = null
        click("刷新余额")
        await("暂未取得余额")
        ui.onNodeWithText("0.00 元").assertDoesNotExist()
    }

    @Test fun recoveredOrderResumesInForegroundWithoutResubmitting() {
        provider.connect()
        provider.outstanding = Order(Purchase(owner, "existing", 2_000, price.id), "previous", "trade", "CNY")
        provider.nextState = Settlement.PENDING
        render()
        await("支付结果待核实，请勿重复支付")
        ui.runOnIdle { foreground = false }
        ui.waitForIdle()
        val before = provider.checks
        ui.mainClock.advanceTimeBy(15_000)
        ui.waitForIdle()
        assertEquals(before, provider.checks)
        provider.nextState = Settlement.CREDITED
        provider.amount = 2075
        provider.creditDelay = true
        ui.runOnIdle { foreground = true; resumeCount++ }
        await("20.75 元")
        ui.onNodeWithText("充值已到账").assertIsDisplayed()
        assertTrue(provider.orders.isEmpty())
        assertEquals(0, provider.launches)
        assertEquals(before + 1, provider.checks)
    }

    @Test fun notEligibleOrOfflineNeverReadsLiveDataAndLateReplyIsDiscarded() {
        provider.connect()
        profile = null
        render()
        ui.runOnIdle { profile = local; offline = true }
        ui.waitForIdle()
        ui.runOnIdle { offline = false; demo = true }
        ui.waitForIdle()
        ui.runOnIdle { demo = false; visible = false }
        ui.waitForIdle()
        assertEquals(0, provider.balanceReads)
        provider.gate = CompletableDeferred()
        provider.amount = 7766
        ui.runOnIdle { visible = true }
        await("查询中…")
        ui.runOnIdle { profile = "second-user" }
        ui.waitForIdle()
        provider.gate!!.complete(Unit)
        ui.waitForIdle()
        ui.onNodeWithText("77.66 元").assertDoesNotExist()
        ui.onNodeWithText("钱包未连接", substring = true).assertIsDisplayed()
        assertEquals(1, provider.balanceReads)
    }

    @Test fun readOnlyConnectionRetainsOfficialHandoffAndKeepsLocalRecordsSeparate() {
        provider.connect()
        provider.readonly = true
        val original = listOf(WalletEntry(WalletKind.BALANCE, 1873, 1000, WalletSource.MANUAL))
        ZhuliWallet.write(context, local, original)
        render()
        await("0.00 元")
        ui.onNodeWithText("18.73 元").assertDoesNotExist()
        click("更多")
        ui.onNodeWithText("18.73 元").assertIsDisplayed()
        ui.onNodeWithText("非实时", substring = true).assertIsDisplayed()
        click("返回钱包")
        click("充值")
        ui.onNodeWithText("当前未连接住理充值服务", substring = true).assertIsDisplayed()
        ui.onNodeWithText("确认并前往支付宝").assertDoesNotExist()
        assertEquals(original, ZhuliWallet.read(context, local))
        assertTrue(provider.orders.isEmpty())
    }

    @Test fun failureIsRedactedAndWrongProjectNeverOpensWallet() {
        provider.loginError = true
        render()
        click("登录住理")
        ui.onNodeWithText("暂时无法完成住理认证，请重试").assertIsDisplayed()
        ui.onNodeWithText("test-error-detail", substring = true).assertDoesNotExist()
        provider.loginError = false
        provider.bound = project.copy(id = "other")
        click("登录住理")
        click("前往住理验证手机")
        click("绑定")
        await("住理项目与所选项目不一致")
        assertEquals(0, provider.balanceReads)
        assertEquals(0, provider.launches)
        click("退出住理")
        await("登录住理")
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h640dp-xhdpi")
    fun longBalanceAndRefreshRemainVisibleWithLargeText() {
        provider.amount = 1234567
        provider.connect()
        render(dark = true, fontScale = 1.4f)
        await("12345.67 元")
        ui.onNodeWithText("12345.67 元").assertIsDisplayed()
        ui.onNodeWithText("刷新余额").assertIsDisplayed()
        capture("large-balance")
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h640dp-xhdpi")
    fun smallDarkScreenSupportsReselectionAndSwitchingOffBeforeConfirm() {
        provider.connect()
        render(dark = true, fontScale = 1.25f)
        startPayment()
        click("重新选择金额")
        click("¥50.00")
        click("核对充值金额")
        ui.onNodeWithText("充值金额 ¥50.00").performScrollTo().assertIsDisplayed()
        capture("small-dark", true)
        ui.runOnIdle { offline = true }
        ui.onNodeWithText("确认并前往支付宝").assertDoesNotExist()
        assertTrue(provider.orders.isEmpty())
        assertEquals(0, provider.launches)
    }
}
