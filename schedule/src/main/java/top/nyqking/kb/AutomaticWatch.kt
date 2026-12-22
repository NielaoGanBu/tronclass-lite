package top.nyqking.kb

import android.content.Context
import android.os.SystemClock
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex

internal fun interface AdditionSession {
    suspend fun check(item: OfficialSection, valid: () -> Boolean, locked: (SeatCount) -> Unit): VacancyResult
}

/** 与只读任务没有转换入口。每轮重新验证当前绑定，不将授权、会话或请求交给 Intent。 */
internal class AutomaticWatch(
    private val grant: AdditionGrant, private val session: AdditionSession,
    private val now: () -> Instant = Instant::now, private val elapsed: () -> Long = SystemClock::elapsedRealtime,
) : WatchEngine {
    override val owner = grant.scope
    override val intervalSeconds = grant.task.interval
    @Volatile override var rows = grant.task.items.map { WatchRow(it.target, seats = it.seats) }
        private set
    @Volatile override var blocked: WatchBlock? = null
        private set
    private val mutex = Mutex()
    private val deadline = elapsed() + WatchGrant.LIMIT_MS
    private var next = elapsed() + intervalSeconds * 1000L
    private var cursor = 0
    override val complete get() = rows.none { it.pending }
    override val remainingMs get() = (deadline - elapsed()).coerceAtLeast(0)
    override val delayMs get() = (next - elapsed()).coerceIn(0, remainingMs)

    override suspend fun advance(valid: () -> Boolean) {
        if (!mutex.tryLock()) return
        try {
            if (blocked != null || complete || delayMs > 0L) return
            fun live(): Boolean {
                if (!valid()) return false
                if (remainingMs == 0L || !grant.task.open(now())) throw WatchFailure(WatchBlock.WINDOW)
                return true
            }
            if (!live()) throw CancellationException()
            val index = rows.indices.map { (cursor + it) % rows.size }.first { rows[it].pending }
            val previous = rows[index]
            fun record(seats: SeatCount, outcome: WatchOutcome) {
                rows = rows.toMutableList().apply {
                    set(index, previous.copy(outcome = outcome, seats = seats, checks = previous.checks + 1))
                }
            }
            next = elapsed() + intervalSeconds * 1000L
            val result = session.check(grant.task.items[index], ::live) { record(it, WatchOutcome.UNCERTAIN) }
            if (!live()) throw CancellationException()
            record(result.seats, result.outcome)
            cursor = (index + 1) % rows.size
        } catch (e: CancellationException) {
            if (rows.any { it.outcome == WatchOutcome.UNCERTAIN }) blocked = WatchBlock.UNKNOWN
            throw e
        } catch (e: Exception) {
            blocked = if (rows.any { it.outcome == WatchOutcome.UNCERTAIN } && e !is WatchFailure)
                WatchBlock.UNKNOWN else selectionBlock(e)
        } finally {
            mutex.unlock()
        }
    }

    companion object {
        fun school(ctx: Context, grant: AdditionGrant): AutomaticWatch {
            val context = ctx.applicationContext
            val protocol = OfficialAddition(grant, WatchReservations(context, demo = false))
            val session = AdditionSession { item, valid, locked ->
                CampusSession.selectionRead(context, grant.scope, valid, bindCookies = true) { portal, student ->
                    if (SelectionStore.read(context, grant.scope)?.grade != grant.task.grade)
                        throw WatchFailure(WatchBlock.SESSION)
                    protocol.inspect(portal, student, item, valid, locked)
                }
            }
            return AutomaticWatch(grant, session)
        }
    }
}
