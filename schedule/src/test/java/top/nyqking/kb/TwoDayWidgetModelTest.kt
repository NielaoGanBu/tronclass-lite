package top.nyqking.kb

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class TwoDayWidgetModelTest {
    // 2026-09-07 是第 1 周周一；周一 4 门课，周二 1 门，周三起没课
    private fun schedule(calendar: SchoolCalendar = SchoolCalendar.EMPTY): Schedule {
        fun course(name: String, room: String, day: Int, start: Int, end: Int) = JSONObject()
            .put("name", name)
            .put("room", room)
            .put("teacher", "老师")
            .put("day", day)
            .put("startSection", start)
            .put("endSection", end)
            .put("weeks", JSONArray(listOf(1, 2, 3, 4)))
        val data = JSONObject()
            .put("calendar", JSONObject().put("start", "2026-09-07").put("end", "2027-01-15"))
            .put(
                "courses",
                JSONArray()
                    .put(course("高等数学A(1)", "三教410", 1, 1, 2))   // 08:00–09:25
                    .put(course("大学英语", "未排地点", 1, 3, 4))       // 09:45–11:10
                    .put(course("线性代数", "一教202", 1, 6, 7))        // 13:00–14:25
                    .put(course("金融法", "DJ104", 1, 11, 12))         // 18:00–19:25
                    .put(course("Python与数据分析", "CJ203", 2, 3, 4)), // 周二 09:45–11:10
            )
        val must = JSONObject().put("all", JSONObject().put("金融法", "点名"))
        return Schedule.parse(JSONObject().put("data", data).put("must", must), calendar)
    }

    private val monday = LocalDate.of(2026, 9, 7)

    @Test
    fun todayKeepsLiveAndUpcomingOnly() {
        val m = WidgetModels.twoDay(schedule(), monday.atTime(10, 0))
        assertEquals(listOf("大学英语", "线性代数", "金融法"), m.today.rows.map { it.name })
        assertTrue(m.today.rows[0].live)
        assertFalse(m.today.rows[1].live)
        // 未排地点不显示教室占位
        assertEquals("09:45–11:10", m.today.rows[0].sub)
        assertEquals("13:00–14:25 一教202", m.today.rows[1].sub)
        assertEquals("09:45–11:10", m.today.rows[0].subtitle(compact = true))
        assertEquals("13:00 · 一教202", m.today.rows[1].subtitle(compact = true))
        assertEquals("13:00–14:25 · 一教202", m.today.rows[1].subtitle(compact = false))
        assertTrue(m.today.rows[2].must)
        assertFalse(m.today.rows[1].must)
        assertEquals("", m.today.foot)
    }

    @Test
    fun headerAndTomorrowColumn() {
        val m = WidgetModels.twoDay(schedule(), monday.atTime(10, 0))
        assertEquals("7", m.dayNumber)
        assertEquals("1", m.weekTop)
        assertEquals("周", m.weekBottom)
        assertEquals("周", m.dowTop)
        assertEquals("一", m.dowBottom)
        assertEquals("明天 周二", m.tomorrowTitle)
        assertEquals(listOf("Python与数据分析"), m.tomorrow.rows.map { it.name })
        assertEquals("09:45–11:10 CJ203", m.tomorrow.rows[0].sub)
        assertFalse(m.tomorrow.rows[0].live)
        assertEquals("暂无其他课程", m.tomorrow.foot)
    }

    @Test
    fun moreThanThreeIsTruncatedWithCount() {
        val m = WidgetModels.twoDay(schedule(), monday.atTime(7, 0))
        assertEquals(3, m.today.rows.size)
        assertEquals("高等数学A(1)", m.today.rows[0].name)
        assertEquals("还有 1 节", m.today.foot)

        val small = WidgetModels.twoDay(schedule(), monday.atTime(7, 0), maxRows = 2)
        assertEquals(2, small.today.rows.size)
        assertEquals("还有 2 节", small.today.foot)

        // 开学前一天：今天无课，周次位置换成月份；明天周一 4 门截成 3 门
        val sunday = WidgetModels.twoDay(schedule(), monday.minusDays(1).atTime(12, 0))
        assertTrue(sunday.today.rows.isEmpty())
        assertEquals("今日无课", sunday.today.foot)
        assertEquals("9", sunday.weekTop)
        assertEquals("月", sunday.weekBottom)
        assertEquals("日", sunday.dowBottom)
        assertEquals(3, sunday.tomorrow.rows.size)
        assertEquals("还有 1 节", sunday.tomorrow.foot)
    }

    @Test
    fun emptyStates() {
        val mondayNight = WidgetModels.twoDay(schedule(), monday.atTime(20, 0))
        assertTrue(mondayNight.today.rows.isEmpty())
        assertEquals("今日已无课", mondayNight.today.foot)

        val tuesdayNoon = WidgetModels.twoDay(schedule(), monday.plusDays(1).atTime(12, 0))
        assertEquals("今日已无课", tuesdayNoon.today.foot)
        assertTrue(tuesdayNoon.tomorrow.rows.isEmpty())
        assertEquals("明天没有排课", tuesdayNoon.tomorrow.foot)

        // 结课后（课表只有 1–4 周）周次位置显示月份
        val afterTerm = WidgetModels.twoDay(schedule(), LocalDate.of(2026, 10, 20).atTime(9, 0))
        assertEquals("10", afterTerm.weekTop)
        assertEquals("月", afterTerm.weekBottom)
        assertEquals("今日无课", afterTerm.today.foot)

        val loggedOut = WidgetModels.twoDay(null, monday.atTime(9, 0))
        assertTrue(loggedOut.today.rows.isEmpty())
        assertEquals("打开 App 登录一次", loggedOut.today.foot)
        assertEquals("7", loggedOut.dayNumber)
    }

    @Test
    fun deviceZoneDecidesTodayAndClockTimes() {
        // 北京时间周一 08:30 = 洛杉矶周日 17:30（夏令时 UTC-7）
        val la = ZoneId.of("America/Los_Angeles")
        val m = WidgetModels.twoDay(schedule(), monday.atTime(8, 30), la)
        assertEquals("6", m.dayNumber)
        assertEquals("日", m.dowBottom)
        // 周次跟学校日期走：学校那边已经是第 1 周周一
        assertEquals("1", m.weekTop)
        assertEquals("周", m.weekBottom)
        // 洛杉矶的周日覆盖北京周一 15:00 之前的课
        assertEquals(listOf("高等数学A(1)", "大学英语", "线性代数"), m.today.rows.map { it.name })
        assertTrue(m.today.rows[0].live)
        assertEquals("17:00–18:25 三教410", m.today.rows[0].sub)
        assertEquals("", m.today.foot)
        // 洛杉矶的周一：北京周一晚上的金融法 + 周二上午的 Python
        assertEquals("明天 周一", m.tomorrowTitle)
        assertEquals(listOf("金融法", "Python与数据分析"), m.tomorrow.rows.map { it.name })
        assertEquals("03:00–04:25 DJ104", m.tomorrow.rows[0].sub)
        assertEquals("18:45–20:10 CJ203", m.tomorrow.rows[1].sub)
        assertEquals("暂无其他课程", m.tomorrow.foot)
    }

    @Test
    fun badgesUseLocalDateAndFullCountEvenInOneRow() {
        val sunday = WidgetModels.twoDay(schedule(), monday.minusDays(1).atTime(12, 0), maxRows = 1)
        assertEquals("9月", sunday.weekLabel)
        assertEquals("周日", sunday.weekday)
        assertEquals("4 门", sunday.tomorrowBadge)
        assertEquals(1, sunday.tomorrow.rows.size)
        assertEquals("还有 3 节", sunday.tomorrow.foot)
        val tuesday = WidgetModels.twoDay(schedule(), monday.plusDays(1).atTime(8, 0))
        assertEquals("第 1 周", tuesday.weekLabel)
        assertEquals("", tuesday.tomorrowBadge)
        assertEquals("", WidgetModels.twoDay(null, monday.atStartOfDay()).tomorrowBadge)
    }

    @Test
    fun calendarStatusFollowsSchoolOffsetAndMakeupPreservesLiveMust() {
        val calendar = SchoolCalendar.parse(
            """{"days":{"2026-09-07":{"off":true},"2026-09-08":{"as":"2026-09-07"}}}""",
        )
        val s = schedule(calendar)
        val holiday = WidgetModels.twoDay(s, monday.atTime(8, 0), ZoneId.of("Asia/Shanghai"))
        assertEquals("放假", holiday.dayStatus)
        assertTrue(holiday.today.rows.isEmpty())
        assertEquals("4 门", holiday.tomorrowBadge)
        val makeup = WidgetModels.twoDay(s, monday.plusDays(1).atTime(18, 0))
        assertEquals("调休", makeup.dayStatus)
        assertTrue(makeup.today.rows.single().live)
        assertTrue(makeup.today.rows.single().must)
        val away = WidgetModels.twoDay(s, monday.atTime(8, 0), ZoneId.of("America/Los_Angeles"))
        assertEquals("", away.dayStatus)
    }

    @Test
    fun toneIsStablePerCourseName() {
        val tone = WidgetModels.toneOf("线性代数")
        assertEquals(tone, WidgetModels.toneOf(" 线性代数 "))
        listOf("高等数学A(1)", "大学英语", "金融法", "").forEach {
            assertTrue(WidgetModels.toneOf(it) in 0 until WidgetModels.TWO_DAY_TONES)
        }
    }
}
