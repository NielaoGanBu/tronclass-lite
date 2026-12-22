package top.nyqking.kb

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.nyqking.kb.SelectionRound.Grade
import top.nyqking.kb.SelectionRound.Phase

class SelectionRoundTest {
    private fun at(text: String) = Instant.parse("2026-12-${text.replace(' ', 'T')}+08:00")
    private fun state(text: String, grade: Grade? = Grade.G2024) = SelectionRound.status(at(text), grade)

    @Test fun previewAndUnknownGradeNeverImplyPersonalEligibility() {
        assertEquals(Phase.BEFORE, state("18 07:59:59").phase)
        assertEquals(Phase.PREVIEW, state("18 08:00:00", null).phase)
        assertEquals(Phase.PREVIEW, state("21 07:59:59").phase)
        assertEquals(Phase.WAITING, state("21 08:00:00").phase)
        assertEquals(Phase.CHOOSE_GRADE, state("21 14:00:00", null).phase)
        assertNull(state("21 14:00:00", null).next)
        assertEquals(at("23 12:30:00"), state("21 12:30:00", Grade.OTHER).next)
        assertEquals(Phase.OPEN, state("23 12:30:00", null).phase)
    }

    @Test fun bothPriorityGroupsKeepTheirOwnIntervalAndTheGapBeforeAllGrades() {
        for (g in listOf(Grade.G2023, Grade.G2026)) {
            assertEquals(at("21 12:30:00"), state("21 12:29:59", g).next)
            assertEquals(Phase.OPEN, state("21 12:30:00", g).phase)
            assertEquals(Phase.OPEN, state("22 10:59:59", g).phase)
            assertEquals(Phase.WAITING, state("22 11:00:00", g).phase)
            assertEquals(at("23 12:30:00"), state("22 12:30:00", g).next)
        }
        for (g in listOf(Grade.G2024, Grade.G2025)) {
            assertEquals(at("22 12:30:00"), state("21 12:30:00", g).next)
            assertEquals(Phase.WAITING, state("22 12:29:59", g).phase)
            assertEquals(Phase.OPEN, state("22 12:30:00", g).phase)
            assertEquals(at("23 11:00:00"), state("23 10:59:59", g).until)
            assertEquals(Phase.WAITING, state("23 11:00:00", g).phase)
            assertEquals(at("23 12:30:00"), state("23 11:00:00", g).next)
        }
    }

    @Test fun quietHoursAreSplitAcrossMidnightEvenOnTheFinalMorning() {
        for ((day, grade) in listOf(21 to Grade.G2023, 22 to Grade.G2025, 23 to Grade.OTHER, 24 to Grade.G2026)) {
            val next = at("${day + 1} 06:00:00")
            assertEquals(at("$day 23:00:00"), state("$day 22:59:59", grade).until)
            assertEquals(Phase.NIGHT, state("$day 23:00:00", grade).phase)
            assertEquals(next, state("$day 23:00:00", grade).next)
            assertEquals(Phase.NIGHT, state("${day + 1} 05:59:59", grade).phase)
            assertEquals(Phase.OPEN, SelectionRound.status(next, grade).phase)
            assertTrue(SelectionRound.isOpening(next, grade))
            assertFalse(SelectionRound.isOpening(next.plusSeconds(1), grade))
        }
        assertEquals(Phase.WAITING, state("21 23:00:00").phase)
    }

    @Test fun allGradesAndExpirationAreBoundedByTheActualAcademicNotice() {
        for (g in Grade.entries) {
            assertEquals(Phase.WAITING, state("23 12:29:59", g).phase)
            assertEquals(Phase.OPEN, state("23 12:30:00", g).phase)
            assertNull(state("25 15:59:59", g).next)
            assertEquals(Phase.ENDED, state("25 16:00:00", g).phase)
            val stale = SelectionRound.status(Instant.parse("2027-12-22T04:30:00Z"), g)
            assertEquals(Phase.ENDED, stale.phase)
            assertNull(stale.next)
        }
    }

    @Test fun clockIsTiedToShanghaiAndRoundsUpPartialSeconds() {
        val opening = Instant.parse("2026-12-22T04:30:00Z")
        assertEquals(ZoneId.of("Asia/Shanghai"), SelectionRound.zone)
        assertEquals("12 月 22 日 12:30", SelectionRound.label(opening))
        assertEquals("00:00:01", SelectionRound.countdown(opening.minusMillis(2), opening))
        assertEquals("1 天 01:01:01", SelectionRound.countdown(opening.minusSeconds(90061), opening))
        assertEquals("00:00:00", SelectionRound.countdown(opening.plusMillis(2), opening))
    }

    @Test fun linkIsTheSchoolEntryAndNoQueryParametersIdentifyAnAccount() {
        val url = java.net.URI(SelectionRound.ENTRY)
        assertTrue(UsstPortal.Service.ACADEMIC.returned(url.toString()))
        assertEquals("/jwglxt/xsxk/zzxkyzb_cxZzxkYzbIndex.html", url.path)
        assertEquals("gnmkdm=N253512&layout=default", url.rawQuery)
    }
}
