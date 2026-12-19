package top.nyqking.kb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class TodayTimelineTest {
    private val monday = LocalDate.parse("2026-12-14")
    private fun time(value: String) = LocalTime.parse(value)
    private fun now(value: String) = monday.atTime(time(value)).atZone(SCHOOL_ZONE)
    private fun course(start: String, end: String) = Schedule.Course(
        "程序设计", "C204", "", 1, 1, 1, setOf(1), exactTime = Schedule.Period(time(start), time(end)),
    )
    private fun exam(date: LocalDate?, start: String = "10:00", end: String = "11:00") =
        Schedule.Exam("物理", "期末", date, time(start), time(end), "", "", "")
    private fun schedule(vararg classes: Schedule.Course, exams: List<Schedule.Exam> = emptyList()) =
        Schedule(classes.toList(), emptyMap(), monday, emptyMap(), emptyMap(), exams = exams)
    private fun day(vararg classes: Schedule.Course) =
        todayWeek(schedule(*classes), monday, SCHOOL_ZONE).first()
    private fun task(at: String, date: LocalDate = monday) =
        AgendaItem(kind = AgendaItem.Kind.TASK, title = "实验报告", date = date, start = time(at))

    @Test
    fun interleavesClassesExamsRecurrencesAndCompletedDeadlines() {
        val schedule = schedule(course("08:00", "08:45"), course("13:00", "14:00"), exams = listOf(exam(monday)))
        val meeting = AgendaItem(
            kind = AgendaItem.Kind.EVENT, title = "组会", date = monday.minusWeeks(2),
            start = time("09:00"), end = time("09:30"), weekly = true,
        )
        val due = task("12:00").copy(done = true)
        val rows = todayTimeline(todayWeek(schedule, monday, SCHOOL_ZONE).first(),
            listOf(due, task("09:00", monday.plusDays(1)), meeting), now("09:15"))
        val events = rows.filterIsInstance<TimelineRow.Event>()
        assertEquals(listOf("08:00", "09:00", "10:00", "12:00", "13:00").map { now(it).toInstant() },
            events.map { it.start })
        assertSame(meeting, (events[1] as TimelineRow.Event.Personal).item)
        assertSame(schedule.exams.single(), (events[2] as TimelineRow.Event.Exam).exam)
        assertSame(due, (events[3] as TimelineRow.Event.Personal).item)
        assertEquals(events[3].start, events[3].end)
    }

    @Test
    fun gapThresholdIncludesThirtyMinutesAndIgnoresOverlappingIntervals() {
        val day = day(
            course("08:00", "10:00"), course("08:30", "09:00"), course("10:29", "11:00"),
            course("11:30", "11:40"), course("13:30", "14:00"), course("15:00", "15:10"),
        )
        val gaps = todayTimeline(day, listOf(task("09:05")), now("10:00")).filterIsInstance<TimelineRow.Gap>()
        assertEquals(listOf("30m", "1h 50m", "1h"), gaps.map { it.label })
        assertEquals(now("11:00").toInstant(), gaps.first().start)
    }

    @Test
    fun nowFollowsStartedEventsAndGapsOnlyOnToday() {
        val day = day(course("08:00", "09:00"), course("10:00", "11:00"))
        for ((at, index) in listOf("07:00" to 0, "08:00" to 1, "08:30" to 1, "09:30" to 2, "11:00" to 3)) {
            val rows = todayTimeline(day, emptyList(), now(at))
            assertEquals(at, index, rows.indexOf(TimelineRow.Now))
            assertEquals(1, rows.count { it == TimelineRow.Now })
        }
        assertTrue(TimelineRow.Now !in todayTimeline(day, emptyList(), now("08:00").plusDays(1)))
    }

    @Test
    fun losAngelesSundayAlignsMondaySchoolEventsWithDeviceLocalAgenda() {
        val zone = ZoneId.of("America/Los_Angeles")
        val sunday = monday.minusDays(1)
        val schedule = schedule(course("08:00", "09:00"), exams = listOf(exam(monday), exam(null)))
        val week = todayWeek(schedule, sunday, zone)
        assertEquals((1..7).toList(), week.map { it.date.dayOfWeek.value })
        assertEquals(sunday, week.single { it.exams.isNotEmpty() }.date)
        assertEquals(sunday, week.single { it.slots.isNotEmpty() }.date)
        val now = sunday.atTime(17, 0).atZone(zone)
        val rows = todayTimeline(week.last(), listOf(task("17:30", sunday)), now)
        assertEquals(listOf(16, 17, 18), rows.filterIsInstance<TimelineRow.Event>().map { it.start.atZone(zone).hour })
        assertEquals(now.toInstant().plusSeconds(1800), rows.filterIsInstance<TimelineRow.Event.Personal>().single().start)
    }

    @Test
    fun midnightOverlapIsVisibleOnceOnEachLocalDay() {
        val zone = ZoneId.of("America/Los_Angeles")
        val schedule = schedule(course("15:30", "16:30"), exams = listOf(exam(monday, "15:45", "16:15")))
        val sunday = todayWeek(schedule, monday.minusDays(1), zone).last()
        val next = todayWeek(schedule, monday, zone).first()
        assertEquals(sunday.slots.single(), next.slots.single())
        assertSame(sunday.exams.single(), next.exams.single())
        val now = monday.atTime(0, 5).atZone(zone)
        val rows = todayTimeline(next, emptyList(), now)
        assertEquals(2, rows.indexOf(TimelineRow.Now))
        assertEquals(3, rows.size)
    }

    @Test
    fun repeatedHourUsesInstantOrderEvenWhenTheClockReadsEarlier() {
        val zone = ZoneId.of("America/Los_Angeles")
        val date = LocalDate.parse("2026-11-01")
        val schedule = schedule(exams = listOf(exam(date, "17:15", "18:00")))
        val day = todayWeek(schedule, date, zone).last()
        val now = date.atTime(1, 5).atZone(zone).withLaterOffsetAtOverlap()
        val rows = todayTimeline(day, listOf(task("01:50", date)), now)
        assertTrue(rows[0] is TimelineRow.Event.Personal)
        assertEquals(TimelineRow.Now, rows[1])
        assertTrue(rows[2] is TimelineRow.Event.Exam)
    }

    @Test
    fun summarySkipsSelectedDayAndUnannouncedExamsAndIncludesTheTwentyFirstDay() {
        val last = exam(monday.plusDays(21))
        val schedule = schedule(exams = listOf(exam(null), exam(monday), last, exam(monday.plusDays(22))))
        val day = todayWeek(schedule, monday, SCHOOL_ZONE).first()
        assertSame(last, nextExamOutsideDay(schedule, day, now("09:00")))
        assertEquals(null, nextExamOutsideDay(schedule, day, now("09:00").minusDays(1)))
    }
}
