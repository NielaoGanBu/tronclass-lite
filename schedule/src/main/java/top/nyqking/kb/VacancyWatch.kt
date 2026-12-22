package top.nyqking.kb

import android.content.Context
import android.os.SystemClock
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex

internal fun selectionBlock(error: Exception): WatchBlock = when (error) {
    is WatchFailure -> error.block
    is UsstPortal.SignInRequired -> WatchBlock.SESSION
    is UsstPortal.HttpFailure -> if (error.status == 429) WatchBlock.LIMIT else WatchBlock.PERMISSION
    is java.io.IOException -> WatchBlock.OFFLINE
    else -> WatchBlock.DATA
}

/** 授权绑定这一批本人查询结果。正式只读任务不持有加选接口或可写能力。 */
internal class VacancyGrant(
    val snapshot: SelectionSnapshot, val grade: SelectionRound.Grade, selected: List<OfficialSection>, val interval: Int,
) {
    val items = selected.toList()
    init {
        require(snapshot.scope.term == SelectionRound.TERM && snapshot.open && interval in WatchGrant.intervals)
        require(grade != SelectionRound.Grade.OTHER && (snapshot.grade.isBlank() || snapshot.grade == grade.name.drop(1)))
        require(items.isNotEmpty() && items.all { it in snapshot.sections && it.seats != null &&
            it.request?.kind == SelectionRead.CLASSES && it.request.course == it.target.kchId })
        require(items.distinctBy { it.target.jxbId }.size == items.size)
        require(items.none { item -> snapshot.chosen.orEmpty().any { it.section == item.target.jxbId ||
            it.course == item.target.kchId } })
    }

    fun open(now: Instant) = SelectionRound.status(now, grade).phase == SelectionRound.Phase.OPEN
}

internal data class VacancyResult(val seats: SeatCount, val outcome: WatchOutcome)

internal fun interface VacancyReader {
    suspend fun check(item: OfficialSection, valid: () -> Boolean): VacancyResult
}

internal class SchoolVacancyReader(ctx: Context, private val grant: VacancyGrant) : VacancyReader {
    private val context = ctx.applicationContext
    override suspend fun check(item: OfficialSection, valid: () -> Boolean) =
        CampusSession.selectionRead(context, grant.snapshot.scope, valid) { portal, _ ->
            inspect(portal, grant, item)
        }

    companion object {
        fun inspect(portal: UsstPortal, grant: VacancyGrant, item: OfficialSection): VacancyResult {
            require(item in grant.items)
            val request = checkNotNull(item.request)
            val target = item.target
            val courses = grant.snapshot.courses.associateBy { it.id }
            val match = SelectionReads.classes(request.read(portal), request, courses, target.category)
                .single { it.target.jxbId == target.jxbId }
            require(match.target == target && match.time == item.time && match.room == item.room)
            val count = checkNotNull(match.seats)
            if (count.remaining == 0) return VacancyResult(count, WatchOutcome.FULL)
            // 有余量才刷新本人已选。已选入口未被页面提供时仅报告余量，不推断资格。
            val chosen = grant.snapshot.chosenRequest?.let { SelectionReads.chosen(it.read(portal)) }.orEmpty()
            val outcome = when {
                chosen.any { it.section == target.jxbId } -> WatchOutcome.ALREADY
                chosen.any { it.course == target.kchId } -> WatchOutcome.OTHER_CLASS
                else -> WatchOutcome.AVAILABLE
            }
            return VacancyResult(count, outcome)
        }
    }
}

internal class VacancyWatch(
    private val grant: VacancyGrant, private val reader: VacancyReader,
    private val now: () -> Instant = Instant::now, private val elapsed: () -> Long = SystemClock::elapsedRealtime,
) : WatchEngine {
    override val owner = grant.snapshot.scope
    override val intervalSeconds = grant.interval
    override var rows = grant.items.map { WatchRow(it.target, seats = it.seats) }
        private set
    override var blocked: WatchBlock? = null
        private set
    private val lock = Mutex()
    private var cursor = 0
    // 刚在官网查过，不在用户按下启动时重复请求。
    private var next = elapsed() + intervalSeconds * 1000L
    private val end = elapsed() + WatchGrant.LIMIT_MS
    override val complete get() = rows.none { it.pending }
    override val remainingMs get() = (end - elapsed()).coerceAtLeast(0)
    override val delayMs get() = (next - elapsed()).coerceIn(0, remainingMs)

    override suspend fun advance(valid: () -> Boolean) {
        if (!lock.tryLock()) return
        try {
            if (blocked != null || complete || delayMs > 0L) return
            fun current(): Boolean {
                if (!valid()) return false
                if (remainingMs == 0L || !grant.open(now())) throw WatchFailure(WatchBlock.WINDOW)
                return true
            }
            if (!current()) throw CancellationException()
            val index = rows.indices.map { (cursor + it) % rows.size }.first { rows[it].pending }
            next = elapsed() + intervalSeconds * 1000L
            val result = reader.check(grant.items[index], ::current)
            if (!current()) throw CancellationException()
            val row = rows[index]
            rows = rows.toMutableList().apply {
                set(index, row.copy(outcome = result.outcome, seats = result.seats, checks = row.checks + 1))
            }
            cursor = (index + 1) % rows.size
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            blocked = selectionBlock(e)
        } finally {
            lock.unlock()
        }
    }
}
