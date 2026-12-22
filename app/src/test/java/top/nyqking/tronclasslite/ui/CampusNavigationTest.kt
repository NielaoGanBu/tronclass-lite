package top.nyqking.tronclasslite.ui

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.nyqking.kb.ScheduleNavigation
import top.nyqking.tronclasslite.MainActivity
import top.nyqking.tronclasslite.campusAction
import top.nyqking.tronclasslite.data.TodoItem

class CampusNavigationTest {
    @Test fun fourSchoolPagesCoverAllDestinationsExceptTheDedicatedRollcallAction() {
        val pages = DockPage.pages(usst = true)
        assertEquals(listOf("今天", "课表", "学习", "校园"), pages.map { it.label })
        assertEquals(DockPage.Study, pages.single { LiteTab.Tasks in it })
        assertEquals(DockPage.Study, pages.single { LiteTab.Courses in it })
        assertTrue(pages.none { LiteTab.Rollcall in it })
        for (tab in LiteTab.entries - LiteTab.Rollcall) {
            val page = pages.single { tab in it }
            assertEquals(tab, page.target(tab))
        }
        assertEquals(LiteTab.Tasks, DockPage.Study.target(LiteTab.Today))
        assertEquals(LiteTab.Courses, DockPage.Study.target(LiteTab.Courses))
    }

    @Test fun customSiteOnlyGetsTheOriginalClassroomPages() {
        val other = DockPage.pages(usst = false)
        assertEquals(listOf(LiteTab.Rollcall, LiteTab.Tasks, LiteTab.Courses), other.map { it.section })
        assertFalse(other.any { it.section.academic })
        assertEquals(LiteTab.Tasks, DockPage.Tasks.target(LiteTab.Courses))
        assertEquals(LiteTab.Courses, DockPage.Courses.target(LiteTab.Tasks))
    }

    @Test fun notificationWidgetsAndTileDoNotDependOnOrdinalOrAcceptArbitraryTargets() {
        assertEquals(LiteTab.Rollcall, campusAction(MainActivity.OPEN_ROLLCALL))
        assertEquals(LiteTab.Today, campusAction(ScheduleNavigation.TODAY))
        assertEquals(LiteTab.Schedule, campusAction(ScheduleNavigation.WEEK))
        assertEquals(LiteTab.Tools, campusAction(ScheduleNavigation.SELECTION))
        for (other in listOf(null, "0", "3", "android.intent.action.VIEW", "ssgl.usst.edu.cn", "SHOW_WEEK")) {
            assertNull(campusAction(other))
        }
    }

    @Test fun aPastOrUnknownDeadlineCannotBuryTheNextSubmission() {
        val at = Instant.parse("2026-12-19T14:00:00Z")
        fun todo(delta: Long) = TodoItem(delta, endTime = at.plusSeconds(delta).toString())
        val invalid = TodoItem(1234, endTime = "invalid")
        val now = at.toEpochMilli()
        val list = listOf(invalid, TodoItem(123), todo(-60), todo(-1))
        assertEquals(todo(-1), nextDeadline(list, now))
        assertEquals(todo(30), nextDeadline(list + todo(120) + todo(30), now))
        assertEquals(todo(0), nextDeadline(list + todo(0), now))
        assertNull(nextDeadline(listOf(invalid, TodoItem(0)), now))
    }
}
