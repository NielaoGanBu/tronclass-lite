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

    /** 单个来源的结果：[items] 为 null 表示该来源因非会话错误失败。 */
    private class Batch(val source: Source, val items: List<RollcallItem>?, val error: Throwable? = null)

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

        // 3) 逐课兜底：全部课程，带并发上限；任一课程的取消 / 会话过期立即向上传播
        if (forceScan && courses.isNotEmpty()) {
            pending += async {
                runSource(Source.COURSE_SCAN) { scanCourses(courses) }
            }
        }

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
                Source.COURSE_SCAN -> courseScan = batch.items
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
                    ),
                )
            }
        }

        if (radar == null && timetable == null && courseScan == null) {
            throw ApiException(radarError?.message?.takeIf { it.isNotBlank() } ?: "刷新点名失败")
        }
        combine(radar, courseScan, timetable, previous, keepPrevious = radar == null)
    }

    private suspend fun scanCourses(courses: List<Course>): List<RollcallItem> = coroutineScope {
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
        if (perCourse.all { it.first == null }) {
            throw perCourse.firstNotNullOfOrNull { it.second } ?: ApiException("逐课扫描失败")
        }
        perCourse.flatMap { it.first.orEmpty() }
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
        /**
         * 按固定优先级重建列表，与返回顺序无关：
         * - 本轮成功来源之间：主接口 > 逐课扫描 > 课表，高优先级条目为主、低优先级补齐空缺字段；
         * - 本轮任一成功来源返回的 ID 始终整体覆盖 [previous] 中的旧记录；
         * - [keepPrevious] 为 true 时（主接口失败，或其他来源尚未返回的中间态），
         *   保留 [previous] 中本轮尚未出现的条目，避免列表闪烁或旧点名被误删。
         */
        fun combine(
            radar: List<RollcallItem>?,
            courseScan: List<RollcallItem>?,
            timetable: List<RollcallItem>?,
            previous: List<RollcallItem>,
            keepPrevious: Boolean,
        ): List<RollcallItem> {
            val round = linkedMapOf<Long, RollcallItem>()
            // 低优先级先放入，高优先级后到时作为主条目合并
            for (source in listOf(timetable, courseScan, radar)) {
                source?.forEach { item ->
                    val lower = round[item.id]
                    round[item.id] = if (lower == null) item else RollcallProtocol.mergeRollcall(item, lower)
                }
            }
            val out = linkedMapOf<Long, RollcallItem>()
            if (keepPrevious) {
                previous.forEach { if (it.id !in round) out[it.id] = it }
            }
            out.putAll(round)
            return RollcallProtocol.sortRollcalls(out.values)
        }
    }
}
