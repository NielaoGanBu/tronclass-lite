package top.nyqking.kb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class ClassReminderTimeZoneTest {
    private val studentSchedule = Schedule(
        courses = listOf(Schedule.Course("程序设计", "C204", "", 1, 1, 1, setOf(1))),
        periods = mapOf(1 to Schedule.Period(LocalTime.of(8, 5), LocalTime.of(8, 50))),
        termMonday = LocalDate.parse("2026-12-07"),
        mustAll = mapOf("程序设计" to "签到"),
        mustOne = emptyMap(),
    )
    private val settings = ClassReminders.Settings(enabled = true, leadMinutes = 10, mustExtraEarly = false)

    @Test
    fun examAlarmUsesFirstOneFifteenForExamAtSecondOneFifteen() {
        val zone = ZoneId.of("America/Los_Angeles")
        val exam = Schedule.Exam(
            "程序设计", "期末", LocalDate.parse("2026-11-01"), LocalTime.of(17, 15), LocalTime.of(18, 45),
            "C204", "", "",
        )
        val schedule = Schedule(emptyList(), emptyMap(), null, emptyMap(), emptyMap(), exams = listOf(exam))
        val reminder = checkNotNull(ClassReminders.findNextEvent(
            schedule, settings, Instant.parse("2026-11-01T08:00:00Z"), emptyList(), zone,
        ))
        assertEquals(ClassReminders.KIND_EXAM, reminder.kind)
        assertEquals(Instant.parse("2026-11-01T08:15:00Z"), reminder.fireInstant(zone))
        assertEquals(Instant.parse("2026-11-01T09:15:00Z"), reminder.startInstant(zone))
        assertEquals(null, ClassReminders.findNextEvent(
            schedule, settings, Instant.parse("2026-11-01T08:30:00Z"), emptyList(), zone,
        ))
    }

    @Test
    fun markedCourseFiresAtTheSameInstantInDifferentDeviceTimeZones() {
        for (zone in listOf("Asia/Shanghai", "America/Los_Angeles", "Pacific/Auckland")) {
            val deviceZone = ZoneId.of(zone)
            val reminder = checkNotNull(ClassReminders.findNextEvent(
                studentSchedule, settings, Instant.parse("2026-12-06T23:45:00Z"),
                emptyList(), deviceZone,
            ))
            assertTrue(reminder.isMust)
            assertEquals(Instant.parse("2026-12-06T23:55:00Z"), reminder.fireInstant(deviceZone))
            assertEquals(Instant.parse("2026-12-07T00:05:00Z").toEpochMilli(),
                ClassReminders.Alert.of(reminder, deviceZone).startAt)
        }
    }

    @Test
    fun remindersAtTheSameInstantStayInOneBatchAcrossZones() {
        val zone = ZoneId.of("America/Los_Angeles")
        val event = AgendaItem(
            kind = AgendaItem.Kind.EVENT, title = "个人日程", date = LocalDate.parse("2026-12-06"),
            start = LocalTime.of(16, 5), remind = 10,
        )
        val batch = ClassReminders.nextBatch(
            studentSchedule, settings, Instant.parse("2026-12-06T23:45:00Z"), listOf(event), zone,
        )
        assertEquals(listOf(ClassReminders.KIND_CLASS, ClassReminders.KIND_EVENT), batch.map { it.kind })
    }

    @Test
    fun schoolAlarmsAndDeviceLocalAgendaAreOrderedByActualTime() {
        val zone = ZoneId.of("America/Los_Angeles")
        val event = AgendaItem(
            kind = AgendaItem.Kind.EVENT, title = "个人日程", date = LocalDate.parse("2026-12-06"),
            start = LocalTime.of(16, 0), remind = 10,
        )
        val first = checkNotNull(ClassReminders.findNextEvent(
            studentSchedule, settings, Instant.parse("2026-12-06T23:45:00Z"), listOf(event), zone,
        ))
        assertEquals(ClassReminders.KIND_EVENT, first.kind)
        assertEquals(Instant.parse("2026-12-06T23:50:00Z"), first.fireInstant(zone))
        val second = checkNotNull(ClassReminders.findNextEvent(
            studentSchedule, settings, Instant.parse("2026-12-06T23:51:00Z"), listOf(event), zone,
        ))
        assertEquals(ClassReminders.KIND_CLASS, second.kind)
        assertEquals(Instant.parse("2026-12-06T23:55:00Z"), second.fireInstant(zone))
    }
}
