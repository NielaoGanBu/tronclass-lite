package top.nyqking.kb
import org.junit.Test
import org.junit.Assert.*
import java.time.LocalDate
import java.time.LocalTime
class ReminderAuditTest {
    @Test fun twoExamsOnOneDay() {
        val day=LocalDate.parse("2026-09-07")
        val exams=listOf(8,14).map{Schedule.Exam("科目$it","",day,LocalTime.of(it,0),LocalTime.of(it+1,0),"","","")}
        val s=Schedule(emptyList(),emptyMap(),day,emptyMap(),emptyMap(),exams=exams)
        val at=day.minusDays(1).atTime(21,0)
        val settings=ClassReminders.Settings(enabled=true)
        assertEquals(2,ClassReminders.examEvents(s,at.minusMinutes(1)).count{it.fireAt==at})
        val batch = ClassReminders.nextBatch(s, settings, at.minusMinutes(1), emptyList())
        assertEquals(listOf("科目8", "科目14"), batch.map { it.slot.course.name })
        assertTrue(batch.all { it.fireAt == at })
    }
}
