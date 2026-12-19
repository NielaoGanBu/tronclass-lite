package top.nyqking.kb

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class CourseEditorTest {
    // 上理的作息：上午 1–5，下午 6–10，晚上 11–13
    private val periods = listOf(
        "08:00" to "08:40", "08:45" to "09:25", "09:45" to "10:25", "10:30" to "11:10", "11:15" to "11:55",
        "13:00" to "13:40", "13:45" to "14:25", "14:45" to "15:25", "15:30" to "16:10", "16:15" to "16:55",
        "18:00" to "18:40", "18:45" to "19:25", "19:30" to "20:10",
    ).mapIndexed { i, (a, b) -> (i + 1) to Schedule.Period(LocalTime.parse(a), LocalTime.parse(b)) }.toMap()

    private fun c(name: String, day: Int, s: Int, e: Int, weeks: Set<Int> = (1..16).toSet(), customId: String = "", group: String = "") =
        Schedule.Course(name, "三教205", "", day, s, e, weeks, customId = customId, customGroup = group)

    private fun schedule(vararg courses: Schedule.Course) =
        Schedule(courses.toList(), periods, LocalDate.parse("2026-09-07"), emptyMap(), emptyMap())

    @Test
    fun `按午休和晚饭切成三个时段，点一下选中一大节`() {
        val s = schedule(c("高数", 1, 1, 2))
        assertEquals(listOf(1..5, 6..10, 11..13), CourseEditor.segments(s))
        assertEquals(6..7, CourseEditor.pairFor(s, 7))
        assertEquals(8..9, CourseEditor.pairFor(s, 8))
        assertEquals(5..5, CourseEditor.pairFor(s, 5))
        assertEquals(13..13, CourseEditor.pairFor(s, 13))
    }

    @Test
    fun `冲突按周次判断，单周的课改成双周就不冲突`() {
        val s = schedule(c("形势与政策", 2, 6, 7, setOf(9, 11, 13, 15)))
        val draft = CourseDraft(name = "组会", slots = listOf(CourseSlot(2, 6, 7)), weeks = (13..16).toSet())
        val clashes = CourseEditor.clashes(s, draft)
        assertEquals(1, clashes.size)
        assertEquals(setOf(13, 15), clashes[0].weeks)

        val fixes = CourseEditor.fixes(s, draft, clashes)
        val parity = fixes.filterIsInstance<ClashFix.Weeks>().single()
        assertEquals(setOf(14, 16), parity.weeks)
        assertTrue(CourseEditor.clashes(s, draft.copy(weeks = parity.weeks)).isEmpty())

        // 同一天、同样长度、不跨晚饭的最近空闲时段
        val move = fixes.filterIsInstance<ClashFix.Move>().single()
        assertEquals(CourseSlot(2, 8, 9), move.slot)
    }

    @Test
    fun `周次不重叠就不算冲突，编辑自己时不和自己冲突`() {
        val s = schedule(
            c("实验", 3, 3, 4, (1..8).toSet()),
            c("考研数学", 4, 11, 12, (13..16).toSet(), customId = "a", group = "g1"),
        )
        assertTrue(CourseEditor.clashes(s, CourseDraft(slots = listOf(CourseSlot(3, 3, 4)), weeks = (9..16).toSet())).isEmpty())
        val editing = CourseEditor.draftFor(s, s.courses[1])
        assertEquals("g1", editing.groupId)
        assertTrue(CourseEditor.clashes(s, editing).isEmpty())
    }

    @Test
    fun `一门课的多个上课时间会合到一个草稿里`() {
        val s = schedule(
            c("考研数学", 1, 11, 12, customId = "a", group = "g1"),
            c("考研数学", 3, 11, 12, customId = "b", group = "g1"),
            c("旧数据的课", 5, 1, 2, customId = "old"),
        )
        assertEquals(listOf(CourseSlot(1, 11, 12), CourseSlot(3, 11, 12)), CourseEditor.draftFor(s, s.courses[0]).slots)
        // 旧数据没有 group：用 customId 当 group
        assertEquals("old", CourseEditor.draftFor(s, s.courses[2]).groupId)
    }

    @Test
    fun `下一个空闲时段跳过已经开始的和有课的`() {
        val s = schedule(c("复变", 1, 6, 7), c("数据结构", 1, 8, 10))
        // 周一 10:20：上午后面的 3–4 节已经开始，下午被占满，落到晚上 11–12
        val now = LocalDateTime.of(2026, 11, 30, 10, 20)
        assertEquals(CourseSlot(1, 11, 12), CourseEditor.nextFreeSlot(s, now, (13..16).toSet()))
    }

    @Test
    fun `周次文字`() {
        assertEquals("第 13–16 周", CourseEditor.weeksLabel((13..16).toSet()))
        assertEquals("第 13–15 周 单周", CourseEditor.weeksLabel(setOf(13, 15)))
        assertEquals("第 1–4、6 周", CourseEditor.weeksLabel(setOf(1, 2, 3, 4, 6)))
        assertEquals("第 13 周", CourseEditor.weeksLabel(setOf(13)))
        assertEquals("13-16周", CourseEditor.storageWeeksText((13..16).toSet()))
        assertEquals("14-16周(双)", CourseEditor.storageWeeksText(setOf(14, 16)))
        assertEquals("1-4,6周", CourseEditor.storageWeeksText(setOf(1, 2, 3, 4, 6)))
    }

    @Test
    fun `草稿保存成每个上课时间一条课程`() {
        val d = CourseDraft(name = " 考研数学 ", room = "图书馆", slots = listOf(CourseSlot(1, 11, 12), CourseSlot(3, 11, 12)), weeks = setOf(13, 14))
        val courses = d.toCourses()
        assertEquals(2, courses.size)
        assertEquals("考研数学", courses[0].name)
        assertEquals("13-14周", courses[1].weeksText)
    }

    @Test
    fun `没读到考试和这学期没排考试能区分开`() {
        fun parse(data: JSONObject) = Schedule.parse(JSONObject().put("data", data.put("courses", JSONArray())))
        assertFalse(parse(JSONObject()).examsKnown)
        assertFalse(parse(JSONObject().put("exams", JSONObject.NULL)).examsKnown)
        val none = parse(JSONObject().put("exams", JSONArray()))
        assertTrue(none.examsKnown)
        assertTrue(none.exams.isEmpty())
        val pending = parse(JSONObject().put("exams", JSONArray().put(JSONObject().put("name", "数据结构").put("date", JSONObject.NULL))))
        assertNotNull(pending.unpublishedExams.singleOrNull())
    }
}
