package top.nyqking.tronclasslite.data

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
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

    // ---------- 乱序合并：主接口失败 + 课表成功，结果与返回顺序无关 ----------

    private val staleLive = RollcallItem(id = 7, courseId = 10, courseName = "A 课", kind = RollcallKind.QR, status = "in_progress", sessionStatus = "in_progress")
    private val endedJson = """{"rollcall_id":7,"course_id":10,"rollcall_status":"finished","status":"on_call","student_status":"on_call"}"""

    private suspend fun runOrdered(primaryFirst: Boolean): Pair<List<RollcallItem>, List<RollcallItem>> {
        val f = ControlledFetch()
        val primary = f.gate("/api/radar/rollcalls")
        val aux = f.gate("/api/timetable_rollcalls")
        val updates = mutableListOf<List<RollcallItem>>()
        val result = kotlinx.coroutines.coroutineScope {
            val job = async { feed(f).load(courses, forceScan = false, previous = listOf(staleLive)) { updates += it } }
            kotlinx.coroutines.yield()
            if (primaryFirst) {
                primary.complete { throw ApiException("网络错误") }
                kotlinx.coroutines.yield()
                aux.complete { rollcalls(endedJson) }
            } else {
                aux.complete { rollcalls(endedJson) }
                kotlinx.coroutines.yield()
                primary.complete { throw ApiException("网络错误") }
            }
            job.await()
        }
        return result to updates.last()
    }

    @Test
    fun primaryFailureMergeIsOrderIndependentAndPrefersFreshState() = runTest {
        val (r1, last1) = runOrdered(primaryFirst = true)
        val (r2, last2) = runOrdered(primaryFirst = false)
        assertEquals(r1, r2)
        assertEquals(last1, last2)
        assertEquals(r1, last1)
        val item = r1.single { it.id == 7L }
        assertEquals("on_call", item.status)
        assertFalse(Fmt.attendanceBucket(item) == Fmt.AttendanceBucket.IN_PROGRESS)
    }

    @Test
    fun combineUsesFixedPriorityRadarOverScanOverTimetable() {
        val t = RollcallItem(id = 1, title = "timetable", status = "absent", useBeacon = null, numberCode = "9")
        val c = RollcallItem(id = 1, title = "scan", status = "in_progress", useBeacon = false)
        val r = RollcallItem(id = 1, title = "radar", status = "in_progress", useBeacon = null)
        val prev = RollcallItem(id = 1, title = "old", status = "in_progress", useBeacon = true)
        val out = RollcallFeed.combine(radar = listOf(r), courseScan = listOf(c), timetable = listOf(t), previous = listOf(prev), keepPrevious = true)
        val m = out.single()
        assertEquals("radar", m.title)
        assertEquals(false, m.useBeacon) // 本轮显式 false 覆盖旧缓存 true
        assertEquals("9", m.numberCode)
        val noRadar = RollcallFeed.combine(null, listOf(c), listOf(t), listOf(prev), keepPrevious = true).single()
        assertEquals("scan", noRadar.title)
        val onlyPrev = RollcallFeed.combine(null, null, emptyList(), listOf(prev), keepPrevious = true).single()
        assertEquals("old", onlyPrev.title)
        assertTrue(RollcallFeed.combine(emptyList(), null, null, listOf(prev), keepPrevious = false).isEmpty())
    }

    // ---------- 取消传播：不挂起 ----------

    private suspend fun assertCancelsWithoutHanging(fetch: suspend (String) -> JsonElement, forceScan: Boolean) {
        try {
            withTimeout(2_000) { RollcallFeed(fetch, { "d" }).load(courses, forceScan = forceScan) }
            fail("should throw CancellationException")
        } catch (e: TimeoutCancellationException) {
            fail("load() hung until timeout")
        } catch (e: CancellationException) {
            assertEquals("boom", e.message)
        }
    }

    @Test
    fun primaryCancellationPropagates() = runTest {
        assertCancelsWithoutHanging({ path ->
            when {
                path == primaryPath -> throw CancellationException("boom")
                else -> awaitCancellation()
            }
        }, forceScan = true)
    }

    @Test
    fun timetableCancellationPropagates() = runTest {
        assertCancelsWithoutHanging({ path ->
            when {
                path == primaryPath -> rollcalls(itemA)
                path.startsWith("/api/timetable_rollcalls") -> throw CancellationException("boom")
                else -> rollcalls()
            }
        }, forceScan = false)
    }

    @Test
    fun singleCourseCancellationPropagates() = runTest {
        assertCancelsWithoutHanging({ path ->
            when {
                path == primaryPath -> rollcalls(itemA)
                path.startsWith("/api/timetable_rollcalls") -> awaitCancellation()
                path.startsWith("/api/course/20/") -> throw CancellationException("boom")
                else -> awaitCancellation()
            }
        }, forceScan = true)
    }

    // ---------- 通知去重 / 防闪烁 ----------

    @Test
    fun secondRoundDoesNotFlickerOrRenotifyTimetableOnlyLiveRollcall() = runTest {
        val itemBLive = """{"rollcall_id":2,"course_id":20,"rollcall_status":"in_progress","is_radar":true}"""

        // 第 1 轮：主接口返回 A，课表返回进行中的 B
        val round1 = run {
            val f = ControlledFetch()
            f.gate("/api/radar/rollcalls").complete { rollcalls(itemA) }
            f.gate("/api/timetable_rollcalls").complete { rollcalls(itemBLive) }
            feed(f).load(courses, forceScan = false)
        }
        assertEquals(setOf(1L, 2L), RollcallProtocol.liveIds(round1))

        // 第 2 轮：同样主返 A、课表稍后返 B
        val f = ControlledFetch()
        val primary = f.gate("/api/radar/rollcalls")
        val aux = f.gate("/api/timetable_rollcalls")
        val updates = mutableListOf<List<RollcallItem>>()
        val baseline = RollcallProtocol.liveIds(round1)
        val notified = mutableSetOf<Long>()
        val notices = mutableListOf<Long>()
        val job = async {
            feed(f).load(courses, forceScan = false, previous = round1) { next ->
                updates += next
                val fresh = RollcallProtocol.newLiveRollcalls(next, baseline, notified)
                notified += fresh.map { it.id }
                notices += fresh.map { it.id }
            }
        }
        runCurrent()
        primary.complete { rollcalls(itemA) }
        runCurrent()
        // 中间态：课表尚未返回，B 不会被抹掉
        assertEquals(setOf(1L, 2L), updates.single().map { it.id }.toSet())
        aux.complete { rollcalls(itemBLive) }
        advanceUntilIdle()
        job.await()
        assertTrue("unexpected notices $notices", notices.isEmpty())
        assertTrue(updates.all { u -> u.map { it.id }.toSet() == setOf(1L, 2L) })
    }

    @Test
    fun newLiveRollcallNotifiedOnlyOncePerRound() {
        val a = RollcallItem(id = 1, status = "in_progress")
        val b = RollcallItem(id = 2, status = "in_progress")
        val notified = mutableSetOf<Long>()
        val first = RollcallProtocol.newLiveRollcalls(listOf(a, b), baselineLiveIds = setOf(1L), notifiedInRound = notified)
        assertEquals(listOf(2L), first.map { it.id })
        notified += first.map { it.id }
        assertTrue(RollcallProtocol.newLiveRollcalls(listOf(a, b), setOf(1L), notified).isEmpty())
        assertTrue(RollcallProtocol.newLiveRollcalls(listOf(a), setOf(1L), notified).isEmpty())
    }
}
