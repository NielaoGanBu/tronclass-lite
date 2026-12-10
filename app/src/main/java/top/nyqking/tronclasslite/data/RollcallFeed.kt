package top.nyqking.tronclasslite.data

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import top.nyqking.tronclasslite.data.RollcallProtocol.lng

/**
 * 今日点名列表的拉取与合并（不依赖 Android，可注入 [fetch] 做单元测试）：
 * 1. 主接口 `/api/radar/rollcalls` 返回后立即通过 `onUpdate` 回调展示，不等待其他请求；
 * 2. 辅助接口 `/api/timetable_rollcalls` 异步执行，成功后按点名 ID 合并补齐；超时 / 404 / 非会话错误直接忽略；
 * 3. `forceScan` 时对全部课程做带并发上限的逐课兜底扫描，结果按点名 ID 合并；
 * 4. 任一请求遇到 [SessionExpiredException] 或 [CancellationException] 都向上抛出，绝不吞掉，也不会让 `load()` 挂起；
 * 5. 每次回调都按固定优先级重建列表（见 [combine]），与各来源返回的先后顺序无关；
 *    如果所有来源都失败，抛出 [ApiException]，由调用方保留旧列表。
 */
class RollcallFeed(
    private val fetch: suspend (path: String) -> JsonElement,
    private val today: () -> String,
    private val scanConcurrency: Int = 6,
) {
    private enum class Source { RADAR, TIMETABLE, COURSE_SCAN }

    /**
     * 单个来源的结果：[items] 为 null 表示该来源因非会话错误失败。
     * [failedCourseIds] 仅用于逐课扫描：网络失败的课程，其上一轮「仅逐课发现的进行中点名」会被保留。
     */
    private class Batch(
        val source: Source,
        val items: List<RollcallItem>?,
        val error: Throwable? = null,
        val failedCourseIds: Set<Long> = emptySet(),
    )

    private class ScanResult(val items: List<RollcallItem>?, val failedCourseIds: Set<Long>, val firstError: Throwable?)

    suspend fun load(
        courses: List<Course>,
        forceScan: Boolean,
        previous: List<RollcallItem> = emptyList(),
        onUpdate: suspend (List<RollcallItem>) -> Unit = {},
    ): List<RollcallItem> = coroutineScope {
        val courseNameById = courses.associate { it.id to it.name }
        val pending = mutableListOf<Deferred<Batch>>()

        // 1) 主通道
        pending += async {
            runSource(Source.RADAR) {
                fetch("/api/radar/rollcalls?api_version=1.1.0").asObjectOrNull()
                    ?.arrayOf("rollcalls")
                    ?.mapNotNull { el ->
                        el.asObjectOrNull()?.let { RollcallProtocol.parseOngoingRadar(it, courseNameById) }
                    }
                    ?.filter { it.id > 0L }
                    .orEmpty()
            }
        }

        // 2) 辅助通道：课表点名（原版未引用，异步合并，不阻塞主列表）
        if (courses.isNotEmpty()) {
            pending += async {
                runSource(Source.TIMETABLE) {
                    val qs = buildString {
                        courses.forEach { append("course_ids[]=${it.id}&") }
                        append("rollcall_date=${today()}")
                    }
                    fetch("/api/timetable_rollcalls?$qs").asObjectOrNull()
                        ?.arrayOf("rollcalls")
                        ?.mapNotNull { el ->
                            val r = el.asObjectOrNull() ?: return@mapNotNull null
                            val cid = r.lng("course_id").takeIf { it > 0L } ?: r.lng("courseId")
                            RollcallProtocol.parseRollcall(r, cid, courseNameById[cid] ?: "")
                        }
                        ?.filter { it.id > 0L }
                        .orEmpty()
                }
            }
        }

        // 3) 逐课兜底：forceScan 时扫描全部课程；静默轮询时只定向复查上一轮「仅由逐课扫描发现的进行中点名」所在课程。
        //    带并发上限；任一课程的取消 / 会话过期立即向上传播
        val scanTargets = if (forceScan) courses else scanOnlyRecheckTargets(courses, previous)
        if (scanTargets.isNotEmpty()) {
            pending += async {
                try {
                    val r = scanCourses(scanTargets)
                    Batch(Source.COURSE_SCAN, r.items, r.firstError, r.failedCourseIds)
                } catch (e: SessionExpiredException) {
                    throw e
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Batch(Source.COURSE_SCAN, null, e, scanTargets.map { it.id }.toSet())
                }
            }
        }
        // 尚未得到逐课复查结果前，视为这些课程全部「未确认」，保留其仅逐课发现的进行中点名
        val scanTargetIds = scanTargets.map { it.id }.toSet()
        var scanFailedCourseIds: Set<Long> = scanTargetIds

        var radar: List<RollcallItem>? = null
        var radarError: Throwable? = null
        var radarDone = false
        var timetable: List<RollcallItem>? = null
        var courseScan: List<RollcallItem>? = null

        // 按完成顺序逐个收取；await 失败（取消 / 会话过期）会直接抛出，不会无限等待
        while (pending.isNotEmpty()) {
            val (done, batch) = select {
                pending.forEach { d -> d.onAwait { d to it } }
            }
            pending.remove(done)
            when (batch.source) {
                Source.RADAR -> {
                    radarDone = true
                    radar = batch.items
                    radarError = batch.error
                }
                Source.TIMETABLE -> timetable = batch.items
                Source.COURSE_SCAN -> {
                    courseScan = batch.items
                    scanFailedCourseIds = batch.failedCourseIds
                }
            }
            val anyOk = radar != null || timetable != null || courseScan != null
            if (radarDone && anyOk && (batch.items != null || batch.source == Source.RADAR)) {
                onUpdate(
                    combine(
                        radar = radar,
                        courseScan = courseScan,
                        timetable = timetable,
                        previous = previous,
                        keepPrevious = radar == null || pending.isNotEmpty(),
                        retained = retainedScanOnly(previous, scanFailedCourseIds),
                        scanSucceededCourseIds = scanTargetIds - scanFailedCourseIds,
                    ),
                )
            }
        }

        if (radar == null && timetable == null && courseScan == null) {
            throw ApiException(radarError?.message?.takeIf { it.isNotBlank() } ?: "刷新点名失败")
        }
        combine(
            radar, courseScan, timetable, previous,
            keepPrevious = radar == null,
            retained = retainedScanOnly(previous, scanFailedCourseIds),
            scanSucceededCourseIds = scanTargetIds - scanFailedCourseIds,
        )
    }

    private suspend fun scanCourses(courses: List<Course>): ScanResult = coroutineScope {
        val gate = Semaphore(scanConcurrency.coerceAtLeast(1))
        val perCourse = courses.map { c ->
            async {
                gate.withPermit {
                    try {
                        fetch("/api/course/${c.id}/student-onprogress-rollcalls")
                            .asObjectOrNull()
                            ?.arrayOf("rollcalls")
                            ?.mapNotNull { el ->
                                el.asObjectOrNull()?.let {
                                    RollcallProtocol.parseRollcall(
                                        it, c.id, c.name,
                                        defaultSessionStatus = "in_progress",
                                        ongoing = true,
                                    )
                                }
                            }
                            ?.filter { it.id > 0L }
                            .orEmpty() to null
                    } catch (e: SessionExpiredException) {
                        throw e
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null to e
                    }
                }
            }
        }.awaitAll()
        val failed = courses.indices.filter { perCourse[it].first == null }.map { courses[it].id }.toSet()
        val items = if (perCourse.all { it.first == null }) null else perCourse.flatMap { it.first.orEmpty() }
        ScanResult(items, failed, perCourse.firstNotNullOfOrNull { it.second })
    }

    /** 执行单个来源：会话过期与取消向上抛出，其余错误记为该来源失败。 */
    private suspend fun runSource(source: Source, block: suspend () -> List<RollcallItem>): Batch =
        try {
            Batch(source, block())
        } catch (e: SessionExpiredException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Batch(source, null, e)
        }

    private fun JsonElement?.asObjectOrNull(): JsonObject? =
        if (this != null && isJsonObject) asJsonObject else null

    private fun JsonObject.arrayOf(key: String) =
        get(key)?.takeIf { it.isJsonArray }?.asJsonArray

    companion object {
        private fun isLive(item: RollcallItem) =
            Fmt.attendanceBucket(item) == Fmt.AttendanceBucket.IN_PROGRESS

        /** 静默轮询需要定向复查的课程：上一轮中仅由逐课扫描发现、且仍在进行中的点名所在课程。 */
        fun scanOnlyRecheckTargets(courses: List<Course>, previous: List<RollcallItem>): List<Course> {
            val byId = courses.associateBy { it.id }
            return previous
                .filter { it.courseScanOnly && it.courseId > 0L && isLive(it) }
                .distinctBy { it.courseId }
                .map { byId[it.courseId] ?: Course(id = it.courseId, name = it.courseName) }
        }

        /** 逐课复查网络失败（或尚未返回）的课程：保留其上一轮仅逐课发现的进行中点名，不误删。 */
        fun retainedScanOnly(previous: List<RollcallItem>, failedCourseIds: Set<Long>): List<RollcallItem> =
            if (failedCourseIds.isEmpty()) {
                emptyList()
            } else {
                previous.filter { it.courseScanOnly && isLive(it) && it.courseId in failedCourseIds }
            }

        /**
         * 按固定优先级重建列表，与返回顺序无关：
         * - 本轮成功来源之间：主接口 > 逐课扫描 > 课表，高优先级条目为主、低优先级补齐空缺字段；
         * - 本轮任一成功来源返回的 ID 始终整体覆盖 [previous] 中的旧记录；
         * - 本轮所有来源都缺 `use_beacon` 的条目，沿用 [previous] 中同 ID 已确认的显式值；
         * - [scanSucceededCourseIds]：本轮逐课扫描 / 定向复查成功返回的课程，其旧的「仅逐课发现」条目若不在本轮结果中，
         *   即使 [keepPrevious] 也不再保留（该课程已确认点名消失）；
         * - [keepPrevious] 为 true 时（主接口失败，或其他来源尚未返回的中间态），
         *   保留 [previous] 中本轮尚未出现的条目，避免列表闪烁或旧点名被误删。
         */
        fun combine(
            radar: List<RollcallItem>?,
            courseScan: List<RollcallItem>?,
            timetable: List<RollcallItem>?,
            previous: List<RollcallItem>,
            keepPrevious: Boolean,
            retained: List<RollcallItem> = emptyList(),
            scanSucceededCourseIds: Set<Long> = emptySet(),
        ): List<RollcallItem> {
            val round = linkedMapOf<Long, RollcallItem>()
            // 低优先级先放入，高优先级后到时作为主条目合并
            for (source in listOf(timetable, courseScan, radar)) {
                source?.forEach { item ->
                    val lower = round[item.id]
                    round[item.id] = if (lower == null) item else RollcallProtocol.mergeRollcall(item, lower)
                }
            }
            // 标记仅由逐课扫描发现的条目，供下一轮静默轮询定向复查
            val radarIds = radar.orEmpty().map { it.id }.toSet()
            val timetableIds = timetable.orEmpty().map { it.id }.toSet()
            val scanIds = courseScan.orEmpty().map { it.id }.toSet()
            val previousById = previous.associateBy { it.id }
            round.replaceAll { id, item ->
                item.copy(
                    courseScanOnly = id in scanIds && id !in radarIds && id !in timetableIds,
                    useBeacon = item.useBeacon ?: previousById[id]?.useBeacon,
                )
            }
            val out = linkedMapOf<Long, RollcallItem>()
            if (keepPrevious) {
                previous.forEach {
                    val confirmedGone = it.courseScanOnly && it.courseId in scanSucceededCourseIds
                    if (it.id !in round && !confirmedGone) out[it.id] = it
                }
            }
            retained.forEach { if (it.id !in round) out[it.id] = it }
            out.putAll(round)
            return RollcallProtocol.sortRollcalls(out.values)
        }
    }
}
