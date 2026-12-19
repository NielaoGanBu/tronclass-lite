package top.nyqking.kb

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class WidgetModelsTest {
    // 2026-09-07 是第 1 周周一
    private fun schedule(exams: JSONArray = JSONArray()): Schedule {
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
                    .put(course("线性代数", "一教202", 3, 6, 7)),       // 周三 13:00–14:25
            )
            .put("exams", exams)
        return Schedule.parse(JSONObject().put("data", data).put("must", JSONObject()))
    }

    private val monday = LocalDate.of(2026, 9, 7)

    @Test
    fun countdownDuringClassCountsToEndWithProgress() {
        val c = WidgetModels.countdown(schedule(), monday.atTime(8, 40))
        assertEquals(WidgetModels.Countdown.Kind.LIVE, c.kind)
        assertEquals("距下课", c.label)
        assertEquals(monday.atTime(9, 25), c.targetAt)
        assertEquals("三教410", c.title)
        assertEquals("高等数学A(1)", c.subtitle)
        assertTrue(c.progress in 450..500)
    }

    @Test
    fun countdownBeforeNextClassAndFallsBackToCourseNameWithoutRoom() {
        val c = WidgetModels.countdown(schedule(), monday.atTime(9, 30))
        assertEquals(WidgetModels.Countdown.Kind.NEXT, c.kind)
        assertEquals("距上课", c.label)
        assertEquals(monday.atTime(9, 45), c.targetAt)
        assertEquals("大学英语", c.title)
        assertEquals("未排地点", c.subtitle)
    }

    @Test
    fun countdownFarAwayShowsStaticTime() {
        // 周一晚上，下一节是周三 13:00，超过 12 小时不倒数
        val c = WidgetModels.countdown(schedule(), monday.atTime(20, 0))
        assertNull(c.targetAt)
        assertEquals("下一节", c.label)
        assertEquals("后天 13:00", c.staticText)
    }

    @Test
    fun countdownWithoutScheduleAsksToLogIn() {
        val c = WidgetModels.countdown(null, monday.atTime(8, 0))
        assertEquals(WidgetModels.Countdown.Kind.NONE, c.kind)
        assertNull(c.targetAt)
    }

    @Test
    fun dayProgressCountsDoneAndLive() {
        val p = WidgetModels.dayProgress(schedule(), monday.atTime(10, 0))
        assertEquals(2, p.total)
        assertEquals(1, p.done)
        assertEquals("1/2", p.big)
        assertEquals("正在上第 2 门", p.small)
        assertEquals(WidgetModels.SegState.LIVE, p.segments[1].state)
        assertTrue(p.segments[1].fraction in 0.1f..0.25f)
        assertEquals("11:10 下课 · 大学英语", p.foot)
    }

    @Test
    fun dayProgressOnFreeDayPointsToNextClassDay() {
        val tuesday = monday.plusDays(1)
        val p = WidgetModels.dayProgress(schedule(), tuesday.atTime(9, 0))
        assertEquals(0, p.total)
        assertEquals("无课", p.big)
        assertEquals("下次上课 明天 13:00", p.foot)
    }

    @Test
    fun dayProgressAfterLastClass() {
        val p = WidgetModels.dayProgress(schedule(), monday.atTime(12, 0))
        assertEquals("2/2", p.big)
        assertEquals("今天上完了", p.small)
        assertEquals("下次上课 后天 13:00", p.foot)
    }

    @Test
    fun examCardShowsNearestExamAndPendingCount() {
        val exams = JSONArray()
            .put(JSONObject().put("name", "高等数学A(1)").put("date", "2026-09-19").put("start", "09:00").put("end", "11:00").put("room", "三教410").put("seat", "12"))
            .put(JSONObject().put("name", "线性代数").put("date", "2026-09-22").put("start", "13:00").put("end", "15:00").put("room", "一教202"))
            .put(JSONObject().put("name", "大学英语"))
        val card = WidgetModels.examCard(schedule(exams), monday.atTime(8, 0))
        assertEquals("12", card.days)
        assertEquals("天后", card.unit)
        assertEquals("高等数学A(1)", card.name)
        assertEquals("9月19日 周六 09:00–11:00 · 三教410 · 座位 12", card.meta)
        assertEquals(1, card.rows.size)
        assertEquals("线性代数", card.rows[0].name)
        assertEquals("2 场 · 1 待公布", card.badge)
    }

    @Test
    fun examCardTomorrowAndEmpty() {
        val exams = JSONArray()
            .put(JSONObject().put("name", "高等数学A(1)").put("date", "2026-09-08").put("start", "09:00").put("end", "11:00"))
        val card = WidgetModels.examCard(schedule(exams), monday.atTime(20, 0))
        assertEquals("明天", card.days)
        assertTrue(card.soon)
        assertTrue(WidgetModels.examCard(schedule(), monday.atTime(8, 0)).empty)
    }

    @Test
    fun taskListPutsOverdueFirstAndSkipsDoneAndEndedEvents() {
        val now = monday.atTime(15, 0)
        val items = listOf(
            AgendaItem(id = "t1", kind = AgendaItem.Kind.TASK, title = "物理实验报告", date = monday.plusDays(2), start = LocalTime.of(23, 59)),
            AgendaItem(id = "t2", kind = AgendaItem.Kind.TASK, title = "高数作业", course = "高等数学A(1)", date = monday.minusDays(1), start = LocalTime.of(22, 0)),
            AgendaItem(id = "t3", kind = AgendaItem.Kind.TASK, title = "已交的作业", date = monday, start = LocalTime.of(20, 0), done = true),
            AgendaItem(id = "e1", kind = AgendaItem.Kind.EVENT, title = "社团例会", place = "学生活动中心", date = monday, start = LocalTime.of(18, 30), end = LocalTime.of(20, 0)),
            AgendaItem(id = "e2", kind = AgendaItem.Kind.EVENT, title = "早上的会", date = monday, start = LocalTime.of(8, 0), end = LocalTime.of(9, 0)),
            AgendaItem(id = "t4", kind = AgendaItem.Kind.TASK, title = "下个月的论文", date = monday.plusDays(30), start = LocalTime.of(12, 0)),
        )
        val list = WidgetModels.taskList(items, now, max = 4)
        assertEquals(3, list.total)
        assertEquals(listOf("高数作业", "社团例会", "物理实验报告"), list.rows.map { it.title })
        assertTrue(list.rows[0].overdue)
        assertEquals("t2", list.rows[0].taskId)
        assertNull(list.rows[1].taskId)
        assertEquals("今天 18:30–20:00 · 学生活动中心", list.rows[1].sub)
        assertNotNull(list.rows[2].taskId)
        assertEquals("9月9日 周三 截止", list.rows[2].sub)
        assertEquals("2 项待办 · 1 个日程", list.badge)
    }

    @Test
    fun taskListEmptyBadge() {
        val list = WidgetModels.taskList(emptyList(), LocalDateTime.of(2026, 9, 7, 9, 0), max = 4)
        assertTrue(list.rows.isEmpty())
        assertEquals("全部完成", list.badge)
    }
}
