package top.nyqking.tronclasslite.data

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class RollcallFeedTest {
    private val primaryPath = "/api/radar/rollcalls?api_version=1.1.0"

    private fun json(s: String): JsonElement = JsonParser.parseString(s)

    private fun rollcalls(vararg items: String) = json("""{"rollcalls":[${items.joinToString(",")}]}""")

    private val itemA = """{"rollcall_id":1,"course_id":10,"course_title":"A 课","is_number":true}"""
    private val itemB = """{"rollcall_id":2,"course_id":20,"rollcall_status":"in_progress","is_radar":true,"use_beacon":true}"""

    private val courses = listOf(Course(id = 10, name = "A 课"), Course(id = 20, name = "B 课"))

    /** 按路径前缀挂起的可控 fetch。 */
    private class ControlledFetch {
        val gates = linkedMapOf<String, CompletableDeferred<() -> JsonElement>>()
        val calls = mutableListOf<String>()

        fun gate(prefix: String): CompletableDeferred<() -> JsonElement> =
            gates.getOrPut(prefix) { CompletableDeferred() }

        val fetch: suspend (String) -> JsonElement = { path ->
            calls += path
            val key = gates.keys.firstOrNull { path.startsWith(it) } ?: error("unexpected path $path")
            gates.getValue(key).await().invoke()
        }
    }

    private fun feed(f: ControlledFetch) = RollcallFeed(fetch = f.fetch, today = { "2026-12-10" })

    @Test
    fun primaryShownFirstThenTimetableMergedIn() = runTest {
        val f = ControlledFetch()
        val primary = f.gate("/api/radar/rollcalls")
        val aux = f.gate("/api/timetable_rollcalls")
        val updates = mutableListOf<List<Long>>()

        val job = async { feed(f).load(courses, forceScan = false) { updates += it.map { r -> r.id } } }
        runCurrent()
        primary.complete { rollcalls(itemA) }
        runCurrent()
        // 主接口先返回 A：立即展示，不等待辅助接口
        assertEquals(listOf(listOf(1L)), updates)
        assertFalse(job.isCompleted)

        aux.complete { rollcalls(itemA, itemB) }
        advanceUntilIdle()
        assertEquals(2, updates.size)
        assertEquals(setOf(1L, 2L), updates[1].toSet())
        val result = job.await()
        assertEquals(setOf(1L, 2L), result.map { it.id }.toSet())
        // 主接口的类型优先；辅助接口补齐的 B 保留显式 use_beacon
        assertEquals(RollcallKind.NUMBER, result.first { it.id == 1L }.kind)
        assertEquals(true, result.first { it.id == 2L }.useBeacon)
        assertTrue(f.calls.any { it.startsWith("/api/timetable_rollcalls?course_ids[]=10&course_ids[]=20&rollcall_date=2026-12-10") })
    }

    @Test
    fun timetable404KeepsPrimaryList() = runTest {
        val f = ControlledFetch()
        val primary = f.gate("/api/radar/rollcalls")
        val aux = f.gate("/api/timetable_rollcalls")
        val updates = mutableListOf<List<Long>>()

        val job = async { feed(f).load(courses, forceScan = false) { updates += it.map { r -> r.id } } }
        runCurrent()
        primary.complete { rollcalls(itemA) }
        runCurrent()
        assertEquals(listOf(listOf(1L)), updates)
        aux.complete { throw ApiException("请求失败（404）") }
        advanceUntilIdle()
        assertEquals(listOf(1L), job.await().map { it.id })
        // 404 不触发额外的覆盖更新
        assertEquals(listOf(listOf(1L)), updates)
    }

    @Test
    fun timetable404ArrivingBeforePrimaryDoesNotBlockOrClear() = runTest {
        val f = ControlledFetch()
        val primary = f.gate("/api/radar/rollcalls")
        val aux = f.gate("/api/timetable_rollcalls")
        val updates = mutableListOf<List<Long>>()

        val job = async { feed(f).load(courses, forceScan = false) { updates += it.map { r -> r.id } } }
        runCurrent()
        aux.complete { throw ApiException("请求失败（404）") }
        runCurrent()
        assertTrue(updates.isEmpty())
        primary.complete { rollcalls(itemA) }
        advanceUntilIdle()
        assertEquals(listOf(listOf(1L)), updates)
        assertEquals(listOf(1L), job.await().map { it.id })
    }

    @Test
    fun timetable401AfterPrimaryThrowsSessionExpired() = runTest {
        val f = ControlledFetch()
        val primary = f.gate("/api/radar/rollcalls")
        val aux = f.gate("/api/timetable_rollcalls")
        val updates = mutableListOf<List<Long>>()

        val job = async { runCatching { feed(f).load(courses, forceScan = false) { updates += it.map { r -> r.id } } } }
        runCurrent()
        primary.complete { rollcalls(itemA) }
        runCurrent()
        assertEquals(listOf(listOf(1L)), updates)
        aux.complete { throw SessionExpiredException() }
        advanceUntilIdle()
        val err = job.await().exceptionOrNull()
        assertTrue("expected SessionExpiredException, got $err", err is SessionExpiredException)
    }

    @Test
    fun primarySessionExpiredIsNotSwallowed() = runTest {
        val f = ControlledFetch()
        f.gate("/api/radar/rollcalls").complete { throw SessionExpiredException() }
        f.gate("/api/timetable_rollcalls").complete { rollcalls(itemB) }
        try {
            feed(f).load(courses, forceScan = false)
            fail("should throw")
        } catch (_: SessionExpiredException) {
        }
    }

    @Test
    fun primaryNetworkErrorWithoutOtherResultsThrowsSoCallerKeepsOldList() = runTest {
        val f = ControlledFetch()
        f.gate("/api/radar/rollcalls").complete { throw ApiException("网络错误") }
        f.gate("/api/timetable_rollcalls").complete { throw ApiException("请求失败（404）") }
        val updates = mutableListOf<List<RollcallItem>>()
        try {
            feed(f).load(courses, forceScan = false, previous = listOf(RollcallItem(id = 99))) { updates += it }
            fail("should throw")
        } catch (e: ApiException) {
            assertEquals("网络错误", e.message)
        }
        assertTrue(updates.isEmpty())
    }

    @Test
    fun primaryNetworkErrorKeepsPreviousAndAddsTimetableResults() = runTest {
        val f = ControlledFetch()
        f.gate("/api/radar/rollcalls").complete { throw ApiException("网络错误") }
        f.gate("/api/timetable_rollcalls").complete { rollcalls(itemB) }
        val prev = RollcallItem(id = 99, status = "in_progress", kind = RollcallKind.QR)
        val result = feed(f).load(courses, forceScan = false, previous = listOf(prev))
        assertEquals(setOf(2L, 99L), result.map { it.id }.toSet())
    }

    @Test
    fun emptyPrimaryIsAValidResult() = runTest {
        val f = ControlledFetch()
        f.gate("/api/radar/rollcalls").complete { rollcalls() }
        f.gate("/api/timetable_rollcalls").complete { throw ApiException("请求失败（404）") }
        val result = feed(f).load(courses, forceScan = false, previous = listOf(RollcallItem(id = 99)))
        assertTrue(result.isEmpty())
    }

    @Test
    fun forceScanCoversAllCoursesWithConcurrencyLimitEvenWhenLiveExists() = runTest {
        val many = (1L..20L).map { Course(id = it, name = "课$it") }
        val inFlight = AtomicInteger(0)
        val maxInFlight = AtomicInteger(0)
        val scanned = mutableListOf<Long>()
        val fetch: suspend (String) -> JsonElement = { path ->
            when {
                path == primaryPath -> rollcalls(itemA) // 已有一场进行中点名
                path.startsWith("/api/timetable_rollcalls") -> throw ApiException("请求失败（404）")
                else -> {
                    val id = Regex("/api/course/(\\d+)/").find(path)!!.groupValues[1].toLong()
                    val now = inFlight.incrementAndGet()
                    maxInFlight.updateAndGet { maxOf(it, now) }
                    delay(10)
                    inFlight.decrementAndGet()
                    scanned += id
                    if (id == 17L) {
                        rollcalls("""{"rollcall_id":170,"is_radar":true,"use_beacon":false}""")
                    } else {
                        rollcalls()
                    }
                }
            }
        }
        val result = RollcallFeed(fetch, { "d" }).load(many, forceScan = true)
        assertEquals((1L..20L).toSet(), scanned.toSet())
        assertTrue("max concurrency ${maxInFlight.get()}", maxInFlight.get() in 1..6)
        val found = result.first { it.id == 170L }
        assertEquals(17L, found.courseId)
        assertEquals(RollcallKind.RADAR, found.kind)
        assertEquals(false, found.useBeacon)
        assertTrue(result.any { it.id == 1L })
    }

    @Test
    fun forceScanMergesExplicitUseBeaconIntoPrimaryItem() = runTest {
        val fetch: suspend (String) -> JsonElement = { path ->
            when {
                path == primaryPath -> rollcalls("""{"rollcall_id":5,"course_id":10,"is_radar":true}""")
                path.startsWith("/api/timetable_rollcalls") -> rollcalls()
                path.startsWith("/api/course/10/") -> rollcalls("""{"rollcall_id":5,"is_radar":true,"use_beacon":true}""")
                else -> rollcalls()
            }
        }
        val result = RollcallFeed(fetch, { "d" }).load(courses, forceScan = true)
        assertEquals(true, result.single().useBeacon)
    }

    @Test
    fun forceScanSessionExpiredPropagates() = runTest {
        val fetch: suspend (String) -> JsonElement = { path ->
            when {
                path == primaryPath -> rollcalls(itemA)
                path.startsWith("/api/timetable_rollcalls") -> rollcalls()
                path.startsWith("/api/course/20/") -> throw SessionExpiredException()
                else -> rollcalls()
            }
        }
        try {
            RollcallFeed(fetch, { "d" }).load(courses, forceScan = true)
            fail("should throw")
        } catch (_: SessionExpiredException) {
        }
    }

    @Test
    fun forceScanIgnoresPerCourseNetworkErrors() = runTest {
        val fetch: suspend (String) -> JsonElement = { path ->
            when {
                path == primaryPath -> rollcalls()
                path.startsWith("/api/timetable_rollcalls") -> rollcalls()
                path.startsWith("/api/course/10/") -> throw ApiException("timeout")
                else -> rollcalls("""{"rollcall_id":8}""")
            }
        }
        val result = RollcallFeed(fetch, { "d" }).load(courses, forceScan = true)
        assertEquals(listOf(8L), result.map { it.id })
        assertEquals(RollcallKind.QR, result.single().kind)
    }

    @Test
    fun noScanWithoutForce() = runTest {
        val calls = mutableListOf<String>()
        val fetch: suspend (String) -> JsonElement = { path ->
            calls += path
            rollcalls()
        }
        RollcallFeed(fetch, { "d" }).load(courses, forceScan = false)
        assertFalse(calls.any { it.contains("student-onprogress-rollcalls") })
    }

    @Test
    fun noCoursesSkipsTimetableAndScan() = runTest {
        val calls = mutableListOf<String>()
        val fetch: suspend (String) -> JsonElement = { path ->
            calls += path
            rollcalls(itemA)
        }
        val result = RollcallFeed(fetch, { "d" }).load(emptyList(), forceScan = true)
        assertEquals(listOf(primaryPath), calls)
        assertEquals(listOf(1L), result.map { it.id })
    }
}
