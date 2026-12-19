package top.nyqking.kb

import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 「不得翘课」闹钟级强提醒的状态与操作入口。
 * 响铃本身由 [MustAlarmService] 承担，全屏页 [MustAlarmActivity] 和通知按钮都走这里。
 */
object MustAlarm {
    const val NOTIF_ID = 4100
    const val ACTION_DISMISS = "top.nyqking.kb.MUST_DISMISS"
    const val ACTION_SNOOZE = "top.nyqking.kb.MUST_SNOOZE"
    const val ACTION_SILENCE = "top.nyqking.kb.MUST_SILENCE"

    enum class Phase { IDLE, RINGING, SILENCED }

    private val _phase = MutableStateFlow(Phase.IDLE)
    val phase: StateFlow<Phase> = _phase
    internal fun setPhase(p: Phase) { _phase.value = p }

    /** 我出发了：停止响铃并收起通知 */
    fun dismiss(ctx: Context) {
        MustAlarmService.instance?.finish(keepNotification = false)
        NotificationManagerCompat.from(ctx).cancel(NOTIF_ID)
        Buzz.stop(ctx)
        _phase.value = Phase.IDLE
    }

    /** 5 分钟后再提醒 */
    fun snooze(ctx: Context, alert: ClassReminders.Alert?) {
        if (alert != null) ClassReminders.snooze(ctx, alert)
        dismiss(ctx)
    }

    /** 只停止响铃和震动，通知留着 */
    fun silence(ctx: Context) {
        val service = MustAlarmService.instance
        if (service != null) service.finish(keepNotification = true) else Buzz.stop(ctx)
        if (_phase.value == Phase.RINGING) _phase.value = Phase.SILENCED
    }

    internal fun actionIntent(ctx: Context, action: String, alert: ClassReminders.Alert, code: Int): PendingIntent =
        PendingIntent.getBroadcast(
            ctx,
            code,
            alert.into(Intent(ctx, MustAlarmActionReceiver::class.java).setAction(action)),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    internal fun fullScreenIntent(ctx: Context, alert: ClassReminders.Alert): PendingIntent =
        PendingIntent.getActivity(
            ctx,
            NOTIF_ID,
            alert.into(
                Intent(ctx, MustAlarmActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
            ),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    internal fun notification(ctx: Context, alert: ClassReminders.Alert, ringing: Boolean): android.app.Notification {
        val title = ClassReminders.title(alert, strong = true)
        val body = ClassReminders.body(alert)
        val open = fullScreenIntent(ctx, alert)
        val minutes = if (alert.startAt > 0) ((alert.startAt - System.currentTimeMillis() + 59_999L) / 60_000L).coerceAtLeast(0) else alert.lead.toLong()
        val red = Color.parseColor("#D92D3A")
        val island = VivoIsland.extras(
            ctx,
            VivoIsland.Spec(
                op = if (ringing) VivoIsland.OP_CREATE else VivoIsland.OP_UPDATE,
                title = alert.course,
                content = listOf(alert.time, alert.sections).filter { it.isNotBlank() }.joinToString(" · "),
                describe = when {
                    alert.kind == ClassReminders.KIND_EXAM -> if (minutes > 0) "考试 · $minutes 分钟后开考" else "考试 · 已经开考"
                    minutes > 0 -> "不得翘课 · $minutes 分钟后上课"
                    else -> "不得翘课 · 已经上课"
                },
                coreInfo = alert.place,
                islandText = alert.place,
                right = VivoIsland.Right.Text(if (minutes > 0) "${minutes}分后" else "上课了", red),
                capsuleText = "${alert.place} · ${if (alert.kind == ClassReminders.KIND_EXAM) "考试" else "不得翘课"}",
                accent = red,
                click = open,
                record = if (ringing) 0 else 1,
            ),
        )
        return NotificationCompat.Builder(ctx, ClassReminders.CHANNEL_MUST)
            .addExtras(island)
            .setSmallIcon(R.drawable.kb_ic_notif_class)
            .setContentTitle(title)
            .setContentText(
                if (alert.kind == ClassReminders.KIND_CLASS && alert.reason.isNotBlank()) "理由：${alert.reason} · ${alert.course}"
                else body.lineSequence().first(),
            )
            .setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(title).bigText(body))
            .setColor(Color.parseColor("#D92D3A"))
            .setColorized(true)
            .setSubText(
                when {
                    alert.kind == ClassReminders.KIND_EXAM -> if (ringing) "考试 · 正在响铃" else "考试提醒"
                    ringing -> "不得翘课 · 正在响铃"
                    else -> "不得翘课强提醒"
                },
            )
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(ringing)
            .setAutoCancel(!ringing)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .apply { if (ringing) setFullScreenIntent(open, true) }
            .setDeleteIntent(actionIntent(ctx, ACTION_SILENCE, alert, NOTIF_ID + 3))
            .addAction(0, "我出发了", actionIntent(ctx, ACTION_DISMISS, alert, NOTIF_ID + 1))
            .addAction(0, "${ClassReminders.SNOOZE_MINUTES} 分钟后再提醒", actionIntent(ctx, ACTION_SNOOZE, alert, NOTIF_ID + 2))
            .build()
    }
}

/** 通知上的“我出发了 / 稍后提醒 / 划掉”按钮 */
class MustAlarmActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ctx = context.applicationContext
        when (intent.action) {
            MustAlarm.ACTION_DISMISS -> MustAlarm.dismiss(ctx)
            MustAlarm.ACTION_SNOOZE -> MustAlarm.snooze(ctx, ClassReminders.Alert.from(intent))
            MustAlarm.ACTION_SILENCE -> MustAlarm.silence(ctx)
        }
    }
}

/**
 * 循环响铃 + 持续强震，最长 [RING_MS]，像闹钟一样。
 * Android 14+ 用 shortService 类型（无需额外权限，系统上限 3 分钟）；由精确闹钟拉起，属于允许后台启动前台服务的情形。
 */
class MustAlarmService : Service() {
    companion object {
        private const val ACTION_START = "top.nyqking.kb.MUST_ALARM_START"
        private const val EXTRA_RING = "ring"
        private const val RING_MS = 60_000L

        @Volatile
        internal var instance: MustAlarmService? = null
            private set

        /** 返回 false 表示系统不让起前台服务，调用方自行退回普通横幅 */
        fun start(ctx: Context, alert: ClassReminders.Alert, ring: Boolean): Boolean = runCatching {
            val intent = alert.into(Intent(ctx, MustAlarmService::class.java).setAction(ACTION_START))
                .putExtra(EXTRA_RING, ring)
            ContextCompat.startForegroundService(ctx, intent)
            true
        }.getOrDefault(false)
    }

    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var focus: AudioFocusRequest? = null
    private var current: ClassReminders.Alert? = null
    private val timeout = Runnable { finish(keepNotification = true) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val alert = ClassReminders.Alert.from(intent)
        if (intent?.action != ACTION_START || alert == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val started = runCatching {
            ServiceCompat.startForeground(
                this,
                MustAlarm.NOTIF_ID,
                MustAlarm.notification(this, alert, ringing = true),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE else 0,
            )
        }.isSuccess
        if (!started) {
            // 拿不到前台身份：至少把横幅发出去并强震一轮
            try {
                NotificationManagerCompat.from(this).notify(MustAlarm.NOTIF_ID, MustAlarm.notification(this, alert, ringing = false))
            } catch (_: SecurityException) {
                NotificationManagerCompat.from(this).cancel(MustAlarm.NOTIF_ID)
            }
            Buzz.must(this, repeat = false)
            stopSelf()
            return START_NOT_STICKY
        }

        stopRinging()
        current = alert
        MustAlarm.setPhase(MustAlarm.Phase.RINGING)
        Buzz.must(this, repeat = true)
        if (intent.getBooleanExtra(EXTRA_RING, true)) startRinging()
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, RING_MS)
        return START_NOT_STICKY
    }

    private fun startRinging() {
        val uri = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            ?: return
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val audio = getSystemService(AudioManager::class.java)
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attrs)
            .build()
            .also { req -> runCatching { audio?.requestAudioFocus(req) } }
        player = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(attrs)
                setDataSource(this@MustAlarmService, uri)
                isLooping = true
                prepare()
                start()
            }
        }.getOrNull()
    }

    private fun stopRinging() {
        handler.removeCallbacks(timeout)
        player?.let { p -> runCatching { p.stop() }; p.release() }
        player = null
        focus?.let { req -> runCatching { getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(req) } }
        focus = null
        Buzz.stop(this)
    }

    /** 停止响铃；keepNotification 时把通知换成不再响的普通版本留在通知栏 */
    internal fun finish(keepNotification: Boolean) {
        stopRinging()
        val alert = current
        if (keepNotification && alert != null) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
            try {
                NotificationManagerCompat.from(this).notify(MustAlarm.NOTIF_ID, MustAlarm.notification(this, alert, ringing = false))
            } catch (_: SecurityException) {
                NotificationManagerCompat.from(this).cancel(MustAlarm.NOTIF_ID)
            }
            MustAlarm.setPhase(MustAlarm.Phase.SILENCED)
        } else {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            MustAlarm.setPhase(MustAlarm.Phase.IDLE)
        }
        current = null
        stopSelf()
    }

    /** shortService 到系统上限时的回调（Android 14 / 15+ 两个版本的签名） */
    override fun onTimeout(startId: Int) {
        finish(keepNotification = true)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        finish(keepNotification = true)
    }

    override fun onDestroy() {
        stopRinging()
        if (instance === this) instance = null
        if (MustAlarm.phase.value == MustAlarm.Phase.RINGING) MustAlarm.setPhase(MustAlarm.Phase.SILENCED)
        super.onDestroy()
    }
}
