package top.nyqking.kb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import top.nyqking.kb.ui.SelectionDraft

class SelectionPlanTest {
    private val odd = WeekPattern.ODD.filter(1..16)
    private val even = WeekPattern.EVEN.filter(1..16)
    private fun meeting(day: Int, start: Int, end: Int, weeks: Set<Int> = odd) =
        Meeting(CourseSlot(day, start, end), weeks)
    private val a = Candidate(
        TeachingClass("工程光学", "Op-1", "甲班", "测试教师", SelectionCategory.MAJOR, 350,
            meetings = listOf(meeting(1, 1, 2), meeting(3, 6, 8, even))),
        planned = true,
    )
    private val b = Candidate(
        TeachingClass("机械设计", "ME02", "乙班", category = SelectionCategory.GENERAL,
            credits = 250, meetings = listOf(meeting(3, 8, 9, setOf(1, 2, 4, 9)))),
        favorite = true,
    )
    private val short = Candidate(
        TeachingClass("课程设计", credits = 100, part = CoursePart.SHORT,
            meetings = listOf(meeting(1, 1, 2, setOf(19, 20)))), planned = true,
    )

    @Test fun conflictIntersectsEveryMeetingWeekAndBothEndpoints() {
        val hit = a.conflictWith(b)!!
        assertFalse(hit.sameCourse)
        assertEquals(listOf(meeting(3, 8, 8, setOf(2, 4))), hit.overlaps)
        assertNull(a.conflictWith(a))
        assertNull(a.conflictWith(short))
        assertNull(a.conflictWith(b.copy(course = b.course.copy(meetings = listOf(
            meeting(1, 1, 2, even), meeting(1, 3, 4), meeting(2, 1, 2), meeting(3, 6, 8),
        )))))
        val both = b.copy(course = b.course.copy(meetings = b.course.meetings + meeting(1, 2, 5)))
        assertEquals(2, a.conflictWith(both)!!.overlaps.size)
    }

    @Test fun sameCodeEvenWithDifferentTimesRequiresAnExplicitClassChange() {
        val alt = Candidate(a.course.copy(code = " OP-1 ", section = "丙班", meetings = emptyList()), planned = true)
        val plan = SelectionPlan(candidates = listOf(a))
        assertTrue(plan.conflicts(alt).single().sameCourse)
        assertThrows(IllegalArgumentException::class.java) { plan.put(alt) }
        val changed = plan.put(alt, replace = true)
        assertEquals(2, changed.candidates.size)
        assertEquals(listOf(alt), changed.planned)
        assertEquals(350, changed.credits)
        assertTrue(a.course.sameCourse(alt.course.copy(code = "")))
        assertFalse(a.course.sameCourse(alt.course.copy(code = "OTHER")))
        assertEquals(0, changed.delete(alt.id).credits)
    }

    @Test fun creditTotalIsExactOncePerPlannedClassIncludingShortAndUnknownEntries() {
        val count = SelectionPlan(candidates = listOf(a, b, short))
        assertEquals(450, count.credits)
        val exact = count.put(Candidate(TeachingClass("测试模块", credits = 3150), planned = true))
        assertEquals(SelectionCredits.LIMIT, exact.credits)
        assertEquals(1, exact.unknownTimes)
        val over = exact.put(Candidate(TeachingClass("测试小班", credits = 1), planned = true))
        assertEquals("36.01", SelectionCredits.format(over.credits))
        val missing = over.put(Candidate(TeachingClass("待核对"), planned = true))
        assertEquals(1, missing.unknownCredits)
        assertEquals(3601, missing.credits)
        assertEquals(350, SelectionCredits.parse("3.50"))
        assertEquals(0, SelectionCredits.parse("0"))
        for (bad in listOf("-1", "3.456", "NaN", "1e1", "", "3.", "无")) assertNull(SelectionCredits.parse(bad))
    }

    @Test fun localProjectionCannotPullInCurrentTermExamsOrDates() {
        val plan = SelectionPlan(candidates = listOf(a, b, short))
        val schedule = plan.timetable()
        assertEquals(3, schedule.courses.size)
        assertEquals(listOf(a.id), schedule.weekView(1).items.map { it.course.groupKey })
        assertEquals(3, schedule.weekView(2).items.single().column)
        assertTrue(schedule.weekView(18).items.isEmpty())
        assertEquals(short.id, schedule.weekView(19).items.single().course.groupKey)
        assertNull(schedule.dateOf(1, 1))
        assertTrue(schedule.exams.isEmpty())
        assertTrue(schedule.overrides.isEmpty())
        assertEquals(setOf(19), WeekPattern.ODD.filter(CoursePart.SHORT.weeks))
        assertEquals(setOf(20), WeekPattern.EVEN.filter(CoursePart.SHORT.weeks))
    }

    @Test fun timetableNotesAndIdenticalTimeSlotsStayBoundToTheirPartAndCandidate() {
        val duplicateName = a.copy(id = "different-section", course = a.course.copy(code = "DIFFERENT"))
        val plan = SelectionPlan(candidates = listOf(a, duplicateName, short, Candidate(TeachingClass("待定"), planned = true)))
        val shortSchedule = plan.timetable(CoursePart.SHORT)
        assertEquals(listOf(short.id), shortSchedule.courses.map { it.groupKey })
        assertTrue(shortSchedule.extra.isEmpty())
        val regular = plan.timetable(CoursePart.LONG)
        assertEquals(listOf("待定"), regular.extra)
        val view = regular.weekView(1)
        assertEquals(2, view.displayCourses.size)
        for (course in view.displayCourses) assertEquals(course.customId, view.itemFor(course)?.course?.customId)
    }

    @Test fun eachSearchFieldAndCombinedFiltersAreIndependentOfFavorites() {
        for (query in listOf("程光", "测试教", "op-1", "甲班")) {
            assertTrue(a.course.matches(query, null))
            assertFalse(a.course.matches(query, SelectionCategory.GENERAL))
        }
        assertTrue(b.course.matches("me02", SelectionCategory.GENERAL))
        val updated = SelectionPlan().put(a).put(a.copy(favorite = true))
        assertTrue(updated.candidates.single().favorite)
        assertEquals(1, updated.planned.size)
    }

    @Test fun draftsAndJsonPreserveIdentityAndGuardInvalidInput() {
        val plan = SelectionPlan(SelectionRound.Grade.G2026, listOf(a, b, short, Candidate(TeachingClass("未知"))))
        val encoded = SelectionCodec.encode(plan)
        assertEquals(plan, SelectionCodec.decode(encoded))
        assertFalse(encoded.contains("username"))
        assertEquals(a, SelectionDraft.edit(a).candidate())
        assertNotNull(SelectionDraft().error())
        assertNotNull(SelectionDraft.edit(b).copy(credits = "-2").error())
        val time = SelectionDraft.at(CoursePart.LONG, CourseSlot(2, 3, 4)).copy(name = "第一班")
        assertNotNull(time.copy(times = time.times + time.times).error())
        assertEquals(setOf(19, 20), time.switchPart(CoursePart.SHORT).candidate().course.meetings.single().weeks)
        assertThrows(IllegalArgumentException::class.java) { short.course.copy(part = CoursePart.LONG) }
        assertThrows(IllegalArgumentException::class.java) { meeting(8, 1, 2) }
        assertThrows(IllegalArgumentException::class.java) { meeting(6, 3, 2) }
        assertThrows(IllegalArgumentException::class.java) { SelectionPlan(candidates = listOf(a, a)) }
        assertThrows(IllegalArgumentException::class.java) { SelectionScope("not-a-profile") }
    }
}
