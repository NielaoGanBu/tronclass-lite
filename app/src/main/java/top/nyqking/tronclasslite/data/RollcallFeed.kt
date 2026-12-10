package top.nyqking.tronclasslite.data

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import top.nyqking.tronclasslite.data.RollcallProtocol.lng
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * 今日点名列表的拉取与合并（不依赖 Android，可注入 [fetch] 做单元测试）：
 * 1. 主接口 `/api/radar/rollcalls` 返回后立即通过 `onUpdate` 回调展示，不等待其他请求；
 * 2. 辅助接口 `/api/timetable_rollcalls` 异步执行，成功后按点名 ID 合并补齐；超时 / 404 / 非会话错误直接忽略；
 * 3. `forceScan` 时对全部课程做带并发上限的逐课兜底扫描，结果按点名 ID 合并；
 * 4. 任一请求遇到 [SessionExpiredException] 或 [CancellationException] 都向上抛出，绝不吞掉；
 * 5. 主接口因非会话错误失败时，以调用方传入的上一次列表为底，只叠加其他来源的新结果；
 *    如果所有来源都失败，抛出 [ApiException]，由调用方保留旧列表。
 */
class RollcallFeed(
    private val fetch: suspend (path: String) -> JsonElement,
    private val today: () -> String,
    private val scanConcurrency: Int = 6,
) {
    private enum class Source { PRIMARY, TIMETABLE, SCAN }

    private class Batch(val source: Source, val items: List<RollcallItem>?, val error: Throwable? = null)

    suspend fun load(
        courses: List<Course>,
        forceScan: Boolean,
        previous: List<RollcallItem> = emptyList(),
        onUpdate: suspend (List<RollcallItem>) -> Unit = {},
    ): List<RollcallItem> = coroutineScope {
        val courseNameById = courses.associate { it.id to it.name }
        val results = Channel<Batch>(Channel.UNLIMITED)
        var expected = 0

        // 1) 主通道
        expected++
        launch {
            results.send(
                runSource(Source.PRIMARY) {
                    fetch("/api/radar/rollcalls?api_version=1.1.0").asObjectOrNull()
                        ?.arrayOf("rollcalls")
                        ?.mapNotNull { el ->
                            el.asObjectOrNull()?.let { RollcallProtocol.parseOngoingRadar(it, courseNameById) }
                        }
                        ?.filter { it.id > 0L }
                        .orEmpty()
                },
            )
        }

        // 2) 辅助通道：课表点名（原版未引用，异步合并，不阻塞主列表）
        if (courses.isNotEmpty()) {
            expected++
            launch {
                results.send(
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
                    },
                )
            }
        }

        // 3) 逐课兜底：全部课程，带并发上限
        if (forceScan && courses.isNotEmpty()) {
            expected++
            launch {
                results.send(
                    runSource(Source.SCAN) {
                        val gate = Semaphore(scanConcurrency.coerceAtLeast(1))
                        val perCourse = arrayOfNulls<List<RollcallItem>>(courses.size)
                        val anyOk = AtomicBoolean(false)
                        val firstError = AtomicReference<Throwable?>(null)
                        coroutineScope {
                            courses.forEachIndexed { idx, c ->
                                launch {
                                    gate.withPermit {
                                        try {
                                            perCourse[idx] = fetch("/api/course/${c.id}/student-onprogress-rollcalls")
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
                                                .orEmpty()
                                            anyOk.set(true)
                                        } catch (e: SessionExpiredException) {
                                            throw e
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            firstError.compareAndSet(null, e)
                                        }
                                    }
                                }
                            }
                        }
                        if (!anyOk.get()) throw firstError.get() ?: ApiException("逐课扫描失败")
                        perCourse.flatMap { it.orEmpty() }
                    },
                )
            }
        }

        val merged = linkedMapOf<Long, RollcallItem>()
        var primaryDone = false
        var primaryOk = false
        var primaryError: Throwable? = null
        var anySecondaryOk = false

        repeat(expected) {
            val batch = results.receive()
            when (batch.source) {
                Source.PRIMARY -> {
                    primaryDone = true
                    if (batch.items != null) {
                        primaryOk = true
                        for (item in batch.items) {
                            val existing = merged[item.id]
                            merged[item.id] = if (existing == null) item else RollcallProtocol.mergeRollcall(item, existing)
                        }
                    } else {
                        primaryError = batch.error
                        // 主接口失败：以上一次列表为底，不丢失已显示的点名
                        for (old in previous) {
                            val existing = merged[old.id]
                            merged[old.id] = if (existing == null) old else RollcallProtocol.mergeRollcall(existing, old)
                        }
                    }
                }
                Source.TIMETABLE, Source.SCAN -> {
                    if (batch.items != null) {
                        anySecondaryOk = true
                        for (item in batch.items) {
                            val existing = merged[item.id]
                            merged[item.id] = if (existing == null) item else RollcallProtocol.mergeRollcall(existing, item)
                        }
                    }
                }
            }
            if (primaryDone && (primaryOk || anySecondaryOk) && (batch.items != null || batch.source == Source.PRIMARY)) {
                onUpdate(RollcallProtocol.sortRollcalls(merged.values))
            }
        }
        results.close()

        if (!primaryOk && !anySecondaryOk) {
            throw ApiException(primaryError?.message?.takeIf { it.isNotBlank() } ?: "刷新点名失败")
        }
        RollcallProtocol.sortRollcalls(merged.values)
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
}
