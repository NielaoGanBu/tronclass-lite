package top.nyqking.tronclasslite.data

import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

@OptIn(ExperimentalCoroutinesApi::class)
class HomeRefreshTest {
    private class Fixture(scope: CoroutineScope) {
        var current = HomeSnapshot()
        var expired = 0
        val ready = mutableListOf<Pair<Boolean, Boolean>>()
        val notices = mutableListOf<String>()
        val terms = listOf(Semester(1, isActive = true), Semester(2), Semester(3))
        var getTerms: suspend () -> List<Semester> = { terms }
        var getCourses: suspend (Long?) -> List<Course> = { listOf(Course(it!!)) }
        var getTodos: suspend () -> List<TodoItem> = { listOf(TodoItem(9)) }
        val home: HomeRefresh = HomeRefresh(
            scope, { getTerms() }, { getCourses(it) }, { getTodos() },
            onState = { current = it },
            onCoursesReady = { changed, manual -> ready += changed to manual },
            onExpired = ::expire,
            onError = { notices += it },
        )

        private fun expire() {
            expired++
            home.clear()
        }
    }

    @Test
    fun earlyTodoFailureDoesNotCancelSlowerCoursesOrLeakNetworkDetails() = runTest {
        val f = Fixture(this)
        val termGate = CompletableDeferred<Unit>()
        f.getTerms = { termGate.await(); f.terms }
        f.getTodos = { throw SocketTimeoutException("private endpoint") }
        f.home.refresh(userInitiated = true)
        runCurrent()
        assertEquals(listOf("待办同步超时，请稍后重试"), f.notices)
        assertFalse(f.current.loadingTodos)
        assertTrue(f.current.loadingCourses)
        termGate.complete(Unit)
        runCurrent()
        assertEquals(1L, f.current.courses.single().id)
        assertEquals(listOf(true to true), f.ready)
        assertFalse(f.current.loadingCourses)
    }

    @Test
    fun cachedHomeShowsAtOnceThenFollowsTheCurrentSemester() = runTest {
        val f = Fixture(this)
        f.home.restore(HomeSnapshot(listOf(Semester(2)), 2, listOf(Course(20)), listOf(TodoItem(5)), loadingCourses = true))
        assertEquals(20L, f.current.courses.single().id)
        assertFalse(f.current.loadingCourses)
        assertTrue(f.ready.isEmpty())
        f.getTerms = { throw SocketTimeoutException() }
        f.home.refresh(false)
        runCurrent()
        assertEquals("断网时保留上次内容", 20L, f.current.courses.single().id)
        f.getTerms = { f.terms }
        f.home.refresh(false)
        runCurrent()
        assertEquals("换学期后跟随学校当前学期", 1L, f.current.selectedSemesterId)
        assertEquals(9L, f.current.todos.single().id)
        f.home.switchSemester(3)
        runCurrent()
        f.home.refresh(false)
        runCurrent()
        assertEquals("手动选的学期不被刷新改掉", 3L, f.current.selectedSemesterId)
    }

    @Test
    fun semesterFailureDoesNotDiscardNewTodosAndNeverRunsTheCourseCallback() = runTest {
        val f = Fixture(this)
        f.getTerms = { throw ApiException("bad response") }
        f.home.refresh(false)
        runCurrent()
        assertEquals(9L, f.current.todos.single().id)
        assertTrue(f.ready.isEmpty())
        assertNotNull(f.current.courseError)
        assertFalse(f.current.loadingCourses)
    }

    @Test
    fun blockedTodosDoNotDelayCoursesAndExpirationClearsAllLists() = runTest {
        val f = Fixture(this)
        val gate = CompletableDeferred<Unit>()
        f.getTodos = { gate.await(); throw SessionExpiredException() }
        f.home.refresh(false)
        runCurrent()
        assertTrue(f.current.loadingTodos)
        assertFalse(f.current.loadingCourses)
        assertEquals(listOf(true to false), f.ready)
        gate.complete(Unit)
        runCurrent()
        assertEquals(1, f.expired)
        assertEquals(HomeSnapshot(), f.current)
        assertTrue(f.notices.isEmpty())
    }

    @Test
    fun lateOldCourseDoesNotRelabelNewSemesterOrStopItsSpinner() = runTest {
        val f = Fixture(this)
        f.home.refresh(false)
        runCurrent()
        lateinit var old: Continuation<List<Course>>
        val next = CompletableDeferred<List<Course>>()
        // 故意使用不响应 cancel 的 I/O 替身。
        f.getCourses = { if (it == 2L) suspendCoroutine { old = it } else next.await() }
        f.home.switchSemester(2)
        runCurrent()
        f.home.switchSemester(3)
        runCurrent()
        old.resume(listOf(Course(2)))
        runCurrent()
        assertTrue(f.current.loadingCourses)
        assertEquals(1L, f.current.selectedSemesterId)
        assertEquals(1L, f.current.courses.single().id)
        next.complete(listOf(Course(3)))
        runCurrent()
        assertEquals(3L, f.current.selectedSemesterId)
        assertEquals(3L, f.current.courses.single().id)
        assertFalse(f.current.loadingCourses)
        assertEquals(listOf(true to false, true to false), f.ready)
    }

    @Test
    fun failedSwitchKeepsOldLabelAndDataAndAllowsRetry() = runTest {
        val f = Fixture(this)
        f.home.refresh(false)
        runCurrent()
        f.getCourses = { throw ApiException("offline") }
        f.home.switchSemester(2)
        runCurrent()
        assertEquals(1L, f.current.selectedSemesterId)
        assertEquals(1L, f.current.courses.single().id)
        assertNotNull(f.current.courseError)
        f.getCourses = { listOf(Course(it!!)) }
        f.home.switchSemester(2)
        runCurrent()
        assertEquals(2L, f.current.selectedSemesterId)
        assertNull(f.current.courseError)
    }

    @Test
    fun oldSessionCannotRestoreDataOrLogOutNewAccount() = runTest {
        val f = Fixture(this)
        lateinit var oldCourses: Continuation<List<Course>>
        lateinit var oldTodos: Continuation<List<TodoItem>>
        f.getCourses = { suspendCoroutine { oldCourses = it } }
        f.getTodos = { suspendCoroutine { oldTodos = it } }
        f.home.refresh(false)
        runCurrent()
        f.home.clear()
        assertEquals(HomeSnapshot(), f.current)
        f.getCourses = { listOf(Course(88)) }
        f.getTodos = { listOf(TodoItem(99)) }
        f.home.refresh(false)
        runCurrent()
        oldCourses.resumeWithException(SessionExpiredException())
        oldTodos.resume(listOf(TodoItem(7)))
        runCurrent()
        assertEquals(0, f.expired)
        assertEquals(88L, f.current.courses.single().id)
        assertEquals(99L, f.current.todos.single().id)
        assertEquals(listOf(true to false), f.ready)
    }

    @Test
    fun courseSessionExpirationCancelsPendingTodo() = runTest {
        val f = Fixture(this)
        val gate = CompletableDeferred<Unit>()
        f.getCourses = { gate.await(); throw SessionExpiredException() }
        f.getTodos = { awaitCancellation() }
        f.home.refresh(false)
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        assertEquals(1, f.expired)
        assertEquals(HomeSnapshot(), f.current)
    }

    @Test
    fun missingOrMalformedListsAreNotAuthoritativeEmptyResults() {
        for (raw in listOf("null", "[]", "{}", """{"courses":null}""", """{"courses":[false]}""")) {
            assertThrows(ApiException::class.java) { JsonParser.parseString(raw).requireRows("courses") }
        }
        assertTrue(JsonParser.parseString("""{"courses":[]}""").requireRows("courses").isEmpty())
    }

    @Test
    fun allInvalidIdsRejectTheSnapshotWhileMixedRowsKeepEveryUsableId() {
        for (key in listOf("semesters", "courses", "todo_list")) {
            val invalid = JsonParser.parseString("""{"$key":[{},{},{"id":0},{"id":-1},{"id":2.5}]}""")
            assertThrows(ApiException::class.java) { invalid.homeRows(key) }
            val mixed = JsonParser.parseString("""{"$key":[null,{"id":"1"},{},{"id":1},{"id":2}]}""")
            assertEquals(listOf(1L, 2L), mixed.homeRows(key).map { it.first })
            assertTrue(JsonParser.parseString("""{"$key":[]}""").homeRows(key).isEmpty())
        }
    }

    @Test
    fun paginationDoesNotDuplicateCourseKeys() {
        val seen = mutableSetOf<Long>()
        fun page(ids: String) = JsonParser.parseString("""{"courses":[$ids]}""").homeRows("courses", seen)
        val first = page("""{"id":1},{"id":2}""")
        val next = page("""{"id":"2"},{"id":3}""")
        val repeated = page("""{"id":1}""")
        assertEquals(listOf(1L, 2L, 3L), (first + next + repeated).map { it.first })
    }

    @Test
    fun allInvalidTodoIdsCannotReplaceAnExistingList() = runTest {
        val f = Fixture(this)
        f.home.refresh(false)
        runCurrent()
        f.getTodos = {
            JsonParser.parseString("""{"todo_list":[{},{}]}""").homeRows("todo_list")
                .map { TodoItem(it.first) }
        }
        f.home.refresh(false)
        runCurrent()
        assertEquals(9L, f.current.todos.single().id)
        assertNotNull(f.current.todoError)
    }
}
