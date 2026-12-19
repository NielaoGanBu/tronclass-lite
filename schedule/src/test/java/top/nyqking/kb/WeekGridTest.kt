package top.nyqking.kb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.nyqking.kb.ui.isNextLesson
import top.nyqking.kb.ui.visibleWeekDays
import java.time.LocalDate
import java.time.LocalTime

class WeekGridTest {
    @Test
    fun onlyShowsTheWeekendDaysThatHaveLessonsInTheSelectedWeek() {
        val weekdays = (1..5).toList()
        assertEquals(weekdays, visibleWeekDays(view()))
        assertEquals((1..7).toList(), visibleWeekDays(view(), showAll = true))
        assertEquals(weekdays + 6, visibleWeekDays(view(lesson(6))))
        assertEquals(weekdays + 7, visibleWeekDays(view(lesson(7))))
        assertEquals(weekdays + listOf(6, 7), visibleWeekDays(view(lesson(6), lesson(7))))
    }

    @Test
    fun cancelledWeekendLessonsStayHiddenAndMakeupLessonsCount() {
        val lessons = view(lesson(6, cancelled = true), lesson(7, makeup = true))
        assertEquals(listOf(1, 2, 3, 4, 5, 7), visibleWeekDays(lessons))
    }

    @Test
    fun nextLessonUsesOriginalCourseButActualDayAndSourceWeek() {
        val sunday = lesson(7, makeup = true)
        val moved = sunday.course.copy(day = 7, room = "C302")
        val next = Schedule.Slot(
            moved, LocalDate.parse("2026-12-06"), 1, LocalTime.of(8, 0), LocalTime.of(9, 25),
            originalCourse = sunday.course,
        )
        assertTrue(sunday.isNextLesson(next))
        assertFalse(sunday.copy(column = 1).isNextLesson(next))
        assertFalse(sunday.copy(week = 2).isNextLesson(next))
        assertFalse(sunday.copy(cancelled = true).isNextLesson(next))
    }

    private fun view(vararg lessons: Schedule.WeekItem) =
        Schedule.WeekView(lessons.toList(), 7, emptyMap(), emptyMap())

    private fun lesson(day: Int, cancelled: Boolean = false, makeup: Boolean = false): Schedule.WeekItem {
        val course = Schedule.Course(
            name = "测试课程", room = "C204", teacher = "", day = 1,
            startSection = 1, endSection = 2, weeks = setOf(1),
        )
        return Schedule.WeekItem(course, 1, day, cancelled, makeup)
    }
}
