package top.nyqking.kb

import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull

/** 授权对象必须来自独立的教学班目录。手填候选、名称和预排标识均不能代替校方 ID。 */
internal data class WatchTarget(
    val category: String, val kchId: String, val jxbId: String, val course: TeachingClass,
) {
    init {
        require(category in setOf("01", "10", "05"))
        require(listOf(kchId, jxbId).all { it.isNotBlank() && it == it.trim() && it.length <= 256 })
        require(course.code.isNotBlank() && course.section.isNotBlank())
    }

    fun sameCourse(other: WatchTarget) = kchId == other.kchId || course.sameCourse(other.course)
    fun overlaps(other: WatchTarget) = course.meetings.any { a -> other.course.meetings.any { a.overlap(it) != null } }
    val complete get() = course.credits != null && course.meetings.isNotEmpty()
}

internal data class WatchIdentity(
    val scope: SelectionScope, val grade: SelectionRound.Grade, val round: Int,
    val xkxnm: String, val xkxqm: String, val module: String,
) {
    val supported get() = scope.term == SelectionRound.TERM && grade != SelectionRound.Grade.OTHER &&
        round == 1 && xkxnm == "2026" && xkxqm == "12" && module == "N253512"
}

internal class WatchGrant(val identity: WatchIdentity, targets: List<WatchTarget>, val intervalSeconds: Int) {
    val targets = targets.toList()

    init {
        require(identity.supported && intervalSeconds in intervals)
        require(problem(this.targets) == null)
    }

    companion object {
        val intervals = listOf(60, 120, 300)
        const val LIMIT_MS = 30 * 60_000L

        fun problem(items: List<WatchTarget>): String? {
            if (items.isEmpty()) return "请先选择教学班"
            if (items.any { !it.complete }) return "学分或上课时间不完整"
            if (items.sumOf { it.course.credits!!.toLong() } > SelectionCredits.LIMIT) return "超过 36 学分"
            items.forEachIndexed { index, item ->
                val others = items.take(index)
                if (others.any { it.jxbId == item.jxbId || it.sameCourse(item) }) return "同一课程只能指定一个班"
                if (others.any { it.overlaps(item) }) return "目标教学班上课时间冲突"
            }
            return null
        }
    }
}

/** 仅处理已见过的两个计数字段。空、负数、超员或格式异常都不能推导出一个可用名额。 */
internal data class SeatCount(val capacity: Int, val enrolled: Int) {
    init { require(capacity > 0 && enrolled in 0..capacity) }
    val remaining get() = capacity - enrolled

    companion object {
        fun fromDetail(jxbrl: String?, yxzrs: String?): SeatCount? {
            fun count(text: String?) = text?.takeIf { it.all { ch -> ch in '0'..'9' } }?.toIntOrNull()
            val capacity = count(jxbrl) ?: return null
            val enrolled = count(yxzrs) ?: return null
            return if (capacity > 0 && enrolled in 0..capacity) SeatCount(capacity, enrolled) else null
        }
    }
}

/** 校方适配器必须独立确认完整性、身份、权限与服务器时间。空数组或 iskxk 单独均不能授权。 */
internal data class WatchRoster(
    val identity: WatchIdentity, val asOf: Instant, val complete: Boolean, val chosen: List<WatchTarget>,
)

internal data class WatchCheck(
    val roster: WatchRoster, val target: WatchTarget, val seats: SeatCount?,
    val iskxk: String, val eligible: Boolean, val automationAllowed: Boolean,
)

internal enum class AddResult { ACCEPTED, REJECTED, UNKNOWN }

internal enum class WatchBlock(val label: String) {
    PRECHECK("校方预检未通过或需要本人操作，请到官网核对"),
    ROSTER("本人已选不完整或发生变化，已停止自动加选"),
    CREDIT("学分信息不完整或可能超过 36 学分"),
    CONFLICT("已选课程或目标教学班存在冲突"),
    PENDING("有未核实的加选记录，已锁定自动提交，请到官网核对"),
    SESSION("请重新验证学校账号"), LIMIT("请求受限，请稍后核对"), CHALLENGE("请到官网完成安全验证"),
    PERMISSION("选课权限或自动操作许可未确认"), WINDOW("已离开可选时段"), DATA("身份、学期、轮次或课程信息未核实"),
    OFFLINE("连接中断，请检查网络"), DUPLICATE("已有提交记录，禁止重复提交"), REJECTED("提交未获通过，不会重试"),
    UNKNOWN("结果待核对，请查看已选，禁止重试"), VERIFIED("回执异常，已在已选中核实，任务暂停"),
}

internal class WatchFailure(val block: WatchBlock) : Exception()

/** 无退换课操作。实现须串行、无隐藏重试，在真正发送前执行 guard，限流或验证直接抛出 WatchFailure。 */
internal interface WatchGateway {
    suspend fun inspect(target: WatchTarget): WatchCheck
    suspend fun addOnce(target: WatchTarget, guard: () -> Unit): AddResult
    suspend fun chosen(): WatchRoster
}

/** 先占用，再发送。实际接入时 claim 必须是跨进程重启仍有效的原子写入，失败即停。 */
internal fun interface WatchLedger {
    suspend fun claim(owner: WatchIdentity, target: WatchTarget): Boolean
}

internal enum class WatchOutcome(val label: String) {
    AVAILABLE("查到余量，请到官网选课"),
    WAITING("等待查询"), FULL("满员，继续监测"), ALREADY("已在已选中"), ADDED("已选中并核实"),
    OTHER_CLASS("已选同一课程，跳过"), CONFLICT("与已选冲突，跳过"), CREDITS("超过学分上限，跳过"),
    REJECTED("提交未通过"), UNCERTAIN("已锁定，待核对"),
}

internal data class WatchRow(
    val target: WatchTarget, val outcome: WatchOutcome = WatchOutcome.WAITING,
    val seats: SeatCount? = null, val checks: Int = 0,
) {
    val pending get() = outcome == WatchOutcome.WAITING || outcome == WatchOutcome.FULL
}

/**
 * 每次只推进一个目标。调用方持有唯一授权并提供可撤销的运行凭据。
 * 所有暂停、失败和过期都由调用方停止调度，绝不通过重复提交探测余量。
 */
internal interface WatchEngine {
    val owner: SelectionScope?
    val intervalSeconds: Int
    val rows: List<WatchRow>
    val blocked: WatchBlock?
    val complete: Boolean
    val remainingMs: Long
    val delayMs: Long
    suspend fun advance(valid: () -> Boolean)
}

internal class SelectionWatch(
    val grant: WatchGrant, private val gateway: WatchGateway, private val ledger: WatchLedger,
    private val now: () -> Instant, private val elapsed: () -> Long,
) : WatchEngine {
    override val owner: SelectionScope? = null
    override val intervalSeconds get() = grant.intervalSeconds
    private val lock = Mutex()
    private val deadline = elapsed() + WatchGrant.LIMIT_MS
    private var cursor = 0
    private var next = 0L
    private var inFlight: WatchTarget? = null
    private companion object { const val REQUEST_MS = 8_000L }
    override var rows = grant.targets.map(::WatchRow)
        private set
    override var blocked: WatchBlock? = null
        private set
    override val complete get() = rows.none { it.pending }
    override val remainingMs get() = (deadline - elapsed()).coerceAtLeast(0)
    override val delayMs get() = (next - elapsed()).coerceAtLeast(0).coerceAtMost(remainingMs)

    private fun guard(valid: () -> Boolean) {
        if (!valid()) throw CancellationException("授权已撤销")
        if (remainingMs == 0L || !open(now())) throw WatchFailure(WatchBlock.WINDOW)
    }

    private fun open(at: Instant) = SelectionRound.status(at, grant.identity.grade).phase == SelectionRound.Phase.OPEN

    private fun verify(roster: WatchRoster) {
        val chosen = roster.chosen
        if (roster.identity != grant.identity || !roster.complete || chosen.any { !it.complete } ||
            chosen.distinctBy { it.jxbId }.size != chosen.size ||
            Duration.between(roster.asOf, now()).abs() > Duration.ofSeconds(15)
        ) throw WatchFailure(WatchBlock.DATA)
        if (!open(roster.asOf)) throw WatchFailure(WatchBlock.WINDOW)
        // 已确认成功的前序目标从完整快照消失时，停止使用可能落后的列表。
        if (rows.any { it.outcome in listOf(WatchOutcome.ADDED, WatchOutcome.ALREADY) && it.target !in chosen })
            throw WatchFailure(WatchBlock.DATA)
    }

    private fun preflight(check: WatchCheck, target: WatchTarget): WatchOutcome? {
        verify(check.roster)
        if (check.target != target || check.seats == null) throw WatchFailure(WatchBlock.DATA)
        if (check.iskxk != "1" || !check.automationAllowed) throw WatchFailure(WatchBlock.PERMISSION)
        val chosen = check.roster.chosen
        if (target in chosen) return WatchOutcome.ALREADY
        if (chosen.any { it.jxbId == target.jxbId }) throw WatchFailure(WatchBlock.DATA)
        if (chosen.any(target::sameCourse)) return WatchOutcome.OTHER_CLASS
        if (!check.eligible) throw WatchFailure(WatchBlock.PERMISSION)
        if (chosen.any(target::overlaps)) return WatchOutcome.CONFLICT
        if (chosen.sumOf { it.course.credits!!.toLong() } + target.course.credits!! > SelectionCredits.LIMIT)
            return WatchOutcome.CREDITS
        return WatchOutcome.FULL.takeIf { check.seats.remaining == 0 }
    }

    override suspend fun advance(valid: () -> Boolean) {
        if (!lock.tryLock()) return
        try {
            if (blocked != null || complete || delayMs > 0) return
            val job = currentCoroutineContext()
            fun active() { job.ensureActive(); guard(valid) }
            active()
            val index = rows.indices.map { (cursor + it) % rows.size }.first { rows[it].pending }
            val row = rows[index]
            val target = row.target
            // 即使在查询中途暂停，也不能靠快速恢复绕开间隔。
            next = elapsed() + grant.intervalSeconds * 1000L
            val check = withTimeoutOrNull(REQUEST_MS) { gateway.inspect(target) }
                ?: throw WatchFailure(WatchBlock.OFFLINE)
            active()
            val skip = preflight(check, target)
            fun record(result: WatchOutcome) {
                rows = rows.toMutableList().apply { set(index, WatchRow(target, result, check.seats, row.checks + 1)) }
                cursor = (index + 1) % rows.size
            }
            if (skip != null) return record(skip)
            if (!ledger.claim(grant.identity, target)) throw WatchFailure(WatchBlock.DUPLICATE)
            inFlight = target
            record(WatchOutcome.UNCERTAIN)
            fun beforeSend() { active(); verify(check.roster) }
            beforeSend()
            val result = try {
                // 单次发送超时后仍为只读核对保留时间，父任务撤销则立即退出。
                withTimeoutOrNull(REQUEST_MS) {
                    val sending = currentCoroutineContext()
                    gateway.addOnce(target) { sending.ensureActive(); beforeSend() }
                } ?: AddResult.UNKNOWN
            } catch (_: CancellationException) {
                active()
                AddResult.UNKNOWN
            } catch (e: WatchFailure) {
                if (e.block != WatchBlock.OFFLINE && e.block != WatchBlock.UNKNOWN) throw e
                AddResult.UNKNOWN
            } catch (_: Exception) {
                AddResult.UNKNOWN
            }
            active()
            if (result == AddResult.REJECTED) {
                record(WatchOutcome.REJECTED)
                throw WatchFailure(WatchBlock.REJECTED)
            }
            // 成功回执也不能替代已选。未知结果只查一次，即使核实成功也暂停整组。
            val after = withTimeoutOrNull(REQUEST_MS) { gateway.chosen() }
                ?: throw WatchFailure(WatchBlock.UNKNOWN)
            active()
            verify(after)
            if (after.asOf < check.roster.asOf || target !in after.chosen) throw WatchFailure(WatchBlock.UNKNOWN)
            record(WatchOutcome.ADDED)
            inFlight = null
            if (result == AddResult.UNKNOWN) blocked = WatchBlock.VERIFIED
        } catch (e: CancellationException) {
            if (inFlight != null) blocked = WatchBlock.UNKNOWN
            throw e
        } catch (e: WatchFailure) {
            blocked = e.block
        } catch (_: Exception) {
            blocked = if (inFlight != null) WatchBlock.UNKNOWN else WatchBlock.OFFLINE
        } finally {
            lock.unlock()
        }
    }
}
