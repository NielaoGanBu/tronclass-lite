package top.nyqking.tronclasslite

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import top.nyqking.kb.KeepAlive
import top.nyqking.tronclasslite.data.Course
import top.nyqking.tronclasslite.data.RollcallAlerts
import top.nyqking.tronclasslite.data.RollcallItem
import top.nyqking.tronclasslite.data.SessionExpiredException
import top.nyqking.tronclasslite.data.Store
import top.nyqking.tronclasslite.data.TronClassApi

private const val PERSISTENT = 410
private const val ALERT = 411
private const val STATUS_CHANNEL = "attendance_monitor"
private const val GENERATION = "monitor_generation"
private const val TWO_HOURS = 2 * 60 * 60 * 1000L
private val pulse = longArrayOf(0, 240, 140, 320)
private val Context.notifications get() = requireNotNull(getSystemService(NotificationManager::class.java))

private fun Context.rollcallIntent() = PendingIntent.getActivity(
    this, 0, Intent(this, MainActivity::class.java).apply {
        action = MainActivity.OPEN_ROLLCALL
        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
    }, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
)

/** One verified session. Only the application context survives Activity disposal. Main thread only. */
internal class RollcallWatch private constructor(store: Store) {
    var store = store
        private set
    private val account = store.accountPreferences().key
    private val context = store.application
    private var ticket = store.sessionEpoch.capture()
    private val alerts = RollcallAlerts()
    var courses = emptyList<Course>()
    var foreground = true
    var onExpired: (() -> Unit)? = null
    val current get() = ticket == store.sessionEpoch.capture() && store.userId > 0

    private fun alertChannel() = if (store.vibrateOnRollcall) "rollcall_vibrate" else "rollcall_sound"

    fun notificationsEnabled(): Boolean {
        val manager = context.notifications
        if (!manager.areNotificationsEnabled()) return false
        return listOf(STATUS_CHANNEL, alertChannel()).none {
            manager.getNotificationChannel(it)?.importance == NotificationManager.IMPORTANCE_NONE
        }
    }

    fun start() {
        if (!current || running.value != null) return
        if (!notificationsEnabled()) {
            Toast.makeText(context, "请先在系统设置中允许点名通知", Toast.LENGTH_LONG).show()
            return
        }
        val generation = runs.begin(this)
        try {
            val request = Intent(context, RollcallMonitorService::class.java).putExtra(GENERATION, generation)
            ContextCompat.startForegroundService(context, request)
        } catch (_: RuntimeException) {
            runs.destroyed(generation)
            unavailable()
        }
    }

    fun unavailable() {
        Toast.makeText(context, "暂时无法启动监控，请检查通知权限或稍后重试", Toast.LENGTH_LONG).show()
    }

    fun stop() {
        running.value?.takeIf { it.watch === this }?.let { runs.stop(it.generation) }
    }

    fun expire() {
        stop()
        if (current) {
            context.notifications.cancel(ALERT)
            onExpired?.invoke() ?: store.clearSession()
        }
    }

    fun observe(items: List<RollcallItem>, baselineOnly: Boolean = false): RollcallItem? {
        if (!current || (!foreground && running.value?.watch !== this)) return null
        val fresh = alerts.observe(items, baselineOnly)
        val first = fresh.firstOrNull() ?: return null
        val notified = running.value?.watch === this && notify(fresh)
        if (!notified && foreground && store.vibrateOnRollcall) {
            context.getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createWaveform(pulse, -1))
        }
        return first
    }

    private fun notify(items: List<RollcallItem>): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        if (!notificationsEnabled()) return false
        val vibrate = store.vibrateOnRollcall
        val channel = NotificationChannel(
            alertChannel(), if (vibrate) "新点名（震动与提示音）" else "新点名（仅提示音）",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            if (vibrate) vibrationPattern = pulse
            enableVibration(vibrate)
        }
        val notification = NotificationCompat.Builder(context, channel.id)
            .setSmallIcon(R.drawable.ic_attendance_notification)
            .setContentTitle(if (items.size > 1) "有 ${items.size} 个新点名" else "有新的点名")
            .setContentText(items.joinToString("、") { it.courseName.ifBlank { "请打开上理助手查看" } })
            .setContentIntent(context.rollcallIntent())
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setTimeoutAfter(15 * 60_000L)
            .build()
        return try {
            context.notifications.createNotificationChannel(channel)
            context.notifications.notify(ALERT, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    companion object {
        val runs = MonitorRuns<RollcallWatch>(SystemClock.elapsedRealtimeNanos())
        val running = runs.active

        /** Reopening from a notification may recreate the Activity while the service is still alive. */
        fun attach(store: Store): RollcallWatch {
            val watch = running.value?.watch
            if (watch != null && watch.account == store.accountPreferences().key) {
                watch.store = store
                watch.ticket = store.sessionEpoch.capture()
                return watch
            }
            clear(store.application)
            return RollcallWatch(store)
        }

        fun clear(context: Context) {
            running.value?.watch?.stop()
            context.notifications.cancel(ALERT)
        }
    }
}

/** A stale stop button cannot start the service or stop a newer generation. */
class StopMonitorReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        RollcallWatch.runs.stop(intent.getLongExtra(GENERATION, 0))
    }
}

/** No persistent enable bit or automatic restart. Only a user action can start a new window. */
class RollcallMonitorService : Service() {
    private var polling: CoroutineScope? = null
    private var ownedGeneration = 0L
    private var ownedStartId = 0

    override fun onBind(intent: Intent?) = null

    private fun promote(generation: Long) {
        notifications.createNotificationChannel(
            NotificationChannel(STATUS_CHANNEL, "上课防漏签", NotificationManager.IMPORTANCE_LOW),
        )
        val status = statusNotification(stopAction(generation), null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(this, PERSISTENT, status, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(PERSISTENT, status)
        }
    }

    private fun stopAction(generation: Long) = PendingIntent.getBroadcast(
        this, 0, Intent(this, StopMonitorReceiver::class.java)
            .setAction("stop.$generation").putExtra(GENERATION, generation),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun statusNotification(stop: PendingIntent, summary: String?) =
        NotificationCompat.Builder(this, STATUS_CHANNEL)
            .setSmallIcon(R.drawable.ic_attendance_notification)
            .setContentTitle("上课防漏签已开启")
            .setContentText(summary ?: "正在检查新点名，最长运行 2 小时")
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(rollcallIntent())
            .setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(R.drawable.ic_attendance_notification, "停止监控", stop)
            .build()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val generation = intent?.getLongExtra(GENERATION, 0) ?: 0
        val runs = RollcallWatch.runs
        val next = try {
            runs.delivered(
                generation,
                promote = { promote(generation) },
                valid = { it.current },
                stop = { finishMonitor(generation, startId) },
            )
        } catch (_: RuntimeException) {
            runs.active.value?.takeIf { it.generation == generation }?.watch?.unavailable()
            runs.destroyed(generation)
            finishMonitor(generation, startId)
            null
        } ?: return START_NOT_STICKY

        polling?.cancel()
        ownedGeneration = generation
        ownedStartId = startId
        KeepAlive.monitorStarted(applicationContext, generation)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        polling = scope
        val deadline = SystemClock.elapsedRealtime() + TWO_HOURS
        scope.launch {
            delay(TWO_HOURS)
            RollcallWatch.runs.stop(generation)
        }
        scope.launch {
            fun valid() = next.current && RollcallWatch.running.value?.generation == generation && SystemClock.elapsedRealtime() < deadline
            var shown: String? = null
            var checkedMinute = -1L
            while (isActive && valid() && next.notificationsEnabled()) {
                // 沿用同一个监控循环更新常驻状态，不再同时运行第二个课表前台服务。
                val minute = System.currentTimeMillis() / 60_000L
                if (minute != checkedMinute) {
                    checkedMinute = minute
                    val summary = kotlinx.coroutines.withContext(Dispatchers.IO) {
                        runCatching { KeepAlive.monitorSummary(applicationContext) }.getOrNull()
                    }
                    if (summary != shown && valid()) {
                        shown = summary
                        runCatching { notifications.notify(PERSISTENT, statusNotification(stopAction(generation), summary)) }
                    }
                }
                // The existing four-second foreground feed already submits observations to this watch.
                if (!next.foreground) {
                    try {
                        val items = TronClassApi(next.store).todayRollcalls(next.courses) { partial ->
                            if (valid()) next.observe(partial)
                        }
                        if (valid()) next.observe(items)
                    } catch (_: SessionExpiredException) {
                        if (valid()) next.expire()
                        break
                    } catch (cancel: CancellationException) {
                        // Verification can rotate the epoch while reattaching the same account.
                        if (!isActive) throw cancel
                        if (!valid()) break
                    } catch (_: Exception) {
                        // A transient network failure leaves the session and deduplication state intact.
                    }
                }
                delay(18_000)
            }
            RollcallWatch.runs.stop(generation)
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        if (startId == ownedStartId) RollcallWatch.runs.stop(ownedGeneration)
    }

    private fun finishMonitor(generation: Long, startId: Int) {
        if (ownedGeneration == generation) {
            polling?.cancel()
            polling = null
        }
        // The framework ignores this stop when a newer start is already queued.
        stopSelf(startId)
    }

    override fun onDestroy() {
        polling?.cancel()
        RollcallWatch.runs.destroyed(ownedGeneration)
        KeepAlive.monitorStopped(applicationContext, ownedGeneration)
        super.onDestroy()
    }
}
