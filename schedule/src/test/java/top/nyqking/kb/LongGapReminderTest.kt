package top.nyqking.kb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class LongGapReminderTest {
    private val monday = LocalDate.parse("2026-09-07")
    private val settings = ClassReminders.Settings(enabled = true, leadMinutes = 15)
    private val course = Schedule.Course("实验", "A", "", 2, 1, 2, setOf(3))
    private val event = AgendaItem(
        id = "meeting", kind = AgendaItem.Kind.EVENT, title = "例会",
        date = monday.plusDays(61), start = LocalTime.of(0, 10), remind = 15,
    )

    @Test
    fun nextClassCanBeMoreThanTwoWeeksAway() {
        val s = Schedule(listOf(course), emptyMap(), monday, emptyMap(), emptyMap())
        val at = monday.plusDays(15).atTime(7, 45)
        val next = ClassReminders.findNextEvent(s, settings, monday.atStartOfDay())
        assertEquals(at, next?.fireAt)
        assertNull(ClassReminders.findNextEvent(s, settings, at))
    }

    @Test
    fun holidaysAndCancelledSessionsDoNotStopTheSearch() {
        val c = course.copy(weeks = setOf(1, 2, 4))
        val s = Schedule(
            listOf(c), emptyMap(), monday, emptyMap(), emptyMap(),
            calendar = SchoolCalendar.parse("""{"days":{"2026-09-08":{"off":true}}}"""),
            overrides = mapOf(Schedule.occurrenceKey(c, 2) to Schedule.SessionOverride(cancelled = true)),
        )
        val batch = ClassReminders.nextBatch(s, settings, monday.atStartOfDay(), emptyList())
        assertEquals(monday.plusDays(22).atTime(7, 45), batch.single().fireAt)
        assertTrue(ClassReminders.nextBatch(s, settings, batch.single().fireAt, emptyList()).isEmpty())
    }

    @Test
    fun oneOffAndFirstWeeklyOccurrenceBeyondSixtyDaysAreNotLost() {
        val at = monday.plusDays(60).atTime(23, 55)
        for (weekly in listOf(false, true)) {
            val item = event.copy(weekly = weekly, until = event.date)
            val next = ClassReminders.agendaEvents(listOf(item), monday.atStartOfDay()).single()
            assertEquals(at, next.fireAt)
            assertEquals(event.date, next.slot.date)
            assertTrue(ClassReminders.agendaEvents(listOf(item), at).isEmpty())
            assertTrue(ClassReminders.agendaEvents(listOf(item.copy(remind = -1)), monday.atStartOfDay()).isEmpty())
        }
    }

    @Test
    fun weeklyReminderSkipsFiredOccurrenceAndIncludesTheFinalDate() {
        val last = monday.plusWeeks(50)
        val item = event.copy(date = monday, weekly = true, until = last, remind = 1440)
        val at = last.minusDays(1).atTime(item.start)
        val previous = at.minusWeeks(1)
        assertEquals(previous, ClassReminders.agendaEvents(listOf(item), previous.minusSeconds(1)).single().fireAt)
        assertEquals(at, ClassReminders.agendaEvents(listOf(item), previous).single().fireAt)
        assertTrue(ClassReminders.agendaEvents(listOf(item), at).isEmpty())
        assertTrue(ClassReminders.agendaEvents(listOf(item.copy(until = last.minusDays(1))), previous).isEmpty())
    }

    @Test
    fun simultaneousMidnightPreWarningAndNormalAlertStayTogether() {
        val late = course.copy(name = "晚课", day = 1, endSection = 1)
        val early = course.copy(startSection = 2)
        val s = Schedule(
            listOf(late, early),
            mapOf(
                1 to Schedule.Period(LocalTime.of(23, 55), LocalTime.of(23, 59)),
                2 to Schedule.Period(LocalTime.of(0, 10), LocalTime.of(0, 50)),
            ),
            monday, mapOf(early.name to "签到"), emptyMap(),
        )
        val at = monday.plusWeeks(2).atTime(23, 40)
        val batch = ClassReminders.nextBatch(s, settings, monday.atStartOfDay(), emptyList())
        assertEquals(listOf(early.name, late.name), batch.map { it.slot.course.name })
        assertTrue(batch.first().isEarlyWarning)
        assertTrue(batch.all { it.fireAt == at })
        val next = ClassReminders.nextBatch(s, settings, at, emptyList()).single()
        assertFalse(next.isEarlyWarning)
        assertEquals(at.plusMinutes(15), next.fireAt)
    }
}
