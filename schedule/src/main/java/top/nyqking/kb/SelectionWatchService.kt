package top.nyqking.kb

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal object WatchNotifications {
    const val RUNNING = 4452
    const val RESULT = 4453
    const val CHANNEL = "selection_watch_monitor"
    const val OUTCOME = "selection_watch_result"
    private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    private fun manager(ctx: Context) = checkNotNull(ctx.getSystemService(NotificationManager::class.java))

    fun allowed(ctx: Context): Boolean {
        val nm = manager(ctx)
        return ClassReminders.hasNotificationPermission(ctx) && nm.areNotificationsEnabled() &&
            listOf(CHANNEL, OUTCOME).none { nm.getNotificationChannel(it)?.importance == NotificationManager.IMPORTANCE_NONE }
    }

    fun prepare(ctx: Context) {
        val nm = manager(ctx)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "选课余量监测", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(OUTCOME, "选课余量结果", NotificationManager.IMPORTANCE_DEFAULT))
        nm.cancel(RESULT)
        check(allowed(ctx))
    }

    private fun base(ctx: Context, channel: String) = Notification.Builder(ctx, channel)
        .setSmallIcon(R.drawable.kb_ic_notif_class)
        .setVisibility(Notification.VISIBILITY_PRIVATE)
        .apply {
            if (ctx.packageManager.getLaunchIntentForPackage(ctx.packageName) != null) {
                val intent = ScheduleNavigation.intent(ctx).setAction(ScheduleNavigation.SELECTION)
                setContentIntent(PendingIntent.getActivity(ctx, RUNNING, intent, FLAGS))
            }
        }

    fun running(ctx: Context, state: WatchDisplay): Notification {
        fun control(action: String, title: String): Notification.Action {
            val intent = Intent(ctx, WatchControlReceiver::class.java).setAction("$action/${state.id}")
            return Notification.Action.Builder(null, title, PendingIntent.getBroadcast(ctx, RUNNING, intent, FLAGS)).build()
        }
        return base(ctx, CHANNEL).setOngoing(true).setOnlyAlertOnce(true)
            .setContentTitle(when {
                state.automatic -> "自动加选中 · 每班限一次"
                state.owner == null -> "本机演示 · 余量监测中"
                else -> "教务余量监测中 · 只读"
            })
            .setContentText("${state.summary} · 每 ${state.interval / 60} 分钟查一班")
            .addAction(control("pause", "暂停")).addAction(control("stop", "停止"))
            .apply {
                if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            }.build()
    }

    @SuppressLint("MissingPermission")
    fun update(ctx: Context, state: WatchDisplay) {
        if (allowed(ctx)) manager(ctx).notify(RUNNING, running(ctx, state))
    }

    @SuppressLint("MissingPermission")
    fun result(ctx: Context, state: WatchDisplay) {
        if (!allowed(ctx)) return
        val hits = state.rows.mapIndexedNotNull { i, row -> (i + 1).takeIf { row.outcome == WatchOutcome.AVAILABLE } }
        val label = if (hits.isNotEmpty()) "第 ${hits.joinToString("、")} 个目标有余量" else state.summary
        val detail = listOf(label, state.message, if (state.owner == null) "仅合成数据" else "请到官网核对")
            .filter(String::isNotBlank).joinToString(" · ")
        runCatching {
            manager(ctx).notify(RESULT, base(ctx, OUTCOME).setAutoCancel(true)
                .setContentTitle((when {
                    state.automatic -> "自动加选"
                    state.owner == null -> "模拟选课"
                    else -> "教务余量"
                }) + " · ${state.phase.title}").setContentText(detail)
                .setStyle(Notification.BigTextStyle().bigText(detail))
                .setTimeoutAfter(30 * 60_000L).build())
        }
    }

    fun clear(ctx: Context) {
        manager(ctx).cancel(RESULT)
        manager(ctx).cancel(RUNNING)
    }
}

class WatchControlReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val id = action.substringAfter('/')
        when (action.substringBefore('/')) {
            "pause" -> WatchJobs.finish(context, id, WatchPhase.PAUSED)
            "stop" -> WatchJobs.finish(context, id, WatchPhase.STOPPED)
        }
    }
}

/** 只有用户从可见页启动。无开机恢复、后台拉起、悬浮窗、闹钟或唤醒锁。 */
class SelectionWatchService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var owned: String? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.action
        val engine = id?.let(WatchJobs::take)
        if (engine == null) {
            if (owned?.let(WatchJobs::valid) != true) stopSelf(startId)
            return START_NOT_STICKY
        }
        owned = id
        try {
            val notice = WatchNotifications.running(this, checkNotNull(WatchJobs.display.value))
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(WatchNotifications.RUNNING, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else startForeground(WatchNotifications.RUNNING, notice)
        } catch (_: RuntimeException) {
            finish(id, WatchPhase.BLOCKED, "系统限制了前台服务")
            return START_NOT_STICKY
        }
        scope.launch {
            try {
                while (isActive && WatchJobs.valid(id)) {
                    if (!WatchNotifications.allowed(this@SelectionWatchService)) {
                        finish(id, WatchPhase.BLOCKED, "系统通知已关闭")
                        break
                    }
                    if (engine.remainingMs == 0L) {
                        finish(id, WatchPhase.BLOCKED, "已到 30 分钟授权上限")
                        break
                    }
                    if (engine.delayMs > 0) {
                        // 仅本机检查授权与通知状态，此处不查询教务数据。
                        delay(minOf(5_000L, engine.delayMs))
                        continue
                    }
                    val before = engine.rows
                    if (engine is AutomaticWatch) {
                        // 任务等待期间账号或通知授权随时可能撤销，交付前再核验代次。
                        if (!WatchJobs.valid(id)) break
                    }
                    val advanced = withTimeoutOrNull(minOf(engine.remainingMs, 30_000L)) {
                        engine.advance { WatchJobs.valid(id) && WatchNotifications.allowed(this@SelectionWatchService) }
                        true
                    }
                    val state = WatchJobs.update(id, engine) ?: break
                    val blocked = engine.blocked
                    when {
                        blocked != null -> finish(id, WatchPhase.BLOCKED, blocked.label)
                        advanced != true -> finish(id, WatchPhase.BLOCKED, "本次检查超时，已暂停")
                        engine.complete -> finish(id, WatchPhase.DONE)
                        else -> {
                            WatchNotifications.update(this@SelectionWatchService, state)
                            if (state.rows.zip(before).any { (row, old) -> !row.pending && old.pending })
                                WatchNotifications.result(this@SelectionWatchService, state.copy(message = if (state.owner == null) "有教学班已完成核对" else "教学班状态已更新"))
                        }
                    }
                }
            } catch (_: CancellationException) {
                if (WatchJobs.valid(id)) finish(id, WatchPhase.BLOCKED, "授权中断，请核对结果")
            } catch (_: Exception) {
                finish(id, WatchPhase.BLOCKED, "检查中断，请核对结果")
            }
        }
        return START_NOT_STICKY
    }

    private fun finish(id: String, phase: WatchPhase, message: String = "") {
        WatchJobs.finish(this, id, phase, message)
        if (owned == id) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        owned?.let { finish(it, WatchPhase.BLOCKED, "系统已结束后台运行") } ?: stopSelf()
    }

    override fun onDestroy() {
        owned?.let { WatchJobs.finish(this, it, WatchPhase.BLOCKED, "服务已中断，未自动重启") }
        scope.cancel()
        super.onDestroy()
    }
}
