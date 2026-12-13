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

    // ---------- 仅逐课扫描发现的进行中点名：静默轮询定向复查 ----------

    private val scanOnlyB = """{"rollcall_id":2,"is_radar":true,"use_beacon":true}"""

    /** 主接口只返 A、课表为空；课程 20 的进行中接口由 [course20] 决定，课程 10 返回空。 */
    private fun scanFetch(calls: MutableList<String>, course20: suspend () -> JsonElement): suspend (String) -> JsonElement = { path ->
        calls += path
        when {
            path == primaryPath -> rollcalls(itemA)
            path.startsWith("/api/timetable_rollcalls") -> rollcalls()
            path.startsWith("/api/course/20/") -> course20()
            path.startsWith("/api/course/") -> rollcalls()
            else -> error("unexpected $path")
        }
    }

    @Test
    fun quietPollRechecksScanOnlyLiveRollcallAcrossRounds() = runTest {
        // 第 1 轮：手动刷新，逐课扫描发现 B（主接口 / 课表均未返回 B）
        val calls1 = mutableListOf<String>()
        val r1 = RollcallFeed(scanFetch(calls1) { rollcalls(scanOnlyB) }, { "d" }).load(courses, forceScan = true)
        val b1 = r1.single { it.id == 2L }
        assertTrue(b1.courseScanOnly)
        assertFalse(r1.single { it.id == 1L }.courseScanOnly)

        // 第 2 轮：静默轮询，只定向复查课程 20，B 仍在进行 → 保留且可签到
        val calls2 = mutableListOf<String>()
        val r2 = RollcallFeed(scanFetch(calls2) { rollcalls(scanOnlyB) }, { "d" }).load(courses, forceScan = false, previous = r1)
        val b2 = r2.single { it.id == 2L }
        assertEquals(Fmt.AttendanceBucket.IN_PROGRESS, Fmt.attendanceBucket(b2))
        assertEquals(RollcallKind.RADAR, b2.kind)
        assertEquals(true, b2.useBeacon)
        assertTrue(calls2.any { it.startsWith("/api/course/20/") })
        assertFalse(calls2.any { it.startsWith("/api/course/10/") })

        // 第 3 轮：定向复查返回空 → B 被移除
        val r3 = RollcallFeed(scanFetch(mutableListOf()) { rollcalls() }, { "d" }).load(courses, forceScan = false, previous = r2)
        assertFalse(r3.any { it.id == 2L })
        // 下一轮不再复查课程 20
        val calls4 = mutableListOf<String>()
        RollcallFeed(scanFetch(calls4) { rollcalls() }, { "d" }).load(courses, forceScan = false, previous = r3)
        assertFalse(calls4.any { it.startsWith("/api/course/") })
    }

    @Test
    fun quietRecheckReportingEndedUpdatesStatus() = runTest {
        val r1 = RollcallFeed(scanFetch(mutableListOf()) { rollcalls(scanOnlyB) }, { "d" }).load(courses, forceScan = true)
        val ended = """{"rollcall_id":2,"is_radar":true,"rollcall_status":"finished","status":"absent"}"""
        val r2 = RollcallFeed(scanFetch(mutableListOf()) { rollcalls(ended) }, { "d" }).load(courses, forceScan = false, previous = r1)
        val b = r2.single { it.id == 2L }
        assertFalse(Fmt.attendanceBucket(b) == Fmt.AttendanceBucket.IN_PROGRESS)
    }

    @Test
    fun quietRecheckNetworkFailureKeepsScanOnlyRollcall() = runTest {
        val r1 = RollcallFeed(scanFetch(mutableListOf()) { rollcalls(scanOnlyB) }, { "d" }).load(courses, forceScan = true)
        val r2 = RollcallFeed(scanFetch(mutableListOf()) { throw ApiException("timeout") }, { "d" })
            .load(courses, forceScan = false, previous = r1)
        val b = r2.single { it.id == 2L }
        assertEquals(Fmt.AttendanceBucket.IN_PROGRESS, Fmt.attendanceBucket(b))
        assertTrue(b.courseScanOnly)
    }

    @Test
    fun quietRecheckSessionExpiredPropagates() = runTest {
        val r1 = RollcallFeed(scanFetch(mutableListOf()) { rollcalls(scanOnlyB) }, { "d" }).load(courses, forceScan = true)
        try {
            RollcallFeed(scanFetch(mutableListOf()) { throw SessionExpiredException() }, { "d" })
                .load(courses, forceScan = false, previous = r1)
            fail("should throw")
        } catch (_: SessionExpiredException) {
        }
    }

    @Test
    fun scanOnlyRollcallStaysVisibleWhileRecheckPending() = runTest {
        val r1 = RollcallFeed(scanFetch(mutableListOf()) { rollcalls(scanOnlyB) }, { "d" }).load(courses, forceScan = true)
        val gate = CompletableDeferred<JsonElement>()
        val updates = mutableListOf<List<Long>>()
        val job = async {
            RollcallFeed(scanFetch(mutableListOf()) { gate.await() }, { "d" })
                .load(courses, forceScan = false, previous = r1) { updates += it.map { r -> r.id } }
        }
        runCurrent()
        assertTrue(updates.isNotEmpty())
        assertTrue(updates.all { 2L in it })
        gate.complete(rollcalls(scanOnlyB))
        advanceUntilIdle()
        assertTrue(job.await().any { it.id == 2L })
    }

    // ---------- 首次加载为空后的第一场新点名 ----------

    @Test
    fun firstNewRollcallAfterEmptyFirstLoadIsNotifiedOnce() = runTest {
        var loadedOnce = false
        var list: List<RollcallItem> = emptyList()
        val notices = mutableListOf<List<Long>>()

        suspend fun round(primary: JsonElement, timetable: JsonElement) {
            val wasLoaded = loadedOnce
            val baseline = RollcallProtocol.liveIds(list)
            val notified = mutableSetOf<Long>()
            val roundNotices = mutableListOf<Long>()
            val fetch: suspend (String) -> JsonElement = { path ->
                if (path == primaryPath) primary else timetable
            }
            val apply: (List<RollcallItem>) -> Unit = { next ->
                val fresh = RollcallProtocol.rollcallNotices(next, wasLoaded, baseline, notified)
                notified += fresh.map { it.id }
                roundNotices += fresh.map { it.id }
                list = next
                loadedOnce = true
            }
            val next = RollcallFeed(fetch, { "d" }).load(courses, forceScan = false, previous = list) { apply(it) }
            apply(next)
            notices += roundNotices.toList()
        }

        round(rollcalls(), rollcalls()) // 首次成功加载：空列表，不提示
        round(rollcalls(itemA), rollcalls(itemA)) // 第一场新点名：提示一次（多次回调不重复）
        round(rollcalls(itemA), rollcalls(itemA)) // 相同数据：不再提示
        assertEquals(listOf(emptyList(), listOf(1L), emptyList<Long>()), notices)
    }

    @Test
    fun firstEverLoadWithLiveRollcallDoesNotNotify() {
        val a = RollcallItem(id = 1, status = "in_progress")
        assertTrue(RollcallProtocol.rollcallNotices(listOf(a), wasLoadedBeforeRound = false, baselineLiveIds = emptySet(), notifiedInRound = emptySet()).isEmpty())
        assertEquals(listOf(1L), RollcallProtocol.rollcallNotices(listOf(a), true, emptySet(), emptySet()).map { it.id })
    }

    // ---------- 主接口失败时，已成功复查为空的逐课条目不再从 previous 加回 ----------

    @Test
    fun primaryFailureDoesNotRestoreScanOnlyRollcallConfirmedGone() = runTest {
        val prev1 = RollcallItem(id = 101, courseId = 10, courseName = "A 课", kind = RollcallKind.QR, status = "in_progress", sessionStatus = "in_progress", courseScanOnly = true)
        val prev2 = RollcallItem(id = 202, courseId = 20, courseName = "B 课", kind = RollcallKind.QR, status = "in_progress", sessionStatus = "in_progress", courseScanOnly = true)
        val fetch: suspend (String) -> JsonElement = { path ->
            when {
                path == primaryPath -> throw ApiException("网络错误")
                path.startsWith("/api/timetable_rollcalls") -> throw ApiException("请求失败（404）")
                path.startsWith("/api/course/10/") -> rollcalls() // 课程 1 成功复查：已无进行中点名
                path.startsWith("/api/course/20/") -> throw ApiException("timeout") // 课程 2 复查超时
                else -> error("unexpected $path")
            }
        }
        val updates = mutableListOf<List<Long>>()
        val result = RollcallFeed(fetch, { "d" }).load(courses, forceScan = false, previous = listOf(prev1, prev2)) {
            updates += it.map { r -> r.id }
        }
        assertEquals(listOf(202L), result.map { it.id })
        assertTrue(updates.all { 101L !in it })
    }

    @Test
    fun explicitUseBeaconCarriesOverWhenAllSourcesOmitIt() = runTest {
        val prev = RollcallItem(id = 5, courseId = 10, kind = RollcallKind.RADAR, status = "in_progress", useBeacon = true)
        val fetch: suspend (String) -> JsonElement = { path ->
            when {
                path == primaryPath -> rollcalls("""{"rollcall_id":5,"course_id":10,"is_radar":true}""")
                else -> rollcalls()
            }
        }
        val result = RollcallFeed(fetch, { "d" }).load(courses, forceScan = false, previous = listOf(prev))
        assertEquals(true, result.single().useBeacon)
        // 本轮显式 false 时以本轮为准
        val fetch2: suspend (String) -> JsonElement = { path ->
            when {
                path == primaryPath -> rollcalls("""{"rollcall_id":5,"course_id":10,"is_radar":true,"use_beacon":false}""")
                else -> rollcalls()
            }
        }
        assertEquals(false, RollcallFeed(fetch2, { "d" }).load(courses, forceScan = false, previous = listOf(prev)).single().useBeacon)
    }

    @Test
    fun malformedPrimaryKeepsPreviousEvenWhenAuxiliaryIsEmpty() = runTest {
        for (payload in listOf(json("{}"), json("""{"rollcalls":null}"""), rollcalls("{}"))) {
            val feed = RollcallFeed({ if (it == primaryPath) payload else rollcalls() }, { "d" })
            val events = mutableListOf<Throwable?>()
            val previous = listOf(staleLive)
            val result = feed.load(courses, false, previous, onPrimaryResult = { events += it })
            assertTrue(events.single() is ApiException)
            assertEquals(previous, result)
        }
    }

    @Test
    fun primaryTimeoutReportedEvenIfAuxiliarySucceedsThenClearedOnRecovery() = runTest {
        val events = mutableListOf<Throwable?>()
        var offline = true
        val feed = RollcallFeed({ path ->
            if (path == primaryPath && offline) throw java.net.SocketTimeoutException()
            rollcalls()
        }, { "d" })
        val previous = listOf(staleLive)
        assertEquals(previous, feed.load(courses, false, previous, onPrimaryResult = { events += it }))
        offline = false
        assertTrue(feed.load(courses, false, previous, onPrimaryResult = { events += it }).isEmpty())
        assertEquals(2, events.size)
        assertTrue(events.first() is java.net.SocketTimeoutException)
        assertEquals(null, events.last())
    }

    @Test
    fun invalidRecheckCannotConfirmThatPreviousItemIsGone() = runTest {
        val previous = listOf(staleLive.copy(courseScanOnly = true))
        val feed = RollcallFeed({ path ->
            if (path.startsWith("/api/course/")) json("""{"error":"bad response"}""") else rollcalls()
        }, { "d" })
        assertEquals(previous, feed.load(courses, false, previous))
    }

    @Test
    fun malformedSiblingDoesNotHideAValidPrimaryRow() = runTest {
        val feed = RollcallFeed({ rollcalls("null", "{}", itemA) }, { "d" })
        assertEquals(listOf(1L), feed.load(emptyList(), false).map { it.id })
    }
}
