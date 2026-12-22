package top.nyqking.kb

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class WatchPhase(val title: String) {
    STARTING("正在启动"), RUNNING("监测中"), PAUSED("已暂停"), BLOCKED("安全暂停"),
    DONE("监测完成"), STOPPED("已停止"),
}

internal data class WatchDisplay(
    val id: String, val phase: WatchPhase, val rows: List<WatchRow>, val interval: Int,
    val owner: SelectionScope? = null, val message: String = "", val nextAt: Long = 0L, val endsAt: Long = 0L,
    val automatic: Boolean = false,
) {
    val active get() = phase == WatchPhase.STARTING || phase == WatchPhase.RUNNING
    val summary get() = if (automatic) "加选已核实 ${rows.count { it.outcome == WatchOutcome.ADDED }} / ${rows.size} 班"
        else if (owner != null) "有余量 ${rows.count { it.outcome == WatchOutcome.AVAILABLE }} / ${rows.size} 班"
        else "已核实 ${rows.count { it.outcome == WatchOutcome.ADDED || it.outcome == WatchOutcome.ALREADY }} / ${rows.size} 班"
}

/** 只有显式授权才能创建任务。Intent 只携带随机代次，不能恢复任务、改变目标或触发授权。 */
internal object WatchJobs {
    private val mutable = MutableStateFlow<WatchDisplay?>(null)
    val display = mutable.asStateFlow()
    private var watch: WatchEngine? = null

    @Synchronized fun start(ctx: Context, engine: WatchEngine): Boolean {
        if (watch != null || !WatchNotifications.allowed(ctx)) return false
        if (engine.owner == null && !BuildConfig.DEBUG) return false
        if (engine.owner != null && engine !is VacancyWatch && engine !is AutomaticWatch) return false
        watch = engine
        return launch(ctx, engine)
    }

    @Synchronized fun resume(ctx: Context, id: String): Boolean {
        val run = display.value ?: return false
        val engine = watch ?: return false
        if (id != run.id || run.phase != WatchPhase.PAUSED || engine.blocked != null || engine.remainingMs == 0L ||
            !WatchNotifications.allowed(ctx)) return false
        return launch(ctx, engine)
    }

    private fun launch(ctx: Context, engine: WatchEngine): Boolean {
        val id = UUID.randomUUID().toString()
        val now = SystemClock.elapsedRealtime()
        mutable.value = WatchDisplay(id, WatchPhase.STARTING, engine.rows, engine.intervalSeconds, engine.owner,
            nextAt = now + engine.delayMs, endsAt = now + engine.remainingMs, automatic = engine is AutomaticWatch)
        return try {
            WatchNotifications.prepare(ctx)
            checkNotNull(ctx.startForegroundService(Intent(ctx, SelectionWatchService::class.java).setAction(id)))
            true
        } catch (_: RuntimeException) {
            finish(ctx, id, WatchPhase.BLOCKED, "前台服务启动失败，请检查系统通知和后台限制")
            false
        }
    }

    @Synchronized fun take(id: String): WatchEngine? {
        val current = display.value ?: return null
        if (current.id != id || current.phase != WatchPhase.STARTING) return null
        mutable.value = current.copy(phase = WatchPhase.RUNNING)
        return watch
    }

    fun valid(id: String) = display.value?.let { it.id == id && it.active } == true

    @Synchronized fun update(id: String, engine: WatchEngine): WatchDisplay? {
        val current = display.value ?: return null
        if (!valid(id) || watch !== engine) return null
        val next = current.copy(rows = engine.rows, nextAt = SystemClock.elapsedRealtime() + engine.delayMs)
        mutable.value = next
        return next
    }

    @Synchronized fun finish(ctx: Context, id: String, phase: WatchPhase, message: String = "") {
        val current = display.value ?: return
        if (current.id != id || (!current.active && !(phase == WatchPhase.STOPPED &&
                current.phase in listOf(WatchPhase.PAUSED, WatchPhase.BLOCKED)))) return
        val engine = watch ?: return
        val unresolved = engine.rows.any { it.outcome == WatchOutcome.UNCERTAIN }
        val safePause = phase == WatchPhase.PAUSED && (unresolved || engine.blocked != null)
        val result = current.copy(
            phase = if (safePause) WatchPhase.BLOCKED else phase, rows = engine.rows,
            message = if (safePause || unresolved) listOf(message, WatchBlock.UNKNOWN.label)
                .filter(String::isNotBlank).distinct().joinToString(" · ") else message, nextAt = 0,
        )
        mutable.value = result
        if (current.active) runCatching { ctx.stopService(Intent(ctx, SelectionWatchService::class.java)) }
        WatchNotifications.result(ctx, result)
    }

    @Synchronized fun clear(ctx: Context) {
        val previous = display.value
        mutable.value = null
        watch = null
        if (previous?.active == true) runCatching { ctx.stopService(Intent(ctx, SelectionWatchService::class.java)) }
        runCatching { WatchNotifications.clear(ctx) }
    }
}
