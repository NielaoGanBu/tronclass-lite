package top.nyqking.kb.ui

import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.drawToBitmap
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import top.nyqking.kb.DormEndpoint
import top.nyqking.kb.DormNetwork
import top.nyqking.kb.DormProblem
import top.nyqking.kb.WalletEntry
import top.nyqking.kb.WalletKind
import top.nyqking.kb.WalletSource
import top.nyqking.kb.ZhuliApp
import top.nyqking.kb.ZhuliReceiptReader
import top.nyqking.kb.ZhuliWallet

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w400dp-h860dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DormLifeCampusUiTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val context get() = ui.activity.applicationContext
    private val profile = "test-profile"
    private val endpoint = checkNotNull(DormEndpoint.parse("relay.example.org", "9443", "8.8.8.8"))
    private val auto = DormNetwork.Automatic(endpoint, profile)
    private var resumes by mutableIntStateOf(0)

    private fun capture(name: String, dialog: Boolean = false) {
        val file = File(System.getProperty("campus.artifacts"), "$name.png")
        file.parentFile?.mkdirs()
        ui.waitForIdle()
        val bitmap = ui.runOnIdle {
            val window = if (dialog) checkNotNull(ShadowDialog.getLatestDialog().window) else ui.activity.window
            window.decorView.drawToBitmap()
        }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    private fun renderWallet(offline: Boolean = false) {
        ui.setContent {
            KbTheme {
                Column(Modifier.fillMaxSize().background(LocalKbColors.current.bg).padding(16.dp)) {
                    ZhuliWalletCard(profile, offline, false, true, resumes, {}, {})
                }
            }
        }
    }

    private fun installOfficialFixture(pkg: String = ZhuliApp.PACKAGE) {
        val pm = shadowOf(context.packageManager)
        pm.installPackage(PackageInfo().apply {
            packageName = pkg
            applicationInfo = ApplicationInfo().apply { packageName = pkg; enabled = true }
        })
        val component = ComponentName(pkg, "$pkg.SampleLauncher")
        pm.addActivityIfNotPresent(component)
        pm.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        })
    }

    @Test fun openSourceClientUsesCurrentTaskAndNoAccountData() {
        installOfficialFixture()
        renderWallet()
        val label = "打开住理洗浴（开源版）"
        ui.onNodeWithText(label).assertDoesNotExist()
        installOfficialFixture(ZhuliApp.KMP_PACKAGE)
        ui.runOnIdle { resumes++ }
        ui.onNodeWithText(label).performClick()
        val intent = checkNotNull(shadowOf(ui.activity.application).nextStartedActivity)
        assertEquals(ZhuliApp.KMP_PACKAGE, intent.component?.packageName)
        assertEquals(Intent.ACTION_MAIN, intent.action)
        assertEquals(0, intent.flags and (Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        assertNull(intent.extras)
        assertNull(intent.data)
        ui.runOnIdle { resumes++ }
        ui.onNodeWithText(label).assertIsDisplayed()
        assertTrue(ZhuliWallet.read(context, profile).isEmpty())
    }

    @Test fun missingOpenSourceClientLeadsToReleasesOnly() {
        renderWallet()
        ui.onNodeWithText("充值").performClick()
        ui.onNodeWithText("查看 GitHub 发布页").performScrollTo().performClick()
        val intent = checkNotNull(shadowOf(ui.activity.application).nextStartedActivity)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(ZhuliApp.KMP_RELEASES, intent.dataString)
    }

    @Test fun installedAppIsLaunchedExplicitlyAndReturnNeverMeansPaid() {
        installOfficialFixture()
        assertEquals(ZhuliApp.Install.READY, ZhuliApp.installation(context))
        renderWallet()
        ui.onNodeWithText("打开应用").assertIsDisplayed()
        ui.onNodeWithText("钱包未连接", substring = true).assertIsDisplayed()
        ui.onNodeWithText("登录住理").assertDoesNotExist()
        ui.onNodeWithText("刷新余额").assertDoesNotExist()
        ui.onNodeWithText("充值").performClick()
        ui.onNodeWithText("当前未连接住理充值服务", substring = true).assertIsDisplayed()
        ui.onNodeWithText("确认并前往支付宝").assertDoesNotExist()
        ui.onNodeWithText("已安装 · 仅打开应用首页").assertIsDisplayed()
        capture("zhuli-recharge", true)
        ui.onNodeWithText("打开住理生活").performClick()
        val intent = checkNotNull(shadowOf(ui.activity.application).nextStartedActivity)
        assertEquals(Intent.ACTION_MAIN, intent.action)
        assertEquals(ZhuliApp.PACKAGE, intent.component?.packageName)
        assertNull(intent.data)
        assertNull(intent.extras)
        ui.runOnIdle { resumes++ }
        ui.onNodeWithText("本应用无法确认支付结果", substring = true).assertIsDisplayed()
        ui.onNodeWithText("充值成功").assertDoesNotExist()
        assertTrue(ZhuliWallet.read(context, profile).isEmpty())
    }

    @Test fun installationRecheckedAndExplicitDownloadFallbackRemainsAvailable() {
        renderWallet()
        assertEquals(ZhuliApp.Install.NOT_INSTALLED, ZhuliApp.installation(context))
        ui.onNodeWithText("充值").performClick()
        ui.onNodeWithText("尚未安装住理生活").assertIsDisplayed()
        ui.onNodeWithText("在应用宝查看住理生活").assertIsDisplayed()
        capture("zhuli-download", true)
        installOfficialFixture()
        ui.runOnIdle { resumes++ }
        ui.onNodeWithText("打开住理生活").assertIsDisplayed()
        ui.onNodeWithText("下载住理生活").assertDoesNotExist()
    }

    @Test fun absentStoreFallsBackToVerifiedHttpsListingWithoutLeakingParameters() {
        val attempts = mutableListOf<Intent>()
        val shell = object : ContextWrapper(context) {
            override fun startActivity(intent: Intent) {
                attempts += intent
                if (intent.data?.scheme == "market") throw android.content.ActivityNotFoundException()
            }
        }
        assertTrue(ZhuliApp.open(shell, ZhuliApp.Install.NOT_INSTALLED))
        assertEquals(listOf("market://details?id=com.whxinna.userplatform", ZhuliApp.DOWNLOAD), attempts.map { it.dataString })
        assertTrue(attempts.all { it.extras == null })
    }

    @Test fun manualZeroNeedsConfirmationAndAccountingCannotModifyBalance() {
        renderWallet()
        ui.onNodeWithText("记余额").performClick()
        ui.onNodeWithText("选择余额截图").assertIsDisplayed()
        ui.onNodeWithText("保存手动余额").assertIsNotEnabled()
        ui.onNode(hasSetTextAction()).performTextInput("0.0001")
        ui.onNodeWithText("保存手动余额").assertIsNotEnabled()
        ui.onNode(hasSetTextAction()).performTextReplacement("0.00")
        capture("zhuli-edit", true)
        assertTrue(ZhuliWallet.read(context, profile).isEmpty())
        ui.onNodeWithText("保存手动余额").performClick()
        ui.onNodeWithText("0.00 元").assertIsDisplayed()
        ui.onNodeWithText("非实时", substring = true).assertIsDisplayed()
        assertEquals(WalletSource.MANUAL, ZhuliWallet.read(context, profile).single().source)
        ui.onNodeWithText("本机账单").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("15.60")
        ui.onNodeWithText("保存账单").assertIsNotEnabled()
        ui.onNode(isToggleable()).performClick()
        ui.onNodeWithText("保存账单").assertIsEnabled().performClick()
        ui.onNodeWithText("充值 · 15.60 元").assertIsDisplayed()
        ui.onNodeWithText("余额 · 0.00 元").assertIsDisplayed()
        ui.onNodeWithText("本月已记充值 15.60 元", substring = true).assertIsDisplayed()
        capture("zhuli-ledger", true)
        val stored = ZhuliWallet.read(context, profile)
        assertEquals(0L, stored.first { it.kind == WalletKind.BALANCE }.cents)
        assertEquals(2, stored.size)
        ui.onNodeWithText("记消费").performClick()
        ui.onNode(hasSetTextAction()).performTextReplacement("1.00")
        ui.onNodeWithText("保存账单").assertIsNotEnabled()
    }

    @Test fun screenshotPickerOnlySavesAfterReviewAndAnEditedCandidateBecomesManual() {
        var recorded: WalletEntry? = null
        val uri = Uri.parse("content://synthetic.picker/selected.png")
        ui.setContent {
            KbTheme {
                Column(Modifier.fillMaxSize().background(LocalKbColors.current.bg).padding(16.dp)) {
                    BalanceEditor(
                        readImage = { _, selected ->
                            assertEquals(uri, selected)
                            ZhuliWallet.candidate(listOf("账户余额", "¥18.10", "补贴 1.00 元"))
                        },
                    ) { recorded = it }
                }
            }
        }
        val shadow = shadowOf(ui.activity)
        ui.onNodeWithText("选择余额截图").performClick()
        val picker = checkNotNull(shadow.nextStartedActivityForResult)
        ui.runOnIdle {
            shadow.receiveResult(picker.intent, android.app.Activity.RESULT_OK, Intent().setData(uri))
        }
        ui.onNodeWithText("核对无误，保存余额").assertIsDisplayed()
        ui.onNodeWithText("18.10").assertIsDisplayed()
        assertNull(recorded)
        ui.onNodeWithText("核对无误，保存余额").performClick()
        assertEquals(WalletSource.SCREENSHOT, recorded?.source)
        ui.onNode(hasSetTextAction()).performTextReplacement("18.20")
        ui.onNodeWithText("保存手动余额").performClick()
        assertEquals(WalletSource.MANUAL, recorded?.source)
        assertEquals(1820L, recorded?.cents)
    }

    @Test fun offlineAndMalformedImagesNeitherLaunchNorSaveAnything() {
        renderWallet(offline = true)
        ui.onNodeWithText("记余额").performClick()
        ui.onNodeWithText("学校统一登录").assertIsDisplayed()
        ui.onNodeWithText("选择余额截图").assertDoesNotExist()
        runBlocking {
            for (source in listOf("file:///no-image", "https://example.invalid/image.png", "content://unknown/1")) {
                assertNull(ZhuliReceiptReader.recognize(context, Uri.parse(source)))
            }
        }
        assertTrue(ZhuliWallet.read(context, profile).isEmpty())
    }

    @Test fun networkConsentIsRequiredBeforeAnyKeyOrRequestAndPairingCodeIsOneShot() {
        var sent = 0
        var generated = 0
        var connected = false
        val sample = "ab".repeat(32)
        ui.setContent {
            KbTheme {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AutomaticPairing(
                        network = auto, paired = false, fromFailure = true, onBusy = {}, onForget = {},
                        onUse = { connected = true }, fingerprint = { generated++; sample },
                        connect = { input ->
                            sent++
                            if (sent == 1) {
                                assertEquals("", input)
                                DormProblem.PAIRING_REQUIRED
                            } else {
                                assertEquals("abcd0123456789abcdef", input)
                                null
                            }
                        },
                    )
                }
            }
        }
        ui.onNodeWithText("申请校外查询").assertIsDisplayed()
        for (secret in listOf("relay.example.org", "8.8.8.8", "9444", "9443", "443 /")) {
            ui.onNodeWithText(secret, substring = true).assertDoesNotExist()
        }
        assertEquals(0, generated)
        assertEquals(0, sent)
        ui.onNodeWithText("申请校外查询").performClick()
        ui.onNodeWithText("设备未获授权", substring = true).assertIsDisplayed()
        ui.onNodeWithText(sample.take(12)).assertIsDisplayed()
        ui.onNodeWithText("查看完整指纹").performClick()
        ui.onNodeWithText(sample).assertIsDisplayed()
        assertFalse(connected)
        ui.onNodeWithText("使用一次性配对码").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("invalid")
        ui.onNodeWithText("使用配对码连接").assertIsNotEnabled()
        ui.onNode(hasSetTextAction()).performTextReplacement("ABCD 0123 4567 89AB CDEF")
        ui.onNodeWithText("使用配对码连接").performScrollTo().performClick()
        ui.waitForIdle()
        assertTrue(connected)
        assertEquals(2, sent)
        assertTrue(context.getSharedPreferences("dorm_transport", 0).all.isEmpty())
    }

    @Test fun publicBuildDoesNotContainAutomaticRelayAndValidatesManualConfig() {
        var saved: DormNetwork? = null
        ui.setContent {
            KbTheme {
                DormNetworkSheet(DormNetwork.Direct, canConfigure = true, automatic = null,
                    startPairing = false, onChange = { saved = it }, onDismiss = {})
            }
        }
        ui.onNodeWithText("自动配对").assertDoesNotExist()
        ui.onNodeWithText("手动接入").performClick()
        ui.onNodeWithText("选择设备证书").assertIsNotEnabled()
        ui.onAllNodes(hasSetTextAction())[0].performTextInput("relay.example.org")
        ui.onAllNodes(hasSetTextAction())[1].performTextInput("127.0.0.1")
        ui.onNodeWithText("选择设备证书").assertIsNotEnabled()
        ui.onAllNodes(hasSetTextAction())[1].performTextReplacement("")
        ui.onNodeWithText("选择设备证书").assertIsEnabled()
        ui.onNodeWithText("保存并启用").assertIsNotEnabled()
        ui.onNodeWithText("测试连接").assertIsNotEnabled()
        assertNull(saved)
        capture("manual-connection", true)
    }

    @Test fun releaseShowsImportBeforeProvisioningWithoutDisclosingEndpoint() {
        ui.setContent {
            KbTheme {
                DormNetworkSheet(DormNetwork.Direct, canConfigure = true, automatic = null,
                    importDigest = "a".repeat(64), startPairing = false, preferAutomatic = true,
                    onChange = { error("no silent activation") }, onDismiss = {})
            }
        }
        ui.onNodeWithText("校外接入").assertIsDisplayed()
        ui.onNodeWithText("导入校外查询配置").assertIsEnabled()
        ui.onNodeWithText("申请校外查询").assertDoesNotExist()
        ui.onNodeWithText("9443", substring = true).assertDoesNotExist()
        ui.onNodeWithText("服务域名").assertDoesNotExist()
        ui.onNodeWithText("学校直连").performClick()
        ui.onNodeWithText("导入校外查询配置").assertDoesNotExist()
        ui.onNodeWithText("校外接入").performClick()
        ui.onNodeWithText("导入校外查询配置").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h600dp-night-xhdpi")
    fun privateBuildShowsConsentAndLargeTextControlsAreScrollable() {
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, 1.25f)) {
                KbTheme(darkTheme = true) {
                    DormNetworkSheet(DormNetwork.Direct, canConfigure = true, automatic = auto,
                        startPairing = true, onChange = {}, onDismiss = {})
                }
            }
        }
        ui.onNodeWithText("自动配对").assertIsDisplayed()
        ui.onNodeWithText("校外直连失败", substring = true).assertIsDisplayed()
        capture("pair-consent-dark", true)
        ui.onNodeWithText("仅在手机生成公钥指纹").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("申请校外查询").performScrollTo().assertIsDisplayed()
        assertTrue(context.getSharedPreferences("dorm_transport", 0).all.isEmpty())
    }

    @Test fun noCodeRequestWaitsWithShortFingerprintAndAutomaticallyFinishes() {
        var calls = 0
        var completed = 0
        val fingerprint = "ca7b20af2114" + "e".repeat(52)
        ui.setContent {
            KbTheme {
                KbSheet({}, secure = true) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        AutomaticPairing(auto, false, true, {}, { completed++ }, {},
                            fingerprint = { fingerprint }, connect = { code ->
                                assertEquals("", code)
                                calls++
                                if (calls == 1) DormProblem.PENDING_APPROVAL else null
                            })
                    }
                }
            }
        }
        ui.onNodeWithText("申请校外查询").performClick()
        ui.onNodeWithText("等待管理员批准").assertIsDisplayed()
        ui.onNodeWithText(fingerprint.take(12)).assertIsDisplayed()
        ui.onNode(hasSetTextAction()).assertDoesNotExist()
        capture("pair-wait", true)
        assertEquals(1, calls)
        assertEquals(0, completed)
        ui.mainClock.advanceTimeBy(12_100)
        ui.waitForIdle()
        assertEquals(2, calls)
        assertEquals(1, completed)
    }

    @Test fun backgroundCancellationAndAccountChangeNeverRestartWaitingByThemselves() {
        var calls = 0
        var foreground by mutableStateOf(true)
        var device by mutableStateOf(auto)
        ui.setContent {
            KbTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    AutomaticPairing(device, false, false, {}, { error("not approved") }, {}, foreground,
                        fingerprint = { "f".repeat(64) },
                        connect = { calls++; DormProblem.PENDING_APPROVAL })
                }
            }
        }
        ui.onNodeWithText("申请校外查询").performClick()
        ui.onNodeWithText("等待管理员批准").assertIsDisplayed()
        ui.runOnIdle { foreground = false }
        ui.onNodeWithText("应用已离开前台", substring = true).assertIsDisplayed()
        ui.runOnIdle { foreground = true }
        ui.mainClock.advanceTimeBy(24_100)
        assertEquals(1, calls)
        ui.onNodeWithText("重新检查授权").performClick()
        ui.onNodeWithText("取消等待").performClick()
        ui.mainClock.advanceTimeBy(24_100)
        assertEquals(2, calls)
        ui.onNodeWithText("重新检查授权").performClick()
        ui.onNodeWithText("等待管理员批准").assertIsDisplayed()
        assertEquals(3, calls)
        ui.runOnIdle { device = DormNetwork.Automatic(endpoint, "another-profile") }
        ui.waitForIdle()
        assertEquals(3, calls)
        ui.mainClock.advanceTimeBy(24_100)
        ui.onNodeWithText("等待管理员批准").assertDoesNotExist()
        assertEquals(3, calls)
    }
}
