package top.nyqking.kb
import org.junit.Test
import org.junit.Assert.*
import java.time.LocalDate
class AuditTest {
    val mon=LocalDate.parse("2026-09-07")
    val c=Schedule.Course("物理","A","",1,1,2,setOf(1))
    fun sch(vararg cs: Schedule.Course)=Schedule(cs.toList(),emptyMap(),mon,emptyMap(),emptyMap())
    @Test fun changedRoomOfOddWeek() {
        val even=c.copy(weeks=setOf(2),room="B")
        assertFalse(ScheduleDiff.compute(sch(c,even),sch(c.copy(room="C"),even)).isEmpty())
    }
    @Test fun weekendMakeup() {
        val cal=SchoolCalendar.parse("""{"days":{"2026-09-12":{"as":"2026-09-07"}}}""")
        val s=Schedule(listOf(c.copy(weeks=setOf(1,2))),emptyMap(),mon,emptyMap(),emptyMap(),calendar=cal)
        assertEquals(1,s.slotsOn(mon.plusDays(5)).size)
        assertEquals(1,s.currentDisplayWeek(mon.plusDays(5)))
    }
    @Test fun semesterShare() {
        val s=Schedule(listOf(c),emptyMap(),mon,emptyMap(),emptyMap(),overrides=mapOf(Schedule.occurrenceKey(c,1) to Schedule.SessionOverride(day=2)))
        val remote=ShareCodec.toSchedule(ShareCodec.parse(ShareCodec.courses(s,"")) as ShareCodec.Shared.Courses,SchoolCalendar.EMPTY)
        assertEquals(s.slotsOn(mon.plusDays(1)).size,remote.slotsOn(mon.plusDays(1)).size)
    }
    @Test fun noTermStart() {
        val s=Schedule(listOf(c),emptyMap(),null,emptyMap(),emptyMap())
        assertTrue(CalendarExport.occurrences(s).isEmpty())
    }
    @Test fun clashWithRescheduled() {
        val s=Schedule(listOf(c),emptyMap(),mon,emptyMap(),emptyMap(),overrides=mapOf(Schedule.occurrenceKey(c,1) to Schedule.SessionOverride(day=2)))
        assertEquals(1,s.slotsOn(mon.plusDays(1)).size)
        assertFalse(CourseEditor.isFree(s, CourseSlot(2,1,2),setOf(1),null))
    }
}
