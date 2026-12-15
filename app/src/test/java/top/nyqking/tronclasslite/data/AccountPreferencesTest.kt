package top.nyqking.tronclasslite.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountPreferencesTest {
    private val disk = mutableMapOf<String, String>()
    private fun prefs(site: String, id: Long) = AccountPreferences(accountKey(site, id), disk::get, disk::set)

    @Test fun hiddenWinsAndRestoringPreservesPinsAndApiOrder() {
        val original = (1L..5L).map { Course(it) }
        val display = CourseDisplay().togglePin(5).togglePin(3).toggleHidden(3).toggleHidden(2)
        val (shown, hidden) = display.arrange(original)
        assertEquals(listOf(5L, 1L, 4L), shown.map { it.id })
        assertEquals(listOf(2L, 3L), hidden.map { it.id })
        assertEquals(listOf(3L, 5L, 1L, 4L), display.toggleHidden(3).arrange(original).first.map { it.id })
        assertEquals((1L..5L).toList(), original.map { it.id })
    }

    @Test fun readHistoryRefreshesRecencyAndKeepsNewestFiveHundredPerAccount() {
        val account = prefs("a", 1)
        val first = account.markRead(emptyList(), (500L downTo 1L).toList())
        val recent = account.markRead(first, listOf(501, 1, 1, -1, 0))
        assertEquals(listOf(501L, 1L, 500L), recent.take(3))
        assertEquals(500, recent.size)
        assertEquals(3L, recent.last())
        assertEquals(recent, prefs("a", 1).readBulletins())
        assertEquals(emptyList<Long>(), prefs("b", 1).readBulletins())
        assertEquals(emptyList<Long>(), prefs("a", 2).readBulletins())
    }

    @Test fun markAllCoversLargeCoursesWithoutEvictingRecentReadsOrFutureItems() {
        val prefs = prefs("a", 1)
        val feed = (1L..750L).map { BulletinItem(id = it, courseId = 7) }.reversed()
        prefs.markRead(emptyList(), listOf(1200))
        val marked = prefs.markCourseRead(prefs.history(), 7, feed + BulletinItem(id = 900, courseId = 8))
        assertTrue(feed.all { it in marked })
        assertFalse(BulletinItem(id = 751, courseId = 7) in marked)
        assertFalse(BulletinItem(id = 500, courseId = 8) in marked)
        assertEquals(listOf(1200L), marked.recent)
        assertEquals(marked, prefs.markCourseRead(marked, 7, feed.drop(50)))
        assertEquals(marked, prefs("a", 1).history())
        assertFalse(feed.first() in prefs("a", 2).history())
        assertFalse(feed.first() in prefs("b", 1).history())
    }

    @Test fun schoolAndAccountIsolateDisplay() {
        val display = CourseDisplay(setOf(2), setOf(9))
        prefs("a", 1).save(display)
        assertEquals(display, prefs("a", 1).courses())
        assertEquals(CourseDisplay(), prefs("a", 2).courses())
        assertEquals(CourseDisplay(), prefs("b", 1).courses())
    }
}
