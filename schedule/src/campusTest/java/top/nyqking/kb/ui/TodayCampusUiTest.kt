package top.nyqking.kb.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.core.view.drawToBitmap
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import top.nyqking.kb.SCHOOL_ZONE
import top.nyqking.kb.ScheduleApi
import top.nyqking.kb.ScheduleStore
import top.nyqking.kb.SchoolCalendar

/** The lead card at fixed moments. The app-level screenshots depend on when they are taken. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w400dp-h860dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TodayCampusUiTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private fun show(day: DayOfWeek, hour: Int, minute: Int, scale: Float = 1f, dark: Boolean = false) {
        val data = ScheduleApi.demo(ui.activity)
        val saved = ScheduleStore.Saved(JSONObject().put("data", data).put("username", ""), SchoolCalendar.EMPTY)
        val date = LocalDate.now(SCHOOL_ZONE).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            .with(TemporalAdjusters.nextOrSame(day))
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, scale)) {
                KbTheme(darkTheme = dark) {
                    Box(Modifier.fillMaxSize().background(LocalKbColors.current.bg)) {
                        TodayScreen(saved, date.atTime(hour, minute).atZone(SCHOOL_ZONE), {}, {}, {})
                    }
                }
            }
        }
        ui.waitForIdle()
    }

    private fun capture(name: String) {
        val bitmap = ui.runOnIdle { ui.activity.window.decorView.drawToBitmap() }
        val file = File(System.getProperty("campus.artifacts"), "today-$name.png")
        file.parentFile?.mkdirs()
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    @Test fun lessonInProgressCountsDownInMinutes() {
        show(DayOfWeek.FRIDAY, 8, 30)
        ui.onNodeWithText("正在上课").assertIsDisplayed()
        ui.onNodeWithText("距离下课").assertIsDisplayed()
        ui.onNodeWithText("55\u2009分钟").assertIsDisplayed()
        capture("live")
    }

    @Test fun longWaitReadsAsHoursAndMinutes() {
        show(DayOfWeek.FRIDAY, 6, 50)
        ui.onNodeWithText("1\u2009小时\u200910\u2009分").assertIsDisplayed()
        ui.onNodeWithContentDescription("现在 06:50").assertIsDisplayed()
        capture("waiting")
    }

    @Test fun freeDaySaysSoOnceWithoutAnEmptyAxis() {
        show(DayOfWeek.SATURDAY, 10, 0)
        ui.onNodeWithText("今天没课").assertIsDisplayed()
        ui.onNodeWithText("今天没有安排课程。").assertDoesNotExist()
        ui.onNodeWithContentDescription("现在 10:00").assertDoesNotExist()
        capture("free")
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h600dp-night-xhdpi")
    fun leadCardKeepsRoomAndClockReadableOnASmallScreenWithLargeText() {
        show(DayOfWeek.FRIDAY, 6, 50, scale = 1.5f, dark = true)
        ui.onNodeWithText("1\u2009小时\u200910\u2009分").assertIsDisplayed()
        ui.onNodeWithText("第一教学楼 302").assertIsDisplayed()
        capture("large")
    }
}
