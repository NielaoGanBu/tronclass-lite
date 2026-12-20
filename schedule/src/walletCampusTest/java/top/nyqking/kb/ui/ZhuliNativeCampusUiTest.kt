package top.nyqking.kb.ui

import android.app.Activity
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.core.view.drawToBitmap
import org.robolectric.shadows.ShadowDialog
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import top.nyqking.wallet.BathDevice
import top.nyqking.wallet.BathDeviceAccess
import top.nyqking.wallet.BathReference
import top.nyqking.wallet.Balance
import top.nyqking.wallet.Cashier
import top.nyqking.wallet.Checkout
import top.nyqking.wallet.ClientResult
import top.nyqking.wallet.Order
import top.nyqking.wallet.PhoneBindingAccess
import top.nyqking.wallet.PasswordLoginAccess
import top.nyqking.wallet.PasswordResult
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

/**
 * Host-side exercise of the beta6-only UI paths: native phone binding, free-form recharge and
 * in-app login prompts. All responses are synthetic; no real provider, SDK, or network is used.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w400dp-h860dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ZhuliNativeCampusUiTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val project = ProjectItem("synthetic-project", "测试校区", "示例路", "东校区")
    private val expectedOwner = WalletId("synthetic-account", project.id, "synthetic-wallet", "synthetic-merchant")
    private val price = RechargeQuotaItem("twenty", 2_000, 100, "二十元")
    private val local = "synthetic-native-profile"
    private val access = NativeAccess()

    private inner class NativeAccess : WalletAccess, PhoneBindingAccess, PasswordLoginAccess, BathDeviceAccess {
        var associated: String? = null
        override fun savedBathId(owner: WalletId) = associated
        override fun saveBathDevice(owner: WalletId, device: BathDevice?) { associated = device?.id }
        override suspend fun findBathDevice(owner: WalletId, reference: BathReference): BathDevice {
            assertEquals(expectedOwner, owner)
            return BathDevice(reference.value, "示例淋浴", "测试浴室 · 03", "正常")
        }
        var passwordAttempts = 0
        override suspend fun loginWithPassword(phone: String, password: String, captcha: String): PasswordResult {
            assertEquals("13800138000", phone)
            assertEquals("fixture", password)
            if (++passwordAttempts == 1) return PasswordResult.CAPTCHA
            assertEquals("1234", captcha)
            login.value = WalletLogin.Connected(expectedOwner, project)
            return PasswordResult.CONNECTED
        }
        override suspend fun loginCaptcha(phone: String) =
            """<svg xmlns="http://www.w3.org/2000/svg" width="120" height="45"><text x="1" y="20">1234</text></svg>"""
        override val profile = local
        override val login = MutableStateFlow<WalletLogin>(WalletLogin.Connected(expectedOwner, project))
        override val supportsInAppRecharge = true
        var amount = 1_234L
        var nextState = Settlement.PAID
        var balanceReads = 0
        var launches = 0
        var createCalls = 0
        var failCreateAmbiguously = false
        var wrongOwner = false
        val orders = mutableListOf<Order>()
        val bindCodes = mutableListOf<String>()
        val boundByCode = mutableListOf<Triple<String, String, String>>()
        val boundByPassword = mutableListOf<Pair<String, String>>()
        var outstanding: Order? = null
        val cashier = Cashier {
            assertEquals(outstanding, it.order)
            assertEquals("NOT-A-PAYMENT", it.signedPayload)
            launches++
            ClientResult.SUBMITTED
        }

        override suspend fun signIn(activity: Activity) {
            assertEquals(ui.activity, activity)
            login.value = WalletLogin.VerifyPhone
        }
        override suspend fun verifyPhone(activity: Activity) = error("native phone form should be used")
        override suspend fun bindProject(projectId: String) = error("project is already connected")
        override suspend fun disconnect() { login.value = WalletLogin.SignedOut }
        override suspend fun sendBindCode(phone: String) { bindCodes += phone }
        override suspend fun bindPhoneByCode(phone: String, smsCode: String, password: String) {
            boundByCode += Triple(phone, smsCode, password)
            login.value = WalletLogin.Connected(expectedOwner, project)
        }
        override suspend fun bindPhoneByPassword(phone: String, password: String) {
            boundByPassword += phone to password
            login.value = WalletLogin.Connected(expectedOwner, project)
        }
        override suspend fun balance(owner: WalletId): Balance {
            assertEquals(expectedOwner, owner)
            balanceReads++
            val returnedOwner = if (wrongOwner) owner.copy(wallet = "another-wallet") else owner
            return Balance(returnedOwner, amount, WalletInfo(giftBalanceFen = 100, cashCouponCount = 2))
        }
        override suspend fun rechargeOptions(owner: WalletId, requestId: String?): RechargeOptions =
            RechargeOptions(owner, listOf(price))
        override suspend fun create(purchase: Purchase): Checkout {
            assertEquals(expectedOwner, purchase.owner)
            createCalls++
            if (failCreateAmbiguously) throw IllegalStateException("simulated ambiguous transport failure")
            val order = Order(purchase, "order-${orders.size + 1}", "trade-${orders.size + 1}", "CNY")
            orders += order
            outstanding = order
            return Checkout(order, "NOT-A-PAYMENT")
        }
        override suspend fun receipt(order: Order): Receipt {
            assertEquals(outstanding, order)
            if (nextState == Settlement.CREDITED || nextState == Settlement.CLOSED) outstanding = null
            return Receipt(order, nextState, "synthetic-ledger".takeIf { nextState == Settlement.CREDITED })
        }
    }

    private fun render(scanner: BathScanner? = null) {
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, 1f), LocalWalletCashier provides access.cashier, LocalBathScanner provides scanner) {
                KbTheme(darkTheme = false) {
                    ProvideZhuliWallet(access) {
                        Column(
                            Modifier.fillMaxSize().background(LocalKbColors.current.bg)
                                .verticalScroll(rememberScrollState()).padding(16.dp),
                        ) {
                            ZhuliWalletCard(local, offline = false, demo = false, visible = true, resumeCount = 0, {}, {})
                        }
                    }
                }
            }
        }
        ui.waitForIdle()
    }

    private fun capture(name: String, dialog: Boolean = false) {
        ui.waitForIdle()
        val bitmap = ui.runOnIdle {
            val window = if (dialog) checkNotNull(ShadowDialog.getLatestDialog().window) else ui.activity.window
            window.decorView.drawToBitmap()
        }
        val file = java.io.File(System.getProperty("campus.artifacts"), "wallet-$name.png")
        file.parentFile?.mkdirs()
        file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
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

    @Test fun bathCodeRequiresConfirmationAndMoreHasNoExternalActions() {
        render { accept, _ ->
            androidx.compose.runtime.LaunchedEffect(Unit) { accept("https://zhuli.whxinna.com/?deviceId=1234") }
        }
        await("12.34 元")
        click("更多")
        for (label in listOf("其他应用", "打开住理生活", "下载住理生活", "查看开源版发布页")) {
            ui.onNodeWithText(label).assertDoesNotExist()
        }
        click("返回钱包")
        click("扫码关联")
        await("示例淋浴")
        assertNull(access.associated)
        capture("device", true)
        click("确认关联")
        assertEquals("1234", access.associated)
        click("解除关联")
        assertNull(access.associated)
        assertTrue(access.orders.isEmpty())
        assertEquals(0, access.launches)
    }

    @Test fun passwordSignInAsksForCaptchaThenShowsBalanceWithoutPayment() {
        access.login.value = WalletLogin.SignedOut
        render()
        click("手机号密码登录")
        ui.onNodeWithText("登录住理").assertIsNotEnabled()
        capture("password-login", true)
        ui.onAllNodes(hasSetTextAction())[0].performTextInput("13800138000")
        ui.onAllNodes(hasSetTextAction())[1].performTextInput("fixture")
        click("登录住理")
        await("请填写图片中的验证码")
        ui.onAllNodes(hasSetTextAction())[2].performTextInput("1234")
        click("登录住理")
        await("12.34 元")
        assertEquals(2, access.passwordAttempts)
        assertEquals(0, access.launches)
        assertTrue(access.orders.isEmpty())
    }

    @Test fun signedOutShowsSingleLoginAndSmsBindingCompletesInsideTheCard() {
        access.login.value = WalletLogin.SignedOut
        render()
        await("支付宝授权登录住理")
        capture("login")
        ui.onNodeWithText("充值").assertDoesNotExist()
        ui.onNodeWithText("去下载").assertDoesNotExist()
        click("支付宝授权登录住理")
        await("首次支付宝登录 · 绑定手机号")
        capture("phone")
        ui.onAllNodes(hasSetTextAction()).assertCountEquals(3)
        ui.onAllNodes(hasSetTextAction())[0].performTextInput("13800138000")
        ui.waitForIdle()
        click("获取验证码")
        await("已请求短信验证码，请查收。")
        assertEquals(listOf("13800138000"), access.bindCodes)
        ui.onAllNodes(hasSetTextAction())[1].performTextInput("246810")
        ui.onAllNodes(hasSetTextAction())[2].performTextInput("135790")
        ui.waitForIdle()
        click("绑定并登录")

        await("12.34 元")
        assertEquals(listOf(Triple("13800138000", "246810", "135790")), access.boundByCode)
        assertTrue(access.launches == 0)
        ui.onNodeWithText("补贴 ¥1.00").assertIsDisplayed()
    }

    @Test fun passwordBindingCompletesInsideTheCard() {
        access.login.value = WalletLogin.SignedOut
        render()
        await("支付宝授权登录住理")
        click("支付宝授权登录住理")
        await("首次支付宝登录 · 绑定手机号")
        click("账号密码绑定")
        await("住理登录密码（6 位）")
        ui.onAllNodes(hasSetTextAction()).assertCountEquals(2)
        ui.onAllNodes(hasSetTextAction())[0].performTextInput("13900139000")
        ui.onAllNodes(hasSetTextAction())[1].performTextInput("654321")
        ui.waitForIdle()
        click("绑定并登录")

        await("12.34 元")
        assertEquals(listOf("13900139000" to "654321"), access.boundByPassword)
        assertTrue(access.bindCodes.isEmpty())
    }

    @Test fun connectedNativeWalletAcceptsCustomAmountAndOnlyCreditsVerifiedReceipt() {
        // Start with a valid Connected state and wait for the automatic refresh.
        render()
        await("12.34 元")
        click("充值")
        await("¥20.00 送¥1.00 · 二十元")
        capture("amount", true)
        ui.onNodeWithText("自定义金额（元）").assertIsDisplayed()
        ui.onAllNodes(hasSetTextAction()).assertCountEquals(1)
        ui.onAllNodes(hasSetTextAction())[0].performTextInput("25.50")
        ui.waitForIdle()
        click("核对充值金额")
        ui.onNodeWithText("充值金额 ¥25.50").assertIsDisplayed()
        click("确认并前往支付宝")
        await("已支付，等待住理入账")

        val order = access.orders.single()
        assertEquals(2_550L, order.purchase.amountFen)
        assertNull(order.purchase.quotaId)
        assertEquals(1, access.launches)
        ui.onNodeWithText("充值已到账").assertDoesNotExist()

        // The cashier's result alone never credits. Only a matching successful receipt does.
        access.nextState = Settlement.CREDITED
        access.amount = 3_784L
        click("再次核对订单")
        await("充值已到账")
        await("37.84 元")
        assertNull(access.outstanding)
        assertEquals(1, access.orders.size)
    }

    @Test fun nativeOwnerMismatchBlocksPaymentsButStillAllowsSignOut() {
        access.wrongOwner = true
        render()
        await("余额归属不符，请退出住理后重新关联")
        ui.onNodeWithText("12.34 元").assertDoesNotExist()
        ui.onNodeWithText("充值").assertIsNotEnabled()
        ui.onNodeWithText("自定义金额（元）").assertDoesNotExist()
        ui.onNodeWithText("快捷金额").assertDoesNotExist()
        click("更多")
        click("退出住理")
        await("支付宝授权登录住理")
        assertEquals(WalletLogin.SignedOut, access.login.value)
        assertTrue(access.orders.isEmpty())
        assertEquals(0, access.launches)
    }

    @Test fun ambiguousCreateKeepsWarningVisibleAndNeverResubmits() {
        access.failCreateAmbiguously = true
        render()
        await("12.34 元")
        click("充值")
        await("¥20.00 送¥1.00 · 二十元")
        click("¥20.00 送¥1.00 · 二十元")
        click("核对充值金额")
        ui.onNodeWithText("充值金额 ¥20.00").assertIsDisplayed()
        click("确认并前往支付宝")
        val warning = "充值订单结果待核实，请勿重复支付，可稍后核对或退出住理后查账单"
        await(warning)
        assertEquals(1, access.createCalls)
        assertEquals(0, access.launches)
        assertTrue(access.orders.isEmpty())
        ui.onNodeWithText("充值已到账").assertDoesNotExist()

        click("再次核对订单")
        ui.onAllNodesWithText(warning).assertCountEquals(2)
        assertEquals(1, access.createCalls)
        assertEquals(0, access.launches)
        click("稍后再查")
        click("更多")
        click("退出住理")
        await("支付宝授权登录住理")
        assertEquals(1, access.createCalls)
    }
}
