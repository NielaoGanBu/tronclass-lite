package top.nyqking.tronclasslite.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import top.nyqking.tronclasslite.data.AccountPreferences
import top.nyqking.tronclasslite.data.Course
import top.nyqking.tronclasslite.data.CourseHubData
import top.nyqking.tronclasslite.data.CourseStats
import top.nyqking.tronclasslite.data.Module
import top.nyqking.tronclasslite.data.SessionEpoch
import top.nyqking.tronclasslite.data.SessionExpiredException
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

@OptIn(ExperimentalCoroutinesApi::class)
class CourseBrowsingTest {
    @Test fun sectionMovesAcrossRowsAndStopsAtEdges() {
        val original = CourseSection.entries
        val moved = original.moveSection(3, 2)
        assertEquals(CourseSection.Interact, moved[2])
        assertEquals(CourseSection.Forum, moved[3])
        assertEquals(original, moved.moveSection(2, 3))
        assertEquals(moved, moved.moveSection(0, -1))
        assertEquals(moved, moved.moveSection(5, 6))
    }

    @Test fun sectionOrderSurvivesReloadAndIsAccountScoped() {
        val saved = mutableMapOf<String, String>()
        fun prefs(key: String) = AccountPreferences(key, saved::get) { name, value -> saved[name] = value }
        val custom = CourseSection.entries.reversed()
        prefs("a").saveSectionOrder(custom.map { it.id })
        assertEquals(custom, CourseSection.restoreOrder(prefs("a").sectionOrder()))
        assertEquals(CourseSection.entries, CourseSection.restoreOrder(prefs("b").sectionOrder()))
        prefs("a").saveSectionOrder(CourseSection.entries.map { it.id })
        assertEquals(CourseSection.entries, CourseSection.restoreOrder(prefs("a").sectionOrder()))
    }

    @Test fun partialSectionOrderDropsUnknownAndDuplicateIdsAndAppendsMissingTiles() {
        val restored = CourseSection.restoreOrder(listOf("rollcalls", "unknown", "rollcalls"))
        assertEquals(listOf(CourseSection.Rollcalls) + CourseSection.entries.dropLast(1), restored)
    }

    private class Fixture(scope: TestScope) {
        val epoch = SessionEpoch()
        val requests = mutableListOf<Long>()
        val notices = mutableListOf<String>()
        var expired = 0
        var response: suspend () -> CourseHubData = { CourseHubData() }
        val browser = CourseBrowsing(
            scope.backgroundScope, epoch,
            loadHub = { id, _ -> requests += id; response() },
            onExpired = { expired++ },
            onError = { notices += it },
        )

        fun open(id: Long = 1L): CoursePageState =
            browser.page(Course(id, "课程$id")).also(browser::enter)
    }

    @Test
    fun childRoutesReuseLoadedDataFiltersCollapsedModulesAndPixelOffset() = runTest {
        val f = Fixture(this)
        val original = CourseHubData(modules = listOf(Module(17)))
        f.response = { original }
        val page = f.open()
        runCurrent()
        page.section = CourseSection.Interact
        page.chapterFilter = 2
        page.interactFilter = 1
        page.collapsedModules[17L] = true
        page.list.requestScrollToItem(15, 387)

        val returned = f.open()
        assertSame(page, returned)
        assertSame(original, returned.hub)
        assertFalse(returned.loading)
        assertEquals(CourseSection.Interact, returned.section)
        assertEquals(2, returned.chapterFilter)
        assertEquals(1, returned.interactFilter)
        assertEquals(true, returned.collapsedModules[17L])
        assertEquals(15, returned.list.firstVisibleItemIndex)
        assertEquals(387, returned.list.firstVisibleItemScrollOffset)
        runCurrent()
        assertEquals(listOf(1L), f.requests)
    }

    @Test
    fun emptyCourseIsCachedAndConcurrentEntriesShareOneLoad() = runTest {
        val f = Fixture(this)
        val gate = CompletableDeferred<CourseHubData>()
        f.response = { gate.await() }
        val page = f.open()
        runCurrent()
        assertTrue(page.loading)
        assertSame(page, f.open())
        gate.complete(CourseHubData())
        runCurrent()
        assertEquals(CourseHubData(), f.open().hub)
        assertFalse(page.loading)
        runCurrent()
        assertEquals(listOf(1L), f.requests)
    }

    @Test
    fun manualRefreshRetainsOldContentAndUpdatesCacheInPlace() = runTest {
        val f = Fixture(this)
        val page = f.open()
        runCurrent()
        page.list.requestScrollToItem(18, 24)
        page.section = CourseSection.Forum
        page.collapsedModules[1L] = true
        page.collapsedModules[2L] = true
        val next = CourseHubData(modules = listOf(Module(2)))
        val gate = CompletableDeferred<CourseHubData>()
        f.response = { gate.await() }
        f.browser.refresh(page)
        runCurrent()
        assertTrue(page.loading)
        assertEquals(CourseHubData(), page.hub)
        gate.complete(next)
        runCurrent()
        assertSame(next, f.open().hub)
        assertEquals(setOf(2L), page.collapsedModules.keys)
        assertEquals(CourseSection.Forum, page.section)
        assertEquals(18, page.list.firstVisibleItemIndex)
        assertEquals(24, page.list.firstVisibleItemScrollOffset)
        assertFalse(page.loading)
        assertEquals(listOf(1L, 1L), f.requests)
    }

    @Test
    fun submissionSilentlyUpdatesOnlyAnAlreadyCachedCourse() = runTest {
        val f = Fixture(this)
        val page = f.open()
        runCurrent()
        val updated = CourseHubData(stats = CourseStats(completeness = 80))
        f.response = { updated }
        f.browser.changed(9)
        f.browser.changed(1)
        assertFalse(page.loading)
        assertEquals(CourseHubData(), f.open().hub)
        runCurrent()
        assertSame(updated, page.hub)
        assertEquals(listOf(1L, 1L), f.requests)
    }

    @Test
    fun failedInitialLoadCanRetryAndFailedRefreshKeepsExistingContent() = runTest {
        val f = Fixture(this)
        f.response = { error("offline") }
        val page = f.open()
        runCurrent()
        assertNull(page.hub)
        assertEquals("offline", page.error)
        assertFalse(page.loading)
        f.response = { CourseHubData() }
        f.browser.refresh(page)
        runCurrent()
        f.response = { error("offline") }
        f.browser.refresh(page)
        runCurrent()
        assertNull(page.error)
        assertEquals(CourseHubData(), page.hub)
        assertEquals(1, f.notices.size)
        f.browser.changed(1)
        runCurrent()
        assertEquals(1, f.notices.size)
        assertFalse(page.loading)
    }

    @Test
    fun sessionChangeDropsEveryCourseEvenWhenIdsAreReused() = runTest {
        val f = Fixture(this)
        val previous = f.open()
        val second = f.open(2)
        runCurrent()
        previous.section = CourseSection.Exams
        previous.list.requestScrollToItem(16, 50)
        previous.collapsedModules[4] = true
        f.epoch.advance()
        runCurrent()
        assertEquals(f.epoch.capture(), f.browser.session)
        val next = f.browser.page(Course(1))
        assertNotSame(previous, next)
        assertNotSame(second, f.browser.page(Course(2)))
        assertNull(next.hub)
        assertEquals(CourseSection.Chapters, next.section)
        assertTrue(next.collapsedModules.isEmpty())
        assertEquals(0, next.list.firstVisibleItemIndex)
        assertEquals(0, next.list.firstVisibleItemScrollOffset)
        f.browser.refresh(previous)
        runCurrent()
        assertEquals(listOf(1L, 2L), f.requests)
    }

    @Test
    fun lateExpiryFromPreviousSessionCannotLogOutNewAccount() = runTest {
        val f = Fixture(this)
        lateinit var old: Continuation<CourseHubData>
        f.response = { suspendCoroutine { old = it } }
        val previous = f.open()
        runCurrent()
        f.epoch.advance()
        f.response = { CourseHubData() }
        val next = f.open()
        runCurrent()
        old.resumeWithException(SessionExpiredException())
        runCurrent()
        assertNotSame(previous, next)
        assertEquals(0, f.expired)
        assertEquals(CourseHubData(), next.hub)
        assertTrue(previous.request!!.isCancelled)
    }

    @Test
    fun slowResponseFromCancelledRequestCannotOverwriteManualRefresh() = runTest {
        val f = Fixture(this)
        lateinit var old: Continuation<CourseHubData>
        f.response = { suspendCoroutine { old = it } }
        val page = f.open()
        runCurrent()
        val gate = CompletableDeferred<CourseHubData>()
        f.response = { gate.await() }
        f.browser.refresh(page)
        runCurrent()
        old.resume(CourseHubData(stats = CourseStats(completeness = 15)))
        runCurrent()
        assertNull(page.hub)
        assertTrue(page.loading)
        gate.complete(CourseHubData(stats = CourseStats(completeness = 75)))
        runCurrent()
        assertEquals(75, page.hub?.stats?.completeness)
        assertFalse(page.loading)
    }

    @Test
    fun leastRecentlyUsedCourseIsEvictedAndItsPendingLoadCancelled() = runTest {
        val f = Fixture(this)
        val first = f.open()
        runCurrent()
        val gate = CompletableDeferred<CourseHubData>()
        f.response = { gate.await() }
        val second = f.open(2)
        runCurrent()
        (3L..6L).forEach { f.browser.page(Course(it)) }
        assertSame(first, f.browser.page(Course(1)))
        f.browser.page(Course(7))
        runCurrent()
        assertTrue(second.request!!.isCancelled)
        assertSame(first, f.browser.page(Course(1)))
        assertNotSame(second, f.browser.page(Course(2)))
    }

    @Test
    fun homeUsesSeparatePositionsForBothLayoutsTasksAndAttendance() {
        val saved = mutableListOf<Boolean>()
        val home = HomeBrowseState(false) { saved += it }
        home.courseQuery = "数学"
        home.taskQuery = "报告"
        home.courses(home.grid).requestScrollToItem(24, 67)
        home.selectLayout(true)
        home.courses(home.grid).requestScrollToItem(10, 29)
        home.tasks.requestScrollToItem(14, 23)
        home.attendance.requestScrollToItem(8, 11)
        home.selectLayout(false)
        assertEquals(24, home.courses(home.grid).firstVisibleItemIndex)
        assertEquals(67, home.courses(home.grid).firstVisibleItemScrollOffset)
        assertEquals(10, home.courseGrid.firstVisibleItemIndex)
        assertEquals(29, home.courseGrid.firstVisibleItemScrollOffset)
        assertEquals(14, home.tasks.firstVisibleItemIndex)
        assertEquals(23, home.tasks.firstVisibleItemScrollOffset)
        assertEquals(8, home.attendance.firstVisibleItemIndex)
        assertEquals(11, home.attendance.firstVisibleItemScrollOffset)
        assertEquals("数学", home.courseQuery)
        assertEquals("报告", home.taskQuery)
        assertEquals(listOf(true, false), saved)
    }
}
