package top.nyqking.kb.ui

import android.Manifest
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasClickAction
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.core.view.drawToBitmap
import java.io.File
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import top.nyqking.kb.SelectionRound
import top.nyqking.kb.SelectionAutoFixture
import top.nyqking.kb.OfficialAddition
import top.nyqking.kb.UsstPortal
import top.nyqking.kb.AutomaticWatch
import top.nyqking.kb.AdditionSession
import top.nyqking.kb.WatchReservations
import top.nyqking.kb.ReadFixture
import top.nyqking.kb.SelectionPlan
import top.nyqking.kb.WatchJobs
import java.time.Clock
import java.time.ZoneOffset
import top.nyqking.kb.SelectionScope
import top.nyqking.kb.SelectionStore
import top.nyqking.kb.SelectionWatchService
import top.nyqking.kb.WatchDemo

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w400dp-h860dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WatchCampusUiTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val app get() = ui.activity.application
    private var service: ServiceController<SelectionWatchService>? = null

    @Before fun prepare() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        SelectionStore.detach(app, true)
    }

    @After fun cleanup() {
        SelectionStore.detach(app, true)
        service?.destroy()
    }

    private fun render(demo: Boolean = true, dark: Boolean = false, font: Float = 1f) {
        val scope = if (demo) null else SelectionScope("a".repeat(64)).also { SelectionStore.activate(app, it.profile) }
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, font)) {
                KbTheme(darkTheme = dark) {
                    SelectionScreen(scope, demo, offline = false, foreground = true, resumeCount = 1) {}
                }
            }
        }
        if (demo) ui.onNodeWithText("余量监测").performClick()
    }

    private fun capture(name: String) {
        val file = File(System.getProperty("campus.artifacts"), "watch-$name.png")
        file.parentFile?.mkdirs()
        val bitmap = ui.runOnIdle { ui.activity.window.decorView.drawToBitmap() }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun click(label: String) = ui.onNodeWithText(label).performScrollTo().performClick()
    private fun chooseTerm() = ui.onAllNodesWithText(SelectionRound.TITLE)[1].performScrollTo().performClick()
    private fun deliver() {
        val intent = checkNotNull(shadowOf(app).nextStartedService)
        ui.runOnIdle {
            service = Robolectric.buildService(SelectionWatchService::class.java).create()
            service!!.get().onStartCommand(intent, 0, 1)
        }
        ui.waitForIdle()
    }

    @Test fun explicitTermTargetsIntervalAndAuthorizationThenPauseAndStop() {
        render()
        ui.onNodeWithText("核对任务 · 已选 0 班").assertIsNotEnabled()
        click("工程光学 · 01 班")
        click("城市与建筑 · 03 班")
        click("1 分钟")
        ui.onNodeWithText("核对任务 · 已选 2 班").assertIsNotEnabled()
        chooseTerm()
        capture("setup")
        click("核对任务 · 已选 2 班")
        ui.onNodeWithText("核对授权范围").assertIsDisplayed()
        ui.onNodeWithText("羽毛球 · 02 班").assertDoesNotExist()
        capture("authorize")
        assertNull(WatchDemo.display.value)
        assertNull(shadowOf(app).nextStartedService)
        click("授权并开始模拟")
        deliver()
        ui.onNodeWithText("满员，继续监测", substring = true).assertIsDisplayed()
        capture("running")
        click("暂停")
        ui.onNodeWithText("继续监测").assertIsDisplayed()
        capture("paused")
        click("停止任务")
        click("重置演示")
        ui.onNodeWithText("核对任务 · 已选 0 班").assertIsNotEnabled()
    }

    @Test fun singleAvailableClassCompletesWithoutSecondPrompt() {
        render()
        chooseTerm()
        click("城市与建筑 · 03 班")
        click("2 分钟")
        click("核对任务 · 已选 1 班")
        click("授权并开始模拟")
        deliver()
        ui.waitUntil(5_000) { ui.onAllNodesWithText("监测完成").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("已选中并核实", substring = true).assertIsDisplayed()
        capture("success")
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h640dp-night-xhdpi")
    fun compactUnknownReceiptIsFrozenAndNeverShowsSuccess() {
        render(dark = true, font = 1.1f)
        chooseTerm()
        click("羽毛球 · 02 班")
        click("5 分钟")
        click("核对任务 · 已选 1 班")
        click("授权并开始模拟")
        deliver()
        ui.waitUntil(5_000) { ui.onAllNodesWithText("安全暂停").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("安全暂停").assertIsDisplayed()
        ui.onNodeWithText("继续监测").assertDoesNotExist()
        ui.onNodeWithText("已选中并核实", substring = true).assertDoesNotExist()
        capture("uncertain-dark")
        click("停止任务")
    }

    @Test fun noNotificationPermissionProvidesNoStartButton() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        render()
        chooseTerm()
        click("工程光学 · 01 班")
        click("1 分钟")
        click("核对任务 · 已选 1 班")
        ui.onNodeWithText("授权并开始模拟").assertDoesNotExist()
        ui.onNodeWithText("允许通知").performScrollTo().assertIsDisplayed()
        assertNull(WatchDemo.display.value)
    }

    @Test fun officialPanelUsesOnlySelectedSectionChecksTermAndStartsReadOnlyService() {
        val data = ReadFixture.parse()
        val grade = SelectionRound.Grade.G2024
        SelectionStore.activate(app, data.scope.profile)
        SelectionStore.save(app, data.scope, SelectionPlan(grade))
        ui.setContent {
            KbTheme(darkTheme = false) {
                Column(Modifier.fillMaxSize().background(LocalKbColors.current.bg)) {
                    OfficialSelectionPanel(data.scope, grade, 1, Clock.fixed(ReadFixture.opening, ZoneOffset.UTC),
                        data, {}, {}, {})
                }
            }
        }
        fun show(text: String) = ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(text))
        ui.onNodeWithText("本人已选 · 1 班").assertIsDisplayed()
        ui.onNodeWithText("余量 0 / 40").assertIsDisplayed()
        ui.onNodeWithText("工程光学 · 01 班").performClick()
        capture("account-sections")
        show("1 分钟")
        ui.onNodeWithText("1 分钟").performClick()
        show("核对任务 · 已选 1 班")
        ui.onNodeWithText("核对任务 · 已选 1 班").assertIsNotEnabled()
        ui.onNodeWithText(SelectionRound.TITLE).performClick()
        ui.onNodeWithText("核对任务 · 已选 1 班").performClick()
        ui.onNodeWithText("工程光学 · 02 班").assertDoesNotExist()
        ui.onNodeWithText("授权并开始监测").assertIsDisplayed()
        assertNull(WatchJobs.display.value)
        capture("account-review")
        ui.onNode(hasText("授权并开始监测") and hasClickAction()).performClick()
        deliver()
        ui.onNodeWithText("监测中").assertIsDisplayed()
        capture("account-running")
        ui.onNodeWithText("暂停").performClick()
        ui.onNodeWithText("继续监测").assertIsDisplayed()
        ui.onNodeWithText("停止任务").performClick()
        ui.onNodeWithText("结束并清除任务").performClick()
        assertNull(WatchJobs.display.value)
    }

    @Test fun explicitOneTimeConsentPerSectionAndSyntheticSuccessfulReceipt() {
        val f = SelectionAutoFixture()
        val data = f.snapshot()
        SelectionStore.activate(app, f.scope.profile)
        SelectionStore.save(app, f.scope, SelectionPlan(f.grade))
        ui.setContent {
            KbTheme(darkTheme = false) {
                Column(Modifier.fillMaxSize().background(LocalKbColors.current.bg)) {
                    OfficialSelectionPanel(f.scope, f.grade, 1, Clock.fixed(f.now, ZoneOffset.UTC),
                        data, {}, {}, {}, automaticWatch = { context, grant ->
                            val action = OfficialAddition(grant, WatchReservations(context, false)) { f.now }
                            val session = AdditionSession { item, valid, locked ->
                                action.inspect(UsstPortal(f), f.student, item, valid, locked)
                            }
                            AutomaticWatch(grant, session, { f.now }, { f.elapsed })
                        })
                }
            }
        }
        fun show(text: String) = ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(text))
        fun pick(text: String) {
            show(text)
            ui.onNode(hasText(text) and hasClickAction()).performClick()
        }
        ui.onNodeWithText("只提醒我").assertIsDisplayed()
        pick("建筑与艺术 · 01 班")
        pick("自动加选")
        show("核对任务 · 已选 0 班")
        ui.onNodeWithText("核对任务 · 已选 0 班").assertIsNotEnabled()
        pick("建筑与艺术 · 01 班")
        pick("科学史 · 02 班")
        pick("1 分钟")
        pick(SelectionRound.TITLE)
        capture("automatic-setup")
        pick("核对任务 · 已选 2 班")
        val start = "确认授权并开始自动加选"
        show(start)
        ui.onNodeWithText(start).assertIsNotEnabled()
        pick("授权自动加选「建筑与艺术 · 01 班」一次")
        show(start)
        ui.onNodeWithText(start).assertIsNotEnabled()
        pick("授权自动加选「科学史 · 02 班」一次")
        show(start)
        ui.onNodeWithText(start).assertIsEnabled()
        capture("automatic-consent")
        assertNull(WatchJobs.display.value)
        pick(start)
        deliver()
        assertTrue(f.posts.isEmpty())
        capture("automatic-running")
        f.elapsed = 60_000
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(6))
        ui.waitForIdle()
        assertEquals(listOf("C1"), f.clicked)
        f.elapsed = 120_000
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(6))
        ui.waitForIdle()
        ui.onNodeWithText("加选已核实 2 / 2 班").assertIsDisplayed()
        assertEquals(listOf("C1","C2"), f.clicked)
        capture("automatic-done")
    }

    @Test fun actualProfileNeverExposesSimulatedCatalogOrStartsAnything() {
        render(demo = false)
        ui.onNodeWithText("官网选课").assertIsDisplayed()
        ui.onNodeWithText("余量监测").assertIsDisplayed().performClick()
        ui.onNodeWithText("打开只读查询").assertIsDisplayed()
        ui.onNodeWithText("授权并开始模拟").assertDoesNotExist()
        ui.onNodeWithText("工程光学 · 01 班").assertDoesNotExist()
        capture("account")
        assertNull(WatchDemo.display.value)
        assertNull(shadowOf(app).nextStartedService)
    }
}
