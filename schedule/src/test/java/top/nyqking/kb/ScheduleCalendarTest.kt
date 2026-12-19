package top.nyqking.kb

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class ScheduleCalendarTest {
    // 2026-09-07 是周一，第 1 周
    private fun course(name: String, day: Int, start: Int, end: Int, weeks: IntRange = 1..18, room: String = "三教101") =
        JSONObject()
            .put("name", name).put("room", room).put("teacher", "老师")
            .put("day", day).put("startSection", start).put("endSection", end)
            .put("weeks", JSONArray(weeks.toList()))

    private fun schedule(calendar: SchoolCalendar, vararg courses: JSONObject, must: JSONObject = JSONObject()): Schedule {
        val data = JSONObject()
            .put("courses", JSONArray(courses.toList()))
            .put("calendar", JSONObject().put("start", "2026-09-07"))
        return Schedule.parse(JSONObject().put("data", data).put("must", must), calendar)
    }

    private val cal = SchoolCalendar.parse(
        """
        { "days": {
            "2026-10-01": { "off": true, "name": "国庆节" },
            "2026-10-07": { "off": true, "name": "国庆节" },
            "2026-10-10": { "as": "2026-10-07", "name": "国庆调休" }
        } }
        """.trimIndent(),
    )

    @Test
    fun `放假那天没有课`() {
        val s = schedule(cal, course("物理", day = 4, start = 1, end = 2))
        assertTrue(s.slotsOn(LocalDate.parse("2026-10-01")).isEmpty())
        assertEquals(1, s.plannedSlots(LocalDate.parse("2026-10-01")).size)
        assertEquals(1, s.slotsOn(LocalDate.parse("2026-10-08")).size)
    }

    @Test
    fun `调休那天上被替代那天的课，周次跟着原来那天`() {
        // 10-07 是第 5 周周三，10-10 是第 5 周周六
        val s = schedule(cal, course("高数", day = 3, start = 3, end = 4, weeks = 5..5))
        val slots = s.slotsOn(LocalDate.parse("2026-10-10"))
        assertEquals(1, slots.size)
        assertEquals("高数", slots[0].course.name)
        assertEquals(LocalDate.parse("2026-10-10"), slots[0].date)
        assertEquals(5, slots[0].week)
    }

    @Test
    fun `下一节课跳过放假，找到调休补课`() {
        val s = schedule(cal, course("高数", day = 3, start = 1, end = 2, weeks = 5..5))
        val next = s.nextAfter(LocalDateTime.parse("2026-10-06T12:00"))!!
        assertEquals(LocalDate.parse("2026-10-10"), next.date)
    }

    @Test
    fun `周视图：放假的课标停课，周末补课时扩成 7 列`() {
        val s = schedule(cal, course("高数", day = 3, start = 1, end = 2, weeks = 5..5))
        val v = s.weekView(5)
        assertEquals(7, v.columns)
        assertEquals("国庆节", v.offDays[3])
        assertEquals(LocalDate.parse("2026-10-07"), v.makeupDays[6])
        val cancelled = v.items.single { it.column == 3 }
        val makeup = v.items.single { it.column == 6 }
        assertTrue(cancelled.cancelled)
        assertTrue(makeup.makeup)
        assertEquals(5, makeup.week)
        // 补课块能找回原课程
        val display = v.displayCourses.single { it.day == 6 }
        assertEquals(3, v.itemFor(display)!!.course.day)
    }

    @Test
    fun `调休补课的那次课沿用单节不得翘课标记`() {
        val c = course("高数", day = 3, start = 1, end = 2, weeks = 5..5)
        val must = JSONObject().put("one", JSONObject().put("高数|5|3|1", "点名"))
        val s = schedule(cal, c, must = must)
        val slot = s.slotsOn(LocalDate.parse("2026-10-10")).single()
        assertEquals("点名", s.mustReason(slot))
    }

    @Test
    fun `没有校历时行为不变`() {
        val s = schedule(SchoolCalendar.EMPTY, course("物理", day = 4, start = 1, end = 2))
        assertEquals(1, s.slotsOn(LocalDate.parse("2026-10-01")).size)
        assertEquals(5, s.weekView(5).columns)
    }

    @Test
    fun `本机设置覆盖学校校历`() {
        val school = """{ "days": { "2026-10-01": { "off": true, "name": "国庆节" }, "2026-10-02": { "off": true } } }"""
        val mine = """{ "days": {
            "2026-10-02": { "normal": true },
            "2026-10-24": { "off": true, "name": "运动会" },
            "2026-10-25": { "as": "2026-10-24" }
        } }"""
        val merged = SchoolCalendar.merge(school, mine)
        assertTrue(merged[LocalDate.parse("2026-10-01")]!!.off)
        assertEquals(null, merged[LocalDate.parse("2026-10-02")])
        assertTrue(merged[LocalDate.parse("2026-10-24")]!!.local)
        assertEquals(LocalDate.parse("2026-10-24"), merged[LocalDate.parse("2026-10-25")]!!.asDate)
    }

    @Test
    fun `调休的源日期自己也是调休时退化成停课`() {
        val mine = """{ "days": { "2026-10-10": { "as": "2026-10-11" }, "2026-10-11": { "as": "2026-10-07" } } }"""
        val merged = SchoolCalendar.merge(null, mine)
        assertTrue(merged[LocalDate.parse("2026-10-10")]!!.off)
        assertEquals(LocalDate.parse("2026-10-07"), merged[LocalDate.parse("2026-10-11")]!!.asDate)
    }
}
