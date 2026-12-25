package top.nyqking.kb.ui

import android.Manifest
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.core.view.drawToBitmap
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import top.nyqking.kb.Candidate
import top.nyqking.kb.ChosenSection
import top.nyqking.kb.CoursePart
import top.nyqking.kb.CourseSlot
import top.nyqking.kb.Meeting
import top.nyqking.kb.OfficialRoster
import top.nyqking.kb.SelectionCategory
import top.nyqking.kb.SelectionPlan
import top.nyqking.kb.SelectionRound
import top.nyqking.kb.SelectionScope
import top.nyqking.kb.SelectionStore
import top.nyqking.kb.TeachingClass
import top.nyqking.kb.UsstPortal
import top.nyqking.kb.WeekPattern

/** 固定时刻、合成教学班和本机 Shadow WebView，无校方请求。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w400dp-h860dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SelectionCampusUiTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val ctx get() = ui.activity.applicationContext
    private val scope = SelectionScope("c".repeat(64))
    private val opening = Instant.parse("2026-12-22T04:30:00Z")
    private val sample = SelectionPlan(SelectionRound.Grade.G2024, listOf(
        Candidate(TeachingClass("工程光学", "OPT101", "01 班", "林老师", SelectionCategory.MAJOR, 350,
            meetings = listOf(Meeting(CourseSlot(1, 1, 2), (1..16).toSet(), "教学楼 A"),
                Meeting(CourseSlot(3, 6, 7), WeekPattern.ODD.filter(1..16), "实验楼 B"))), favorite = true, planned = true),
        Candidate(TeachingClass("大学物理", "PHY202", "02 班", "任老师", SelectionCategory.GENERAL, 250,
            meetings = listOf(Meeting(CourseSlot(1, 2, 3), (1..8).toSet(), "教学楼 C"))), planned = true),
        Candidate(TeachingClass("程序设计", "CS105", "03 班", "周老师", SelectionCategory.MAJOR, 300,
            meetings = listOf(Meeting(CourseSlot(2, 3, 4), (1..16).toSet(), "教学楼 D"))), planned = true),
        Candidate(TeachingClass("工程实训", "LAB03", "实训班", "许老师", SelectionCategory.OTHER, 100,
            part = CoursePart.SHORT, meetings = listOf(Meeting(CourseSlot(5, 1, 4), setOf(19, 20)))), planned = true),
        Candidate(TeachingClass("工程光学", "OPT101", "05 班", "严老师", SelectionCategory.MAJOR, 350)),
    ))

    @Before fun prepare() {
        SelectionStore.activate(ctx, scope.profile)
        shadowOf(ui.activity.application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @After fun clear() { SelectionStore.detach(ctx, true) }
    private fun stored() = checkNotNull(SelectionStore.read(ctx, scope))

    private fun render(
        plan: SelectionPlan = sample, now: Instant = opening.minusSeconds(3723),
        dark: Boolean = false, font: Float = 1f, offline: Boolean = false,
        roster: () -> OfficialRoster = { OfficialRoster(emptyList(), open = true) },
    ) {
        SelectionStore.save(ctx, scope, plan)
        val clock = Clock.fixed(now, ZoneId.of("America/New_York"))
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, font)) {
                KbTheme(darkTheme = dark) {
                    SelectionScreen(scope, demo = false, offline, foreground = true, resumeCount = 1, clock = clock,
                        readRoster = { _, _ -> roster() }) {}
                }
            }
        }
    }

    private fun capture(tag: String) {
        val file = File(System.getProperty("campus.artifacts"), "selection-$tag.png")
        file.parentFile?.mkdirs()
        val bitmap = ui.runOnIdle { ui.activity.window.decorView.drawToBitmap() }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun reveal(text: String) {
        ui.onNodeWithTag("selection-list").performScrollToNode(hasText(text))
    }

    @Test fun countdownGradeReminderAndOfficialLinks() {
        render(SelectionPlan())
        ui.onNodeWithText("2024 级").performClick()
        ui.onNodeWithText("01:02:03").assertIsDisplayed()
        ui.onNodeWithText("12 月 22 日 12:30").assertIsDisplayed()
        ui.onNodeWithContentDescription("开选提醒").assertIsOff().performClick().assertIsOn()
        assertEquals(opening, SelectionStore.reminder(ctx, scope))
        capture("opening")
        ui.onNodeWithText("2024 级 · 切换").performClick()
        ui.onNodeWithText("2026 级").performClick()
        assertNull(SelectionStore.reminder(ctx, scope))
        assertEquals(SelectionRound.Grade.G2026, stored().grade)
        ui.onNodeWithText("培养计划").performClick()
        ui.onNodeWithText("教学计划执行查看", substring = true).assertIsDisplayed()
        ui.onNodeWithText("校方通知").performClick()
        assertEquals(SelectionRound.NOTICE, shadowOf(ui.activity).nextStartedActivity.dataString)
        ui.onNodeWithText("操作指南").performClick()
        assertEquals(SelectionRound.GUIDE, shadowOf(ui.activity).nextStartedActivity.dataString)
    }

    private val enrolled = OfficialRoster(listOf("工程光学", "大学物理", "程序设计", "工程实训", "科学史").mapIndexed { i, name ->
        ChosenSection("C$i", "J$i", "$name · 0$i 班", "星期${"一二三四五"[i]}第3-4节{1-16周}", 200 + 50 * i, "2200012$i",
            name, "$name-0$i", "林老师", "一教 10$i")
    }, open = true)

    @Test fun chosenCoursesLoadWithoutAnyTapAndRefreshKeepsThemOnFailure() {
        var failure: Exception? = null
        var reads = 0
        render(roster = { reads++; failure?.let { throw OfficialRoster.Failure("LIST", it) }; enrolled })
        ui.waitForIdle()
        ui.onNodeWithText("官网已选 · 5 个教学班").assertIsDisplayed()
        ui.onNodeWithText("共 15 学分").assertIsDisplayed()
        ui.onNodeWithText("星期一第3-4节{1-16周} · 一教 100").assertIsDisplayed()
        assertEquals(0, ui.onAllNodesWithText("科学史").fetchSemanticsNodes().size)
        capture("official-roster")
        ui.onNodeWithText("展开全部 5 个").performClick()
        ui.onNodeWithText("科学史").assertExists()
        ui.onNodeWithText("收起").performClick()
        failure = java.net.SocketTimeoutException()
        ui.onNodeWithText("刷新").performClick()
        ui.waitForIdle()
        assertEquals(2, reads)
        ui.onNodeWithText("诊断码 XK-LIST-NET").assertIsDisplayed()
        ui.onNodeWithText("官网已选 · 5 个教学班").assertIsDisplayed()
    }

    @Test fun expiredSchoolLoginOffersSignInInsteadOfAnEmptyList() {
        render(dark = true, roster = { throw OfficialRoster.Failure("ACCOUNT", UsstPortal.SignInRequired()) })
        ui.waitForIdle()
        ui.onNodeWithText("教务登录已失效，请重新登录学校账号。").assertIsDisplayed()
        assertEquals(0, ui.onAllNodesWithText("官网返回的已选列表为空。").fetchSemanticsNodes().size)
        capture("official-roster-login")
        ui.onNodeWithText("重新登录").performClick()
        ui.onNodeWithText("校方自主选课").assertExists()
    }

    @Test fun addMultipleTimesEditAndDeleteInOneLocalList() {
        render(SelectionPlan(SelectionRound.Grade.G2025))
        reveal("手动添加")
        ui.onNodeWithText("手动添加").performClick()
        ui.onNodeWithText("保存").performClick()
        ui.onNodeWithText("请填写课程名称").assertIsDisplayed()
        ui.onNodeWithTag("entry-name").performTextInput("工程设计")
        ui.onNodeWithTag("entry-teacher").performTextInput("陈老师")
        ui.onNodeWithTag("entry-credits").performTextInput("2.5")
        ui.onNodeWithText("通识").performClick()
        ui.onNodeWithContentDescription("同时加入预排").performClick()
        ui.onNodeWithText("添加时段").performScrollTo().performClick()
        ui.onNodeWithContentDescription("周三").performScrollTo().performClick()
        ui.onNodeWithContentDescription("第 3 节").performClick()
        ui.onNodeWithContentDescription("第 4 节").performClick()
        ui.onNodeWithText("单周").performScrollTo().performClick()
        ui.onNodeWithText("添加时段").performScrollTo().performClick()
        ui.onNodeWithText("双周").performScrollTo().performClick()
        ui.onNodeWithTag("entry-room").performScrollTo().performTextInput("实训楼")
        capture("editor")
        ui.onNodeWithText("保存").performClick()
        ui.waitForIdle()
        val saved = stored().planned.single()
        assertEquals(250, saved.course.credits)
        assertEquals(CourseSlot(3, 3, 4), saved.course.meetings[0].slot)
        assertEquals(WeekPattern.EVEN.filter(1..16), saved.course.meetings[1].weeks)
        reveal("工程设计")
        ui.onNodeWithContentDescription("收藏工程设计 · 陈老师").performClick()
        ui.onNodeWithText("收藏").performClick()
        ui.onNodeWithText("移出预排").performClick()
        ui.onNodeWithText("编辑").performClick()
        ui.onNodeWithTag("entry-code").performTextInput("ABC")
        ui.onNodeWithText("保存").performClick()
        ui.waitForIdle()
        assertTrue(stored().planned.isEmpty())
        assertEquals("ABC", stored().candidates.single().course.code)
        ui.onNodeWithText("编辑").performClick()
        ui.onNodeWithText("删除教学班").performScrollTo().performClick()
        ui.onNodeWithText("删除").performClick()
        ui.waitForIdle()
        assertTrue(stored().candidates.isEmpty())
    }

    @Test fun filtersConflictSwapAndGridAreLocal() {
        render()
        capture("list")
        reveal("编辑")
        ui.onNodeWithText("与「大学物理 · 02 班」时间冲突", substring = true).assertIsDisplayed()
        capture("conflict")
        reveal("只看预排")
        ui.onNodeWithTag("selection-query").performTextInput("OPT101")
        ui.onNodeWithText("通识").performClick()
        ui.onNodeWithText("没有符合条件的教学班").assertExists()
        ui.onNodeWithText("清除筛选").performClick()
        ui.onNodeWithTag("selection-query").performTextInput("严老师")
        reveal("换为此班")
        ui.onNodeWithText("换为此班").performClick()
        ui.onNodeWithText("确认换班").performClick()
        ui.waitForIdle()
        assertEquals("05 班", stored().planned.single { it.course.code == "OPT101" }.course.section)
        ui.onNodeWithText("预排课表").performClick()
        ui.onNodeWithText("短学期 19–20 周").performClick()
        ui.onNodeWithText("第 19 周").assertIsDisplayed()
        ui.onNodeWithContentDescription("下一周").performClick()
        ui.onNodeWithText("第 20 周").assertIsDisplayed()
        capture("short")
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h600dp-night-xhdpi")
    fun compactDarkGridAndOffline() {
        render(now = Instant.parse("2026-12-22T15:30:00Z"), dark = true, font = 1.12f, offline = true)
        ui.onNodeWithText("夜间仅可查询和退课").assertIsDisplayed()
        ui.onNodeWithText("官网选课").assertDoesNotExist()
        capture("compact-dark")
        ui.onNodeWithText("预排课表").performClick()
        ui.onNodeWithText("第 1 周").assertIsDisplayed()
        ui.onNodeWithText("1 组时间冲突").assertIsDisplayed()
        capture("week-dark")
        ui.onNodeWithContentDescription("添加预排").performClick()
        ui.onNodeWithText("添加教学班").assertIsDisplayed()
        capture("add-dark")
    }

    @Test fun officialNavigationOnlyAfterTapAndNoAutomaticReentry() {
        render(now = opening)
        ui.onNodeWithText("按通知可选").assertIsDisplayed()
        ui.onNodeWithText("官网选课").performClick()
        ui.onNodeWithText("校方自主选课").assertIsDisplayed()
        fun find(v: View): WebView? = when (v) {
            is WebView -> v
            is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) }
            else -> null
        }
        ui.runOnIdle {
            val web = checkNotNull(find(checkNotNull(ShadowDialog.getLatestDialog().window).decorView))
            assertEquals(UsstPortal.Service.ACADEMIC.entry, shadowOf(web).lastLoadedUrl)
            val home = "${UsstPortal.JWGL}/jwglxt/xtgl/index_initMenu.html"
            web.loadUrl(home)
            web.webViewClient.onPageFinished(web, home)
            assertEquals(SelectionRound.ENTRY, shadowOf(web).lastLoadedUrl)
            web.loadUrl(home)
            web.webViewClient.onPageFinished(web, home)
            assertEquals(home, shadowOf(web).lastLoadedUrl)
        }
        ui.onNodeWithText("关闭").performClick()
        assertEquals(sample, stored())
    }

    @Test fun expiredRoundProvidesNoFalseAlarmAndLargeFontStillReachesList() {
        render(now = Instant.parse("2027-12-22T04:30:00Z"), font = 1.35f)
        ui.onNodeWithText("第一轮已结束").assertIsDisplayed()
        ui.onNodeWithContentDescription("开选提醒").assertDoesNotExist()
        reveal("手动添加")
        ui.onNodeWithText("手动添加").assertIsDisplayed()
        capture("expired")
    }
}
