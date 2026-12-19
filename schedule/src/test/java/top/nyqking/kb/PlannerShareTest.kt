package top.nyqking.kb

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class PlannerShareTest {
    private fun schedule(vararg courses: Schedule.Course, exams: List<Schedule.Exam> = emptyList(), calendar: SchoolCalendar = SchoolCalendar.EMPTY): Schedule {
        val periods = mapOf(
            1 to Schedule.Period(LocalTime.of(8, 0), LocalTime.of(8, 40)),
            2 to Schedule.Period(LocalTime.of(8, 45), LocalTime.of(9, 25)),
            3 to Schedule.Period(LocalTime.of(9, 45), LocalTime.of(10, 25)),
            4 to Schedule.Period(LocalTime.of(10, 30), LocalTime.of(11, 10)),
        )
        return Schedule(courses.toList(), periods, LocalDate.parse("2026-09-07"), emptyMap(), emptyMap(), calendar = calendar, exams = exams)
    }

    private fun c(name: String, day: Int, s: Int, e: Int, weeks: IntRange = 1..16) = Schedule.Course(name, "三教101", "", day, s, e, weeks.toSet())

    @Test
    fun `整学期分享编码后能原样还原`() {
        val mine = schedule(c("高数", 1, 1, 2), c("物理", 3, 3, 4, 2..8))
        val json = ShareCodec.courses(mine, "小王")
        val back = ShareCodec.parse(ShareCodec.decode(ShareCodec.encode(json))) as ShareCodec.Shared.Courses
        assertEquals("小王", back.name)
        assertEquals(LocalDate.parse("2026-09-07"), back.monday)
        assertEquals(mine.courses.map { it.copy(teacher = "") }, back.courses)
        val friend = ShareCodec.toSchedule(back, SchoolCalendar.EMPTY)
        assertEquals(1, friend.slotsOn(LocalDate.parse("2026-09-07")).size)
    }

    @Test
    fun `能解开网页那边用同样格式编出来的链接`() {
        // 和 tests/share.test.mjs 用 Node 的 deflateRawSync 产生的格式一致
        val json = JSONObject().put("v", 1).put("t", "o").put("n", "").put("title", "12月1日")
            .put("items", JSONArray().put(JSONArray(listOf("2026-12-01", "08:00", "09:25", "高数", "三教101", "c"))))
        val shared = ShareCodec.parse(ShareCodec.decode(ShareCodec.encode(json))) as ShareCodec.Shared.Occurrences
        assertEquals(1, shared.items.size)
        assertEquals("高数", shared.items[0].name)
    }

    @Test
    fun `某一天分享按校历扣掉放假`() {
        val cal = SchoolCalendar.parse("""{ "days": { "2026-10-01": { "off": true } } }""")
        val s = schedule(c("物理", 4, 1, 2), calendar = cal)
        val off = ShareCodec.occurrences(s, emptyList(), LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-01"), "", "")
        assertEquals(0, off.getJSONArray("items").length())
        val on = ShareCodec.occurrences(s, emptyList(), LocalDate.parse("2026-10-08"), LocalDate.parse("2026-10-08"), "", "")
        assertEquals(1, on.getJSONArray("items").length())
    }

    @Test
    fun `每周重复的日程到期就停`() {
        val item = AgendaItem(kind = AgendaItem.Kind.EVENT, title = "社团", date = LocalDate.parse("2026-11-03"), start = LocalTime.of(19, 0),
            end = LocalTime.of(21, 0), weekly = true, until = LocalDate.parse("2026-11-17"))
        assertTrue(item.occursOn(LocalDate.parse("2026-11-10")))
        assertTrue(item.occursOn(LocalDate.parse("2026-11-17")))
        assertTrue(!item.occursOn(LocalDate.parse("2026-11-24")))
        assertTrue(!item.occursOn(LocalDate.parse("2026-11-11")))
        assertEquals(item, AgendaItem.fromJson(item.toJson()))
    }

    @Test
    fun `对比空闲：连续都没课的节次合成一段`() {
        val me = schedule(c("高数", 1, 1, 2))
        val friend = schedule(c("英语", 1, 4, 4))
        val monday = LocalDate.parse("2026-09-07")
        val blocks = FreeTime.commonFree(listOf(me, friend), me.periodList(), monday)
        assertEquals(1, blocks.size)
        assertEquals(3, blocks[0].firstSection)
        assertEquals(3, blocks[0].lastSection)
        assertEquals(listOf(1, 1, 0, 1), FreeTime.busyCount(listOf(me, friend), me.periodList(), monday))
    }

    @Test
    fun `考试：前一晚和开考前一小时各提醒一次`() {
        val exam = Schedule.Exam("高数", "期末考试", LocalDate.parse("2027-01-08"), LocalTime.of(9, 0), LocalTime.of(11, 0), "三教101", "23", "军工路校区")
        val s = schedule(exams = listOf(exam))
        val events = ClassReminders.examEvents(s, LocalDateTime.parse("2027-01-06T12:00"))
        assertEquals(listOf(LocalDateTime.parse("2027-01-07T21:00"), LocalDateTime.parse("2027-01-08T08:00")), events.map { it.fireAt })
        assertTrue(events[1].isMust)
        assertEquals("座位 23 · 军工路校区", events[1].detail)
        // 时间没公布的不提醒
        val hidden = schedule(exams = listOf(exam.copy(date = null, start = null, end = null)))
        assertTrue(ClassReminders.examEvents(hidden, LocalDateTime.parse("2027-01-06T12:00")).isEmpty())
    }

    @Test
    fun `作业提醒：截止前按设定提前，做完就不提醒`() {
        val task = AgendaItem(kind = AgendaItem.Kind.TASK, title = "习题", date = LocalDate.parse("2026-12-03"), start = LocalTime.of(23, 59), remind = 1440)
        val ev = ClassReminders.agendaEvents(listOf(task), LocalDateTime.parse("2026-12-01T10:00")).single()
        assertEquals(LocalDateTime.parse("2026-12-02T23:59"), ev.fireAt)
        assertEquals(ClassReminders.KIND_TASK, ev.kind)
        assertTrue(ClassReminders.agendaEvents(listOf(task.copy(done = true)), LocalDateTime.parse("2026-12-01T10:00")).isEmpty())
        assertNull(ClassReminders.agendaEvents(listOf(task.copy(remind = -1)), LocalDateTime.parse("2026-12-01T10:00")).firstOrNull())
    }
}
