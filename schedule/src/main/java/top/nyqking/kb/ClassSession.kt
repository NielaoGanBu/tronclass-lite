package top.nyqking.kb

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.time.Duration
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import top.nyqking.kb.ui.clockRange
import top.nyqking.kb.ui.hasValidRoom
import top.nyqking.kb.ui.hm

/**
 * 上课期间的事：
 * - 实时进度通知：教室、倒计时、进度条；Android 16 起申请成“实时动态”（状态栏胶囊 + 锁屏顶部）。
 * - 上课自动勿扰：上课时打开勿扰，下课恢复；两节课间隔不超过 [KEEP_DND_GAP_MIN] 分钟时保持不关。
 * 只靠两条闹钟：上下课边界（精确、唤醒）和课中每 5 分钟刷新一次进度（非唤醒）。
 */
object ClassSession {
    private const val ACTION_TICK = "top.nyqking.kb.SESSION_TICK"
    private const val REQ_BOUNDARY = 2101
    private const val REQ_PROGRESS = 2102
    private const val NOTIF_ID = 4200
    private const val PROGRESS_MIN = 5L
    private const val KEEP_DND_GAP_MIN = 20L

    private const val PREFS = "class_session"
    private const val KEY_DND_SET = "dnd_set_by_us"
    /** 当前原子岛对应的那节课；同一节课后续发的是“更新”，换课或下课才重新“创建” */
    private const val KEY_ISLAND_SLOT = "island_slot"

    fun hasDndAccess(ctx: Context): Boolean =
        ctx.getSystemService(NotificationManager::class.java)?.isNotificationPolicyAccessGranted == true

    private fun notifyLive(ctx: Context, tag: String, id: Int, notification: android.app.Notification) {
        try {
            NotificationManagerCompat.from(ctx).notify(tag, id, notification)
        } catch (e: SecurityException) {
            throw IllegalStateException("无法发送实况通知", e)
        }
    }

    fun sync(ctx: Context, now: ZonedDateTime = ZonedDateTime.now()) {
        val settings = ClassReminders.readSettings(ctx)
        val schedule = ScheduleStore.load(ctx)
        val live = schedule?.liveAt(now.toInstant())
        val next = schedule?.nextAfter(now.toInstant())

        // 1. 实时进度通知（vivo 手机上同时申请原子岛）
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (live != null && settings.liveEnabled && ClassReminders.hasNotificationPermission(ctx)) {
            ClassReminders.ensureChannels(ctx)
            val slotKey = "${Schedule.occurrenceKey(live.course, live.week)}|${live.date}"
            val op = if (prefs.getString(KEY_ISLAND_SLOT, null) == slotKey) VivoIsland.OP_UPDATE else VivoIsland.OP_CREATE
            runCatching {
                NotificationManagerCompat.from(ctx).cancel(NOTIF_ID) // 1.8 发的无 tag 旧通知
                notifyLive(ctx,
                    VivoIsland.TAG,
                    NOTIF_ID,
                    liveNotification(ctx, live, schedule?.mustReason(live) != null, next, now, op),
                )
            }.onSuccess { prefs.edit().putString(KEY_ISLAND_SLOT, slotKey).apply() }
                .onFailure { Log.w("ClassSession", "Live notification failed", it) }
        } else {
            cancelLive(ctx)
        }

        // 2. 上课自动勿扰
        syncDnd(ctx, settings, live, next, now)

        // 3. 下一次边界：本节下课，或下一节上课
        val showLive = settings.liveEnabled && ClassReminders.hasNotificationPermission(ctx)
        val wanted = showLive || settings.autoDnd
        val boundary = when {
            !wanted || schedule == null -> null
            live != null -> live.endInstant
            else -> next?.startInstant
        }
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        if (boundary != null) {
            val ms = boundary.toEpochMilli() + 1_000L
            val pi = tick(ctx, REQ_BOUNDARY)
            val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi) else am.setWindow(AlarmManager.RTC_WAKEUP, ms, 60_000L, pi)
        } else {
            am.cancel(tick(ctx, REQ_BOUNDARY))
        }
        if (live != null && showLive) {
            val at = now.toInstant().plusSeconds(PROGRESS_MIN * 60).truncatedTo(ChronoUnit.MINUTES)
            if (at.isBefore(live.endInstant)) am.setWindow(AlarmManager.RTC, at.toEpochMilli(), 60_000L, tick(ctx, REQ_PROGRESS))
            else am.cancel(tick(ctx, REQ_PROGRESS))
        } else {
            am.cancel(tick(ctx, REQ_PROGRESS))
        }

        NextClassTile.requestRefresh(ctx)
    }

    private fun syncDnd(ctx: Context, settings: ClassReminders.Settings, live: Schedule.Slot?, next: Schedule.Slot?, now: ZonedDateTime) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val setByUs = prefs.getBoolean(KEY_DND_SET, false)
        if (!nm.isNotificationPolicyAccessGranted) {
            if (setByUs) prefs.edit().putBoolean(KEY_DND_SET, false).apply()
            return
        }
        val shortBreak = next != null && Duration.between(now.toInstant(), next.startInstant).toMinutes() <= KEEP_DND_GAP_MIN
        val wantOn = settings.autoDnd && (live != null || (setByUs && shortBreak))
        val filter = nm.currentInterruptionFilter
        when {
            wantOn && !setByUs && filter == NotificationManager.INTERRUPTION_FILTER_ALL -> {
                runCatching { nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY) }
                    .onSuccess { prefs.edit().putBoolean(KEY_DND_SET, true).apply() }
            }
            !wantOn && setByUs -> {
                // 只撤销自己开的；用户中途自己改过就不动
                if (filter == NotificationManager.INTERRUPTION_FILTER_PRIORITY) {
                    runCatching { nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL) }
                }
                prefs.edit().putBoolean(KEY_DND_SET, false).apply()
            }
        }
    }

    private fun cancelLive(ctx: Context) {
        val nm = NotificationManagerCompat.from(ctx)
        nm.cancel(VivoIsland.TAG, NOTIF_ID)
        nm.cancel(NOTIF_ID) // 1.8 发的通知没有 tag
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_ISLAND_SLOT).apply()
    }

    /** 提醒设置里的“预览”：发一条 3 分钟后自动消失的假上课通知，方便看原子岛 / 实时动态效果 */
    fun preview(ctx: Context) {
        if (!ClassReminders.hasNotificationPermission(ctx)) return
        ClassReminders.ensureChannels(ctx)
        val now = ZonedDateTime.now().truncatedTo(ChronoUnit.MINUTES)
        val schoolStart = now.minusMinutes(62).schoolTime()
        val schoolEnd = now.plusMinutes(23).schoolTime()
        val course = Schedule.Course("大学物理A(2)（预览）", "三教406", "", schoolStart.dayOfWeek.value, 6, 7, emptySet())
        val slot = Schedule.Slot(course, schoolStart.toLocalDate(), 1, schoolStart.toLocalTime(), schoolEnd.toLocalTime(), endDate = schoolEnd.toLocalDate())
        runCatching {
            notifyLive(ctx,
                VivoIsland.TAG,
                NOTIF_ID,
                liveNotification(ctx, slot, false, null, now, VivoIsland.OP_CREATE, timeoutMs = 3 * 60_000L),
            )
        }.onFailure { Log.w("ClassSession", "Preview failed", it) }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_ISLAND_SLOT).apply()
    }

    private fun liveNotification(
        ctx: Context,
        live: Schedule.Slot,
        must: Boolean,
        next: Schedule.Slot?,
        now: ZonedDateTime,
        islandOp: Int,
        timeoutMs: Long? = null,
    ): Notification {
        val c = live.course
        val place = if (hasValidRoom(c.room)) c.room else c.name
        val total = Duration.between(live.startInstant, live.endInstant).toMinutes().coerceAtLeast(1).toInt()
        val done = Duration.between(live.startInstant, now.toInstant()).toMinutes().coerceIn(0, total.toLong()).toInt()
        val left = (total - done).coerceAtLeast(0)
        val title = "正在上课 · $place"
        val time = clockRange(live.startInstant, live.endInstant, now.zone)
        val text = buildString {
            if (hasValidRoom(c.room)) append("${c.name} · ")
            append(time)
            if (next != null && next.startInstant.atZone(now.zone).toLocalDate() == now.toLocalDate()) {
                append("\n下一节 ${next.startInstant.atZone(now.zone).toLocalTime().hm()} · ${if (hasValidRoom(next.course.room)) next.course.room else next.course.name}")
            }
        }
        val color = if (must) Color.parseColor("#D92D3A") else Color.parseColor("#2556D8")
        val endMs = live.endInstant.toEpochMilli()
        val open = ClassReminders.openAppIntent(ctx, NOTIF_ID)
        val timeout = timeoutMs ?: (endMs - System.currentTimeMillis()).coerceAtLeast(1_000L)
        val island = LiveCapsule.extras(
            ctx,
            LiveCapsule.Spec(
                op = islandOp,
                title = title,
                courseName = c.name,
                place = place,
                timeRange = time,
                leftMinutes = left,
                progressPercent = done * 100 / total,
                must = must,
                accentColor = color,
                click = open,
                record = done,
            ),
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            // Android 16：进度样式 + 申请“实时动态”，状态栏胶囊显示剩余分钟
            val style = Notification.ProgressStyle()
                .setStyledByProgress(true)
                .setProgressSegments(listOf(Notification.ProgressStyle.Segment(total).setColor(color)))
                .setProgress(done)
            return Notification.Builder(ctx, ClassReminders.CHANNEL_LIVE)
                .setSmallIcon(R.drawable.kb_ic_notif_class)
                .setContentTitle(title)
                .setContentText(text.lineSequence().first())
                .setStyle(style)
                .setColor(color)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(true)
                .setWhen(endMs)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(open)
                .setTimeoutAfter(timeout)
                .addExtras(island)
                .apply {
                    // “实时动态”是 Android 16 QPR2（36.1）才有的接口，36.0 上调用会直接找不到方法
                    if (supportsPromoted()) {
                        setShortCriticalText("${left}分")
                        setRequestPromotedOngoing(true)
                    }
                }
                .build()
        }

        return NotificationCompat.Builder(ctx, ClassReminders.CHANNEL_LIVE)
            .setSmallIcon(R.drawable.kb_ic_notif_class)
            .setContentTitle(title)
            .setContentText(text.lineSequence().first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setProgress(total, done, false)
            .setColor(color)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(true)
            .setWhen(endMs)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .setTimeoutAfter(timeout)
            .addExtras(island)
            .build()
    }

    private fun supportsPromoted(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA &&
            Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.BAKLAVA_1

    private fun tick(ctx: Context, code: Int) = PendingIntent.getBroadcast(
        ctx,
        code,
        Intent(ctx, ClassSessionReceiver::class.java).setAction(ACTION_TICK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** 退出登录时：收起通知、撤销自己开的勿扰、停掉闹钟 */
    fun stop(ctx: Context) {
        cancelLive(ctx)
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (prefs.getBoolean(KEY_DND_SET, false) && nm?.isNotificationPolicyAccessGranted == true &&
            nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_PRIORITY
        ) {
            runCatching { nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL) }
        }
        prefs.edit().putBoolean(KEY_DND_SET, false).apply()
        ctx.getSystemService(AlarmManager::class.java)?.let { am ->
            am.cancel(tick(ctx, REQ_BOUNDARY))
            am.cancel(tick(ctx, REQ_PROGRESS))
        }
        NextClassTile.requestRefresh(ctx)
    }
}

class ClassSessionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ClassSession.sync(context.applicationContext)
    }
}
