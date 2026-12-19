package top.nyqking.kb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleDiffTest {
    private fun c(name: String, day: Int, start: Int, end: Int, room: String = "三教101", weeks: Set<Int> = (1..16).toSet()) =
        Schedule.Course(name, room, "老师", day, start, end, weeks)

    private fun s(vararg courses: Schedule.Course) = Schedule(courses.toList(), emptyMap(), null, emptyMap(), emptyMap())

    @Test
    fun `没变化`() {
        assertTrue(ScheduleDiff.compute(s(c("物理", 1, 1, 2)), s(c("物理", 1, 1, 2))).isEmpty())
    }

    @Test
    fun `换教室`() {
        val d = ScheduleDiff.compute(s(c("物理", 1, 1, 2, room = "三教101")), s(c("物理", 1, 1, 2, room = "一教201")))
        assertEquals(1, d.size)
        assertTrue(d[0].text, d[0].text.contains("三教101 → 一教201"))
    }

    @Test
    fun `改时间、加课、删课`() {
        val before = s(c("物理", 1, 1, 2), c("化学", 2, 3, 4))
        val after = s(c("物理", 3, 5, 6), c("英语", 4, 1, 2))
        val d = ScheduleDiff.compute(before, after)
        assertTrue(d.any { it.course == "物理" && it.text.startsWith("时间：周一 1–2 节 → 周三 5–6 节") })
        assertTrue(d.any { it.course == "英语" && it.text.startsWith("新增") })
        assertTrue(d.any { it.course == "化学" && it.text == "已从课表移除" })
    }

    @Test
    fun `改周次`() {
        val d = ScheduleDiff.compute(s(c("物理", 1, 1, 2, weeks = (1..16).toSet())), s(c("物理", 1, 1, 2, weeks = (1..8).toSet())))
        assertEquals(1, d.size)
        assertTrue(d[0].text.contains("周次"))
    }
}
