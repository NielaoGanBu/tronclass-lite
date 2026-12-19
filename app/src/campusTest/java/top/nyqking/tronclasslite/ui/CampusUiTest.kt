package top.nyqking.tronclasslite.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.Density
import androidx.core.view.drawToBitmap
import java.io.File
import java.time.Instant
import kotlinx.coroutines.Job
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import top.nyqking.kb.ScheduleStore
import top.nyqking.tronclasslite.data.Course
import top.nyqking.tronclasslite.data.CourseHubData
import top.nyqking.tronclasslite.data.CourseStats
import top.nyqking.tronclasslite.data.HomeSnapshot
import top.nyqking.tronclasslite.data.RollcallItem
import top.nyqking.tronclasslite.data.RollcallKind
import top.nyqking.tronclasslite.data.Store
import top.nyqking.tronclasslite.data.TodoItem
import top.nyqking.tronclasslite.data.UserInfo

/** API 35 真正渲染 Compose 和合并后的资源，不需要学校账号或联网。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w400dp-h860dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CampusUiTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun singleSchoolLoginWithNoSecondLauncherOrPasswordField() {
        val state = AppState(Store(ui.activity.applicationContext))
        try {
            state.booting = false
            ui.setContent { ClassroomContent(state) }
            ui.awaitText("上理助手")
            ui.onNodeWithText("学校统一登录").assertIsDisplayed()
            ui.onNodeWithText("打开课表").assertDoesNotExist()
            ui.onNodeWithText("登录畅课").assertDoesNotExist()
            ui.onAllNodes(hasSetTextAction()).assertCountEquals(0)
            ui.capture("welcome")
            ui.onNodeWithText("学校统一登录").performClick()
            ui.awaitText("学校统一身份认证")
            assertEquals(null, shadowOf(ui.activity).nextStartedActivity)
        } finally {
            ui.runOnIdle { state.dispose() }
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h568dp-night-xhdpi")
    fun compactNightLayoutKeepsUnifiedLoginReachable() {
        val state = AppState(Store(ui.activity.applicationContext))
        try {
            state.booting = false
            state.themeMode = "dark"
            ui.setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f, 1.35f)) { ClassroomContent(state) }
            }
            ui.awaitText("学校统一登录")
            ui.onNodeWithText("学校统一登录").performScrollTo().assertIsDisplayed()
            ui.onNodeWithText("打开课表").assertDoesNotExist()
            ui.capture("compact-dark")
        } finally {
            ui.runOnIdle { state.dispose() }
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h600dp-xhdpi")
    fun classroomHeaderAtLargeFontScale() {
        val context = ui.activity.applicationContext
        val state = AppState(Store(context), HomeSnapshot(courses = listOf(Course(8, "材料力学")))).apply {
            booting = false
            user = UserInfo(1, "示例同学")
            tab = LiteTab.Courses
        }
        try {
            ui.setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f, 1.3f)) { ClassroomContent(state) }
            }
            ui.tab("课表").assertIsDisplayed()
            ui.onNodeWithContentDescription("扫一扫").assertIsDisplayed()
            ui.onNodeWithContentDescription("刷新").assertIsDisplayed()
            ui.onNodeWithContentDescription("设置").assertIsDisplayed()
            ui.capture("compact-courses")
        } finally {
            ui.runOnIdle { state.dispose() }
        }
    }

    @Test
    fun listHeroSurvivesFastResponseAndRefresh() = verifyCourseTransition(grid = false, failure = false)

    @Test
    fun gridHeroSurvivesFailureRetryAndRefresh() = verifyCourseTransition(grid = true, failure = true)

    private fun verifyCourseTransition(grid: Boolean, failure: Boolean) {
        val context = ui.activity.applicationContext
        val course = Course(43, "工程光学", "工程光学基础与应用", "OPT-101", "光电学院", listOf("示例教师"))
        val state = AppState(Store(context), HomeSnapshot(courses = listOf(course))).apply {
            booting = false
            user = UserInfo(1, "演示同学")
            tab = LiteTab.Courses
        }
        context.getSharedPreferences("course_view", 0).edit().putBoolean("grid", grid).apply()
        val pending = Job()
        val page = state.browsing.page(course).also {
            it.loading = true
            it.request = pending // 拦住首次加载，以固定的动画时间模拟返回，完全不访问教务或畅课。
        }
        val prefix = if (grid) "grid" else "list"
        try {
            ui.setContent { ClassroomContent(state) }
            ui.tab("课表").assertIsDisplayed()
            ui.capture("$prefix-courses")
            ui.mainClock.autoAdvance = false
            if (grid) ui.onNodeWithContentDescription(course.fullName).performClick()
            else ui.onNodeWithText(course.name).performClick()
            ui.mainClock.advanceTimeBy(176)
            assertEquals(grid, (state.currentRoute as Route.CoursePage).originGrid)
            fun hero() = ui.onNodeWithText(course.department, useUnmergedTree = true).fetchSemanticsNode()
            val id = hero().id
            // 固定蓝色样本（课程 43），取标题与进度环之间的一小块背景。节点在但共享层
            // 被空裁切的帧也必须报错。每帧复用位图，避免测试本身放大分配和回收开销。
            val frame = Bitmap.createBitmap(800, 1720, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(frame)
            val samples = mutableListOf("time_ms,red,green,blue")
            fun advanceAndCheck(frames: Int) {
                repeat(frames) {
                    ui.mainClock.advanceTimeByFrame()
                    assertEquals(id, hero().id)
                    val color = ui.runOnIdle {
                        frame.eraseColor(Color.TRANSPARENT)
                        ui.activity.window.decorView.draw(canvas)
                        frame.getPixel(490, 300)
                    }
                    samples += "${ui.mainClock.currentTime},${Color.red(color)},${Color.green(color)},${Color.blue(color)}"
                    // 记录之前能复现空白的交接帧，便于人工对照。
                    if (samples.size == 30) {
                        File(System.getProperty("campus.artifacts"), "$prefix-sample-${samples.size}.png").outputStream().use {
                            frame.compress(Bitmap.CompressFormat.PNG, 100, it)
                        }
                    }
                }
            }
            ui.capture("$prefix-enter")
            if (failure) {
                ui.runOnIdle { page.error = "离线"; page.loading = false }
                advanceAndCheck(4)
                ui.onNodeWithText("重试").assertIsDisplayed()
                assertEquals(id, hero().id)
                ui.runOnIdle { page.error = null; page.loading = true }
                advanceAndCheck(3)
                assertEquals(id, hero().id)
            }
            ui.runOnIdle {
                page.hub = CourseHubData(stats = CourseStats(completeness = 78))
                page.loading = false
            }
            advanceAndCheck(2)
            assertEquals(id, hero().id)
            ui.capture("$prefix-arrived")
            advanceAndCheck(40)
            File(System.getProperty("campus.artifacts"), "$prefix-frames.csv")
                .writeText(samples.joinToString("\n", postfix = "\n"))
            frame.recycle()
            samples.drop(1).forEach { sample ->
                val (_, red, _, blue) = sample.split(',').map(String::toInt)
                assertTrue("共享头图缺帧 $sample", blue - red > 16)
            }
            val settled = hero().boundsInRoot
            assertEquals(id, hero().id)
            ui.capture("$prefix-loaded")
            ui.runOnIdle { page.loading = true }
            ui.mainClock.advanceTimeBy(120)
            assertEquals(id, hero().id)
            assertEquals(settled, hero().boundsInRoot)
            ui.runOnIdle {
                page.hub = CourseHubData(stats = CourseStats(completeness = 83))
                page.loading = false
            }
            ui.mainClock.advanceTimeBy(480)
            assertEquals(id, hero().id)
            assertEquals(settled, hero().boundsInRoot)
            ui.onNodeWithText("83%").assertIsDisplayed()
            if (grid) {
                ui.onRoot().performTouchInput { swipe(Offset(4f, 480f), Offset(580f, 480f), 260) }
            } else {
                ui.onNodeWithContentDescription("返回").performClick()
            }
            ui.mainClock.advanceTimeBy(1200)
            assertEquals(Route.Home, state.currentRoute)
        } finally {
            ui.mainClock.autoAdvance = true
            pending.cancel()
            ui.runOnIdle { state.dispose() }
        }
    }
}

private val tabRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

private fun AndroidComposeTestRule<*, *>.tab(label: String) = onNode(hasText(label) and tabRole)

private fun AndroidComposeTestRule<*, *>.capture(name: String) {
    val output = File(System.getProperty("campus.artifacts"), "$name.png")
    output.parentFile?.mkdirs()
    val bitmap = runOnIdle { activity.window.decorView.drawToBitmap() }
    output.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}

private fun AndroidComposeTestRule<*, *>.awaitText(text: String) {
    waitUntil(timeoutMillis = 12_000) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w400dp-h860dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScheduleCampusUiTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private lateinit var state: AppState
    private val request = mutableStateOf<LiteTab?>(null)

    @Before fun startUnifiedHome() {
        val courses = listOf(
            Course(43, "工程光学", "工程光学基础与应用", "OPT-101", "光电学院", listOf("陈老师")),
            Course(62, "大学物理", "大学物理 A", "PHY-201", "理学院", listOf("许老师")),
            Course(37, "机械制图", "机械制图", "ME-302", "机械工程学院", listOf("赵老师")),
            Course(91, "程序设计基础", "程序设计基础", "CS-101", "计算机学院", listOf("张老师")),
            Course(56, "大学英语", "大学英语", "EN-210", "外语学院", listOf("林老师")),
        )
        val homework = listOf(
            TodoItem(1, "光路分析实验报告", courseId = 43, courseName = "工程光学", endTime = Instant.now().plusSeconds(43_200).toString()),
            TodoItem(2, "第四章习题", courseId = 62, courseName = "大学物理", endTime = Instant.now().plusSeconds(172_800).toString()),
        )
        state = AppState(Store(ui.activity.applicationContext), HomeSnapshot(courses = courses, todos = homework))
            .apply { booting = false }
        ui.setContent { ClassroomContent(state, requestedPage = request.value, onPageHandled = { request.value = null }) }
        ui.awaitText("学校统一登录")
    }

    @After fun releaseState() {
        ui.runOnIdle { state.dispose() }
    }

    private fun loadDemo(signedIn: Boolean = true) {
        ui.onNodeWithContentDescription("更多选项").performClick()
        ui.onNodeWithText("加载演示数据").performClick()
        ui.awaitText("课表")
        if (signedIn) {
            ui.runOnIdle {
                state.store.activate(state.store.sessionEpoch.capture(), 1)
                state.user = UserInfo(1, "演示同学")
                state.rollcalls = listOf(
                    RollcallItem(1, 43, "工程光学", "课堂签到", RollcallKind.NUMBER, status = "in_progress"),
                    RollcallItem(2, 62, "大学物理", "课堂签到", RollcallKind.QR, status = "on_call"),
                )
                state.hasLoadedRollcalls = true
            }
        }
        ui.tab("今天").assertIsSelected()
    }

    private fun openTool(label: String) {
        loadDemo()
        ui.tab("工具").performClick()
        ui.onNode(hasText(label) and hasClickAction()).performScrollTo().performClick()
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h600dp-night-xhdpi")
    fun compactDarkSchedule() {
        loadDemo()
        ui.onNodeWithContentDescription("返回畅课").assertDoesNotExist()
        ui.capture("compact-today")
        ui.tab("课表").performClick()
        ui.onNodeWithContentDescription("手动加课").assertIsDisplayed()
        ui.capture("compact-week")
        ui.tab("工具").performClick()
        ui.onRoot().performTouchInput { swipe(Offset(280f, 910f), Offset(280f, 180f), 300) }
        ui.onNodeWithText("放假与调休").assertIsDisplayed()
        ui.capture("compact-tools")
    }

    @Test fun sharedPagerSupportsSwipesAndAllSixTabs() {
        loadDemo()
        for (name in listOf("今天", "课表", "签到", "作业", "课程", "工具")) ui.tab(name).assertIsDisplayed()
        ui.onNodeWithText("课堂签到").assertIsDisplayed()
        ui.onNodeWithText("畅课作业").assertIsDisplayed()
        ui.onRoot().performTouchInput { swipeLeft() }
        ui.tab("课表").assertIsSelected()
        ui.onRoot().performTouchInput { swipeRight() }
        ui.tab("今天").assertIsSelected()
        for (name in listOf("签到", "作业", "课程", "工具", "课表", "今天")) {
            ui.tab(name).performClick()
            ui.tab(name).assertIsSelected()
            ui.onAllNodesWithContentDescription("设置").assertCountEquals(1)
        }
        assertEquals(null, shadowOf(ui.activity).nextStartedActivity)
    }

    @Test fun dockDragSummaryAndWidgetRequestsShareOnePager() {
        loadDemo()
        ui.onNodeWithText("2 项待交").assertIsDisplayed()
        ui.onNodeWithText("1 项进行中").assertIsDisplayed()
        ui.onNodeWithText("畅课作业").performClick()
        ui.tab("作业").assertIsSelected()
        ui.capture("home-tasks")
        ui.runOnIdle { request.value = LiteTab.Schedule }
        ui.tab("课表").assertIsSelected()
        assertEquals(null, request.value)
        ui.runOnIdle { request.value = LiteTab.Today }
        ui.tab("今天").assertIsSelected()
        ui.onNodeWithText("课堂签到").performClick()
        ui.tab("签到").assertIsSelected()
        ui.capture("home-rollcall")
        ui.tab("课程").performClick()
        ui.tab("课程").assertIsSelected()
        ui.onNodeWithText("工程光学").assertIsDisplayed()
        ui.capture("home-courses")
        val from = ui.tab("课程").fetchSemanticsNode().boundsInRoot.center
        val to = ui.tab("课表").fetchSemanticsNode().boundsInRoot.center
        ui.onRoot().performTouchInput { swipe(from, to, 300) }
        ui.tab("课表").assertIsSelected()
        assertEquals(null, shadowOf(ui.activity).nextStartedActivity)
    }

    @Test fun rapidChangesKeepFinalPageAndSharedToolbar() {
        loadDemo()
        ui.mainClock.autoAdvance = false
        try {
            for (name in listOf("课程", "工具", "签到", "课表")) {
                ui.tab(name).performClick()
                ui.mainClock.advanceTimeBy(48)
            }
            ui.mainClock.advanceTimeBy(1000)
            ui.tab("课表").assertIsSelected()
            assertEquals(LiteTab.Schedule, state.tab)
            ui.onAllNodesWithContentDescription("设置").assertCountEquals(1)
        } finally {
            ui.mainClock.autoAdvance = true
        }
    }

    @Test fun commonThemeAppliesAcrossAllTabs() {
        loadDemo()
        ui.onNodeWithContentDescription("设置").performClick()
        ui.onNodeWithText("纯黑").performScrollTo().performClick()
        ui.waitForIdle()
        assertEquals("oled", state.themeMode)
        assertEquals("oled", top.nyqking.kb.AppearanceStore.load(ui.activity).themeMode.name.lowercase())
        ui.onNodeWithText("关于与开源许可").performScrollTo().performClick()
        ui.onNodeWithText("NielaoGanBu/course-schedule").assertIsDisplayed()
        ui.onNodeWithText("MIT License", substring = true).assertIsDisplayed()
    }

    @Test fun offlineTabsDoNotExposeClassroomData() {
        loadDemo(signedIn = false)
        ui.tab("课程").performClick()
        ui.onNodeWithText("课程需要学校会话").assertIsDisplayed()
        ui.onNodeWithText("学校统一登录").assertIsDisplayed()
        ui.tab("课表").performClick()
        ui.onNodeWithContentDescription("手动加课").assertIsDisplayed()
    }

    @Test fun reminderSettingsAreReachable() {
        loadDemo()
        ui.onNodeWithContentDescription("上课提醒未开启").performClick()
        ui.onNodeWithText("上课通知提醒").assertIsDisplayed()
        ui.onNodeWithText("系统通知权限未开启 · 点此前往设置").assertIsDisplayed()
        ui.onNodeWithText("上课自动勿扰").assertDoesNotExist()
    }

    @Test fun remindersWithNotificationPermission() {
        shadowOf(ui.activity.application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        loadDemo()
        ui.onNodeWithContentDescription("上课提醒未开启").performClick()
        ui.onNodeWithText("实时进度与实况胶囊").assertIsDisplayed()
        ui.onNodeWithText("上课自动勿扰").performScrollTo().assertIsDisplayed()
    }

    @Test fun addCoursePanelAndDetails() {
        loadDemo()
        ui.tab("课表").performClick()
        ui.onNodeWithContentDescription("手动加课").performClick()
        ui.onNodeWithText("添加到课表").assertIsDisplayed()
        ui.onNodeWithText("更多选项").assertIsDisplayed()
    }

    @Test fun scheduleOpensClassroomAndReturnsToTheSameWeek() {
        loadDemo()
        val course = state.courses.single { it.id == 62L }
        ui.runOnIdle { state.browsing.page(course).hub = CourseHubData(stats = CourseStats(completeness = 70)) }
        ui.tab("课表").performClick()
        ui.onNodeWithContentDescription("下一周").performClick()
        ui.onNodeWithText("大学物理").performClick()
        ui.onNodeWithText("查看课程与课件").performClick()
        ui.onNodeWithText("70%").assertIsDisplayed()
        ui.onNodeWithText("章节课件").assertIsDisplayed()
        ui.onNodeWithContentDescription("返回").performClick()
        ui.tab("课表").assertIsSelected()
        ui.onNodeWithText("回本周").assertIsDisplayed()
    }

    @Test fun openCourseAdjustment() {
        loadDemo()
        ui.tab("课表").performClick()
        ui.onNodeWithText("大学物理").performClick()
        ui.onNodeWithText("临时调课 / 改教室", substring = true).performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("临时调课 / 改教室", substring = true).performClick()
        ui.onNodeWithText("保存临时调整").performScrollTo().assertIsDisplayed()
    }

    @Test fun restoreIsAvailableBeforeLogin() {
        ui.onNodeWithContentDescription("更多选项").performClick()
        ui.onNodeWithText("从本地备份恢复").performClick()
        ui.onNodeWithText("从备份文件恢复").assertIsDisplayed()
        ui.onNodeWithText("发送给新手机").assertDoesNotExist()
    }

    @Test fun readsLocalGradesAndGpa() {
        openTool("成绩与 GPA")
        ui.onNodeWithText("演示数据").performClick()
        ui.awaitText("累计加权 GPA")
        ui.onNodeWithText("已获学分 9.0").assertIsDisplayed()
        assertEquals(3, top.nyqking.kb.GradesStore.load(ui.activity)?.items?.size)
    }

    @Test fun queriesRoomsAndClearsStaleResults() {
        openTool("空教室")
        ui.onNodeWithText("演示数据").performClick()
        ui.awaitText("找到 2 间空闲教室")
        ui.onNodeWithText("第一教学楼 102").assertIsDisplayed()
        ui.onNodeWithText("第 6 周").performClick()
        ui.onNodeWithText("找到 2 间空闲教室").assertDoesNotExist()
    }

    @Test fun examDetailsAreAvailableOffline() {
        openTool("考试安排")
        ui.onNodeWithText("高等数学").assertIsDisplayed()
        ui.onNodeWithText("大学物理").assertIsDisplayed()
    }

    @Test fun localTaskCanBeSaved() {
        openTool("个人待办")
        ui.onNodeWithText("＋ 添加作业或日程").performClick()
        ui.onNodeWithText("作业名称，如：第 5 章习题").performTextInput("模拟实验报告")
        ui.onNodeWithText("保存").performScrollTo().performClick()
        ui.awaitText("模拟实验报告")
        assertEquals("模拟实验报告", top.nyqking.kb.Agenda.load(ui.activity).single().title)
    }

    @Test fun pastedShareOpensOfflineWithoutSavingUntilConfirmed() {
        ui.onNodeWithContentDescription("更多选项").performClick()
        ui.onNodeWithText("打开课表分享链接").performClick()
        val demo = top.nyqking.kb.ScheduleApi.demo(ui.activity)
        val sample = top.nyqking.kb.Schedule.parse(org.json.JSONObject().put("data", demo))
        val link = top.nyqking.kb.ShareCodec.link(top.nyqking.kb.ShareCodec.courses(sample, "林同学"))
        ui.onNodeWithText("粘贴同学发来的课表链接").performTextInput(link)
        ui.onNodeWithText("预览").performClick()
        ui.awaitText("林同学 的整学期课表")
        assertTrue(top.nyqking.kb.Friends.load(ui.activity).isEmpty())
        ui.onNodeWithText("保存并对比空闲").performClick()
        assertEquals("林同学", top.nyqking.kb.Friends.load(ui.activity).single().name)
    }

    @Test fun unifiedLogoutKeepsPreferencesAndStopsScheduleJobs() {
        val marker = ui.activity.getSharedPreferences("tronclass_lite_store", 0)
        marker.edit().putString("theme", "dark").apply()
        loadDemo()
        ui.onNodeWithContentDescription("设置").performClick()
        ui.onNodeWithText("退出演示").performScrollTo().performClick()
        ui.onNodeWithText("退出演示").performClick()
        ui.awaitText("学校统一登录")
        assertEquals("dark", marker.getString("theme", ""))
        assertEquals(null, ScheduleStore.read(ui.activity))
        val jobs = ui.activity.getSystemService(android.app.job.JobScheduler::class.java)
        assertEquals(null, jobs?.getPendingJob(top.nyqking.kb.KeepAlive.JOB_ID))
    }

    @Test
    fun offlineScheduleAndTools() {
        loadDemo()
        ui.tab("今天").assertIsSelected()
        ui.onNodeWithContentDescription("返回畅课").assertDoesNotExist()
        ui.capture("today")
        val saved = checkNotNull(ScheduleStore.read(ui.activity))
        assertTrue(saved.schedule.isUsst)
        assertTrue(saved.schedule.courses.size > 5)
        assertTrue(saved.schedule.exams.size >= 2)
        ui.tab("课表").performClick()
        ui.tab("课表").assertIsSelected()
        ui.onNodeWithContentDescription("手动加课").assertIsDisplayed()
        ui.capture("week")
        ui.onNodeWithContentDescription("下一周").performClick()
        ui.onNodeWithText("回本周").performClick()
        ui.onNodeWithText("展开周末").performClick()
        ui.onNodeWithText("隐藏空列").performClick()
        ui.tab("工具").performClick()
        ui.onNodeWithText("考试安排").assertIsDisplayed()
        ui.onNodeWithText("成绩与 GPA").assertIsDisplayed()
        ui.onNodeWithText("空教室").assertIsDisplayed()
        ui.onNode(hasText("个人待办") and hasClickAction()).assertIsDisplayed()
        ui.capture("tools")
        ui.tab("今天").performClick()
        ui.onNodeWithContentDescription("设置").performClick()
        ui.onNodeWithText("备份与换机迁移").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("课表配色").performScrollTo().assertIsDisplayed()
    }
}
