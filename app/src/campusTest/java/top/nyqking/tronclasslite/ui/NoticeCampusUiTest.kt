package top.nyqking.tronclasslite.ui

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.drawToBitmap
import java.io.File
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import top.nyqking.kb.ui.AuthorCard
import top.nyqking.kb.ui.AuthorLinks
import top.nyqking.kb.ui.KbTheme
import top.nyqking.kb.ui.LocalKbColors
import top.nyqking.tronclasslite.data.AppNotice
import top.nyqking.tronclasslite.data.CourseTones
import top.nyqking.tronclasslite.data.NoticeCenter
import top.nyqking.tronclasslite.data.NoticeFeed
import top.nyqking.tronclasslite.data.NoticeTransport

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w400dp-h860dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NoticeCampusUiTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val ctx get() = ui.activity.applicationContext
    private val detail = mutableStateOf<Long?>(null)
    private lateinit var center: NoticeCenter
    private val now = Instant.parse("2026-12-21T06:30:00Z").toEpochMilli()
    private val sample = AppNotice(
        1L, "如何查看最新课表",
        "打开「课表」后刷新，查看本周的上课时间和地点。\n\n" +
            "切换周次可以查看其他周的课程。\n\n如遇临时调课，请以学校教务系统为准。",
        "https://blog.nyqking.top/", now - 3600_000, now + 6 * 86400_000L,
    )
    private val second = sample.copy(id = 2, title = "如何调整课表配色", publishedAtMs = now - 120_000,
        body = "在设置中选择课表配色，跟随系统切换浅色或深色主题。")
    private var reply = NoticeFeed(0L, now, emptyList())
    private var offline = false
    private val fake = object : NoticeTransport {
        override fun changes() = emptyFlow<Long>()
        override suspend fun feed(): NoticeFeed {
            if (offline) throw IOException()
            return reply
        }
        override suspend fun test(code: String) = sample.copy(id = -15, title = "单机测试内容", expiresAtMs = now + 300000)
    }

    @Before fun start() {
        ctx.getSharedPreferences("public_notices", 0).edit().clear().apply()
        shadowOf(ui.activity.application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        center = NoticeCenter(ctx, fake) { now }
    }

    @After fun tearDown() { center.subscribe(false) }

    private fun inbox(dark: Boolean = false, font: Float = 1f) {
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, font)) {
                TronClassLiteTheme(if (dark) "dark" else "light", CourseTones()) {
                    KbTheme(darkTheme = dark) {
                        NoticeScreen(center, detail.value, { detail.value = it }, 1) { detail.value = null }
                    }
                }
            }
        }
    }

    private fun seed() = runBlocking {
        center.subscribe(true)
        center.refresh()
        reply = NoticeFeed(2, now, listOf(second, sample))
        center.refresh()
    }

    private fun shot(label: String) {
        val file = File(System.getProperty("campus.artifacts"), "notice-$label.png")
        file.parentFile?.mkdirs()
        val bitmap = ui.runOnIdle { ui.activity.window.decorView.drawToBitmap() }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun foregroundPopupDefersForBusyScreensAndKeepsPerItemChoicesAcrossRestart() {
        val front = mutableStateOf(false)
        val safe = mutableStateOf(false)
        seed()
        ui.setContent {
            TronClassLiteTheme("light", CourseTones()) {
                ForegroundNotice(center, center.inbox.collectAsState().value, front.value, safe.value) {
                    detail.value = it
                }
            }
        }
        fun advance() {
            ui.waitForIdle()
            ui.mainClock.advanceTimeBy(800)
            ui.waitForIdle()
        }
        advance()
        ui.onNodeWithText("暂时关闭").assertDoesNotExist()
        ui.runOnIdle { front.value = true }
        advance()
        ui.onNodeWithText("暂时关闭").assertDoesNotExist()
        ui.runOnIdle { safe.value = true }
        advance()
        ui.onNodeWithText(second.title).assertIsDisplayed()
        val bitmap = ui.runOnIdle {
            checkNotNull(org.robolectric.shadows.ShadowDialog.getLatestDialog().window).decorView.drawToBitmap()
        }
        File(System.getProperty("campus.artifacts"), "notice-popup.png").apply {
            parentFile?.mkdirs()
            outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        ui.onNodeWithText("暂时关闭").performClick()
        runBlocking { center.refresh() }
        advance()
        ui.onNodeWithText("暂时关闭").assertDoesNotExist()
        assertEquals(setOf(1L, 2L), center.inbox.value.unread)
        fun returnToApp() {
            ui.runOnIdle { front.value = false }
            advance()
            ui.runOnIdle { front.value = true }
            advance()
        }
        returnToApp()
        ui.onNodeWithText(second.title).assertIsDisplayed()
        ui.onNodeWithText("本条不再显示").performClick()
        val restarted = NoticeCenter(ctx, fake) { now }
        assertEquals(setOf(2L), restarted.inbox.value.muted)
        assertEquals(2, restarted.inbox.value.items.size)
        assertEquals(sample, restarted.popup(0))
        returnToApp()
        ui.onNodeWithText(sample.title).assertIsDisplayed()
        ui.onNodeWithText("查看详情").performClick()
        assertEquals(1L, detail.value)
        ui.runOnIdle { center.subscribe(false) }
        advance()
        assertTrue(NoticeCenter(ctx, fake) { now }.inbox.value.muted.isEmpty())
    }

    @Test fun optInReadLinkAllReadAndUnsubscribe() {
        inbox()
        ui.onNodeWithText("订阅应用通知").assertIsDisplayed()
        ui.onNodeWithContentDescription("应用通知系统提醒").assertDoesNotExist()
        shot("consent")
        ui.onNodeWithText("订阅应用通知").performClick()
        ui.onNodeWithContentDescription("应用通知系统提醒").assertIsOff().performClick().assertIsOn()
        seed()
        ui.onNodeWithText("最近消息 · 2 未读").assertIsDisplayed()
        shot("list")
        ui.onNodeWithText(sample.title).performClick()
        ui.onNodeWithText("应用通知").assertIsDisplayed()
        assertEquals(setOf(2L), center.inbox.value.unread)
        shot("detail")
        ui.onNodeWithText("打开 blog.nyqking.top").performClick()
        val link = shadowOf(ui.activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, link.action)
        assertEquals("https://blog.nyqking.top/", link.dataString)
        ui.onNodeWithContentDescription("返回消息列表").performClick()
        ui.onNodeWithText("全部已读").performClick()
        ui.onNodeWithText("全部已读").assertDoesNotExist()
        ui.onNodeWithText("退订").performClick()
        ui.onNodeWithText("停止订阅").performClick()
        ui.onNodeWithText("订阅应用通知").assertIsDisplayed()
        assertFalse(center.inbox.value.subscribed)
        assertTrue(center.inbox.value.items.isEmpty())
    }

    @Test fun enteringATestCodeOnlyOpensItsOwnSample() {
        center.subscribe(true)
        inbox()
        ui.onNodeWithText("输入测试码").performClick()
        ui.onNodeWithTag("trial-code").performTextInput("a".repeat(24))
        ui.onNodeWithText("查看测试消息").performClick()
        ui.onNodeWithText("测试消息").assertIsDisplayed()
        ui.onNodeWithText("单机测试内容").assertIsDisplayed()
        assertEquals(-1L, center.inbox.value.revision)
        assertTrue(center.inbox.value.unread.isEmpty())
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h600dp-night-xhdpi")
    fun offlineCompactDarkAndWithdrawalWhileReading() {
        seed()
        offline = true
        runBlocking { center.refresh() }
        inbox(dark = true, font = 1.12f)
        ui.onNodeWithText("暂时无法更新", substring = true).assertIsDisplayed()
        shot("compact-dark")
        ui.onNodeWithTag("notice-list").performScrollToNode(hasText(sample.title))
        ui.onNodeWithText(sample.title).performClick()
        ui.onNodeWithText("应用通知").assertIsDisplayed()
        shot("detail-dark")
        offline = false
        reply = NoticeFeed(3, now, emptyList())
        runBlocking { center.refresh() }
        ui.onNodeWithText("这条消息已到期或撤回。").assertIsDisplayed()
        ui.onNodeWithText(sample.title).assertDoesNotExist()
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h600dp-night-xhdpi")
    fun authorCardLinksAndCopyAreReachableOnCompactDarkLayout() {
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, 1.2f)) {
                KbTheme(darkTheme = true) {
                    Column(Modifier.fillMaxSize().background(LocalKbColors.current.surface).padding(16.dp)) {
                        AuthorCard()
                    }
                }
            }
        }
        ui.onNodeWithText("Kieran Nie").assertIsDisplayed()
        ui.onNodeWithText("博客").performClick()
        assertEquals(AuthorLinks.BLOG, shadowOf(ui.activity).nextStartedActivity.dataString)
        ui.onNodeWithText("作品集").performClick()
        assertEquals(AuthorLinks.PROJECTS, shadowOf(ui.activity).nextStartedActivity.dataString)
        ui.onNodeWithText(AuthorLinks.EMAIL).performClick()
        val email = shadowOf(ui.activity).nextStartedActivity
        assertEquals(Intent.ACTION_SENDTO, email.action)
        assertEquals("mailto:" + AuthorLinks.EMAIL, email.dataString)
        ui.onNodeWithText("复制邮箱").performClick()
        ui.onNodeWithText("已复制作者邮箱").assertIsDisplayed()
        assertEquals(AuthorLinks.EMAIL, ctx.getSystemService(ClipboardManager::class.java)!!.primaryClip!!.getItemAt(0).text)
        shot("author-dark")
    }
}
