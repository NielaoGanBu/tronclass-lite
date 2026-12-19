package top.nyqking.kb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.nyqking.kb.ui.CourseSelection
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

class EffectiveDatesTest {
    private val monday = LocalDate.parse("2026-09-07")
    private val course = Schedule.Course("实验", "A", "", 1, 1, 2, setOf(1))
    private val makeup = LocalDate.parse("2026-09-26")
    private val calendar = SchoolCalendar.parse(
        """{"days":{"2026-09-07":{"off":true},"2026-09-26":{"as":"2026-09-07"}}}""",
    )

    @Test
    fun makeupAfterLastWeekIsVisibleUntilItActuallyEnds() {
        val key = Schedule.occurrenceKey(course, 1)
        val s = Schedule(
            listOf(course), emptyMap(), monday, emptyMap(), mapOf(key to "签到"),
            calendar = calendar, overrides = mapOf(key to Schedule.SessionOverride(room = "B")),
        )
        val start = makeup.atTime(8, 0)
        val next = s.nextAfter(monday.atStartOfDay())!!
        assertEquals(start, next.startAt)
        assertEquals(1, next.week)
        assertEquals("B", next.course.room)
        assertEquals("签到", s.mustReason(next))
        assertEquals(listOf(next), CalendarExport.occurrences(s))
        val ics = CalendarExport.icsContent(s, Instant.EPOCH)
        assertEquals(listOf("DTSTART:20260926T000000Z"), ics.lines().filter { it.startsWith("DTSTART:") })
        assertEquals(makeup to listOf(next), s.nextClassDayAfter(monday))
        assertNull(s.nextClassDayAfter(makeup))
        assertEquals(next, s.nextAfter(start.minusSeconds(1)))
        assertNull(s.nextAfter(start))
        assertFalse(s.isAfterTerm(makeup.minusDays(1)))
        assertFalse(s.isAfterTerm(makeup))
        assertTrue(s.isAfterTerm(makeup.plusDays(1)))
        val reminder = ClassReminders.findNextEvent(
            s, ClassReminders.Settings(enabled = true), makeup.minusDays(1).atStartOfDay(),
        )
        assertEquals(start.minusMinutes(30), reminder?.fireAt)
    }

    @Test
    fun cancelledOrUnrelatedMakeupsCannotExtendTheTerm() {
        val cancelled = Schedule(
            listOf(course), emptyMap(), monday, emptyMap(), emptyMap(), calendar = calendar,
            overrides = mapOf(Schedule.occurrenceKey(course, 1) to Schedule.SessionOverride(cancelled = true)),
        )
        assertTrue(cancelled.isAfterTerm(makeup))
        assertTrue(CalendarExport.occurrences(cancelled).isEmpty())
        assertNull(cancelled.nextAfter(monday.atStartOfDay()))

        val unrelated = Schedule(listOf(course.copy(day = 3)), emptyMap(), monday, emptyMap(), emptyMap(), calendar = calendar)
        assertTrue(unrelated.isAfterTerm(makeup))
        assertEquals(monday.plusDays(2), CalendarExport.occurrences(unrelated).single().date)
        val noTerm = Schedule(listOf(course), emptyMap(), null, emptyMap(), emptyMap(), calendar = calendar)
        assertNull(noTerm.nextClassDayAfter(monday))
        assertTrue(CalendarExport.occurrences(noTerm).isEmpty())
    }

    @Test
    fun movingAClassToAnotherWeekdayChangesTheSourceOfTheMakeup() {
        val changed = SchoolCalendar.parse(
            """{"days":{"2026-09-08":{"off":true},"2026-09-26":{"as":"2026-09-08"}}}""",
        )
        val s = Schedule(
            listOf(course), emptyMap(), monday, emptyMap(), emptyMap(), calendar = changed,
            overrides = mapOf(Schedule.occurrenceKey(course, 1) to Schedule.SessionOverride(day = 2)),
        )
        val slot = CalendarExport.occurrences(s).single()
        assertEquals(makeup, slot.date)
        assertEquals(2, slot.course.day)
        assertEquals(course, slot.originalCourse)
        assertEquals(slot, s.nextAfter(monday.atStartOfDay()))
    }

    @Test
    fun cancellingFromTodayKeepsTheOriginalKeyForAMovedMakeup() {
        val changed = SchoolCalendar.parse(
            """{"days":{"2026-09-08":{"off":true},"2026-09-26":{"as":"2026-09-08"}}}""",
        )
        val originalKey = Schedule.occurrenceKey(course, 1)
        val moved = Schedule.SessionOverride(day = 2, startSection = 3, endSection = 4, room = "B")
        fun schedule(overrides: Map<String, Schedule.SessionOverride>) = Schedule(
            listOf(course), emptyMap(), monday, emptyMap(), mapOf(originalKey to "签到"),
            calendar = changed, overrides = overrides,
        )
        val s = schedule(mapOf(originalKey to moved))
        val now = makeup.minusDays(1).atStartOfDay()
        val settings = ClassReminders.Settings(enabled = true)
        assertEquals(makeup.atTime(9, 15), ClassReminders.findNextEvent(s, settings, now)?.fireAt)

        // 今日大卡、悬浮卡和两组列表都交给同一个 Slot 选择入口。
        val next = s.nextAfter(now)!!
        val live = s.liveAt(next.startAt)!!
        val todayRow = s.slotsOn(makeup).single()
        val previewRow = s.nextClassDayAfter(now.toLocalDate())!!.second.single()
        for (slot in listOf(next, live, todayRow, previewRow)) {
            val selected = CourseSelection(slot)
            assertEquals(makeup, selected.displaySlot?.date)
            assertEquals("B", selected.displayCourse.room)
            assertEquals(3, selected.displayCourse.startSection)
            assertTrue(selected.matches(live))
            assertEquals(course, selected.originalCourse)
            assertEquals(1, selected.week)
            assertEquals(moved, s.overrideFor(selected.originalCourse, selected.week))
            assertEquals("签到", s.markFor(selected.originalCourse, selected.week)?.reason)

            // 和 ScheduleStore.saveOverride 使用同一键；若按周二第 3 节另写，原补课仍会响。
            val key = Schedule.occurrenceKey(selected.originalCourse, selected.week)
            assertEquals(originalKey, key)
            val after = schedule(s.overrides + (key to Schedule.SessionOverride(cancelled = true)))
            assertNull(after.nextAfter(now))
            assertNull(after.nextClassDayAfter(now.toLocalDate()))
            assertNull(ClassReminders.findNextEvent(after, settings, now))
            assertTrue(CalendarExport.occurrences(after).isEmpty())
            assertFalse(CalendarExport.icsContent(after, Instant.EPOCH).contains("BEGIN:VEVENT"))
        }
    }

    @Test
    fun sparseWeeksCanBeFoundWithoutAThirtyWeekSearchWindow() {
        val s = Schedule(listOf(course.copy(weeks = setOf(41))), emptyMap(), monday, emptyMap(), emptyMap())
        val date = monday.plusWeeks(40)
        assertEquals(date, s.nextAfter(monday.atStartOfDay())?.date)
        assertEquals(date, s.nextClassDayAfter(monday)?.first)
        assertEquals(date, CalendarExport.occurrences(s).single().date)
    }

    @Test
    fun oneCalendarDayIsExpandedOnceAndIcsUsesTheActualLocalDate() {
        // 周二既有普通课，又被校历指定上周一的两门课。不能把周二展开两遍。
        val cal = SchoolCalendar.parse(
            """{"days":{"2026-09-07":{"off":true},"2026-09-08":{"as":"2026-09-07"}}}""",
        )
        val early = course.copy(endSection = 1)
        val later = course.copy(name = "研讨", startSection = 2)
        val replaced = course.copy(name = "被替代", day = 2)
        val s = Schedule(
            listOf(early, later, replaced),
            mapOf(1 to Schedule.Period(LocalTime.of(0, 15), LocalTime.of(0, 50))),
            monday, emptyMap(), emptyMap(), calendar = cal,
        )
        val slots = CalendarExport.occurrences(s)
        assertEquals(listOf(early, later), slots.map { it.course })
        assertTrue(slots.all { it.date == monday.plusDays(1) })

        val stamp = Instant.parse("2026-09-01T00:00:00Z")
        val lines = CalendarExport.icsContent(s, stamp).split("\r\n")
        assertEquals(2, lines.count { it == "BEGIN:VEVENT" })
        assertEquals(2, lines.filter { it.startsWith("UID:") }.distinct().size)
        assertEquals(1, lines.count { it == "DTSTART:20260907T161500Z" })
        assertEquals(1, lines.count { it == "DTEND:20260907T165000Z" })
        assertEquals(1, lines.count { it == "DTSTART:20260908T004500Z" })
    }
}
