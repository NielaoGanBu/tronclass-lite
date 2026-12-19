package top.nyqking.kb

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ScheduleStoreTest {
    private fun data(term: String) = JSONObject(
        """{"term":{"xnm":"2026","xqm":"$term"},"courses":[{"name":"物理","day":1,"startSection":1,"endSection":2,"weeks":[1]}]}"""
    )

    @Test fun personalDataStaysWithItsTerm() {
        val old = ScheduleStore.merge(null, data("3"), "A")
            .put("notes", JSONObject().put("物理", "笔记"))
        val next = ScheduleStore.merge(old, data("12"), "A")
        assertFalse(next.has("notes"))
        assertFalse(ScheduleStore.merge(next, data("3"), "B").has("notes"))
        val restored = ScheduleStore.merge(next, data("3"), "A")
        assertEquals("笔记", restored.getJSONObject("notes").getString("物理"))
    }

    @Test fun onlyReuseDatesForSameTermAndAccount() {
        val old = ScheduleStore.merge(null, data("3").put("calendar", JSONObject().put("start", "2026-09-07")), "A")
        fun refreshed(term: String, user: String) =
            ScheduleStore.merge(old, data(term), user).getJSONObject("data").has("calendar")
        assertTrue(refreshed("3", "A"))
        assertFalse(refreshed("12", "A"))
        assertFalse(refreshed("3", "B"))
    }

    @Test(expected = ScheduleApi.Rejected::class)
    fun emptyRefreshKeepsPreviousSchedule() {
        val old = ScheduleStore.merge(null, data("3"), "A")
        ScheduleStore.merge(old, data("3").put("courses", org.json.JSONArray()), "A")
    }

    @Test fun calendarAndTimesAreIsolated() {
        val monday = java.time.LocalDate.parse("2026-09-07")
        val makeup = monday.plusDays(5)
        val calendar = SchoolCalendar.parse("""{"days":{"2026-09-07":{"off":true},"2026-09-12":{"as":"2026-09-07"}}}""")
        val settings = ClassReminders.Settings(enabled = true)
        for (school in listOf(null, "usst", "shu", "zjgsu", "shnu", "shmtu", "ecust", "xjtlu", "custom-zf", "custom-qz", "custom-eams")) {
            val raw = data("3").put("school", school).put("calendar", JSONObject().put("start", monday.toString()))
            val schedule = Schedule.parse(JSONObject().put("data", raw), calendar)
            val usst = school == null || school == "usst"
            val date = if (usst) makeup else monday
            assertTrue(schedule.slotsOn(if (usst) monday else makeup).isEmpty())
            val slot = schedule.slotsOn(date).single()
            assertEquals(listOf(slot), CalendarExport.occurrences(schedule))
            assertEquals(slot.startAt.minusMinutes(settings.leadMinutes.toLong()), ClassReminders.findNextEvent(schedule, settings, monday.atStartOfDay())?.fireAt)
            assertEquals(usst, schedule.weekView(1).offDays.containsKey(1))
            assertEquals(if (usst) Schedule.PeriodSource.USST_DEFAULT else Schedule.PeriodSource.UNCONFIRMED, schedule.periodSource)
            assertEquals(if (usst) "09:25" else "09:45", slot.end.toString())
        }
    }

    @Test fun localDataNeedsTheSameSchoolProfileAndRawTerm() {
        fun imported(id: String, code: String, school: String = "custom-zf") =
            data("3").put("school", school).put("scheduleId", id).put("rawTermCode", code)
        val old = ScheduleStore.merge(null, imported("one", "S1"), "@custom-zf")
        val personal = listOf("notes", "must", "custom", "overrides")
        personal.forEach { old.put(it, "private") }
        for (different in listOf(imported("two", "S1"), imported("one", "S1", "shu"), imported("one", "S2"))) {
            val next = ScheduleStore.merge(old, different, "@custom-zf")
            assertTrue(personal.none { next.has(it) })
        }
        val second = ScheduleStore.merge(old, imported("one", "S2"), "@custom-zf")
        val first = ScheduleStore.merge(second, imported("one", "S1"), "@custom-zf")
        personal.forEach { assertEquals("private", first.getString(it)) }
    }

    @Test fun emptyNewTermDoesNotTouchArchive() {
        val old = ScheduleStore.merge(null, data("3"), "A")
        assertThrows(ScheduleApi.Rejected::class.java) {
            ScheduleStore.merge(old, data("12").put("courses", org.json.JSONArray()), "A")
        }
        assertEquals(0, old.getJSONObject("terms").length())
    }
}
