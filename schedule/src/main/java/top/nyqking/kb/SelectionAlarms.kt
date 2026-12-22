package top.nyqking.kb

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import java.time.Instant

/** 只安排下一次开选。与课前提醒、签到服务和设备时区相互独立。 */
internal object SelectionAlarms {
    const val CHANNEL = "usst_selection_open"
    const val ACTION = "top.nyqking.kb.SELECTION_OPEN"
    const val EXTRA = "opening_ms"
    private const val ID = 4451

    fun allowed(ctx: Context): Boolean {
        val manager = ctx.getSystemService(NotificationManager::class.java) ?: return false
        return ClassReminders.hasNotificationPermission(ctx) && manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun exact(ctx: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        ctx.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true

    private fun alarm(ctx: Context) = Intent(ctx, SelectionReceiver::class.java).setAction(ACTION)

    fun schedule(ctx: Context, opening: Instant): Boolean = runCatching {
        val alarms = ctx.getSystemService(AlarmManager::class.java) ?: return false
        val manager = ctx.getSystemService(NotificationManager::class.java) ?: return false
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "自主选课提醒", NotificationManager.IMPORTANCE_HIGH))
        if (!allowed(ctx)) return false
        val ms = opening.toEpochMilli()
        val intent = PendingIntent.getBroadcast(
            ctx, ID, alarm(ctx).putExtra(EXTRA, ms), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        if (exact(ctx)) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, intent)
                return true
            } catch (_: SecurityException) {
                // 精确闹钟授权可能在检查和排程之间撤销，改用普通闹钟。
            }
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, intent)
        true
    }.getOrDefault(false)

    fun cancel(ctx: Context) {
        runCatching {
            val pi = PendingIntent.getBroadcast(ctx, ID, alarm(ctx), PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
            if (pi != null) {
                ctx.getSystemService(AlarmManager::class.java)?.cancel(pi)
                pi.cancel()
            }
        }
        runCatching { ctx.getSystemService(NotificationManager::class.java)?.cancel(CHANNEL, ID) }
    }

    @SuppressLint("MissingPermission")
    fun notifyOpening(ctx: Context) {
        if (!allowed(ctx)) return
        runCatching {
            val target = ScheduleNavigation.intent(ctx).setAction(ScheduleNavigation.SELECTION)
            val open = PendingIntent.getActivity(
                ctx, ID, target, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val message = Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.kb_ic_notif_class)
                .setContentTitle("已到自主选课开放时间")
                .setContentText("点此查看本地预排，实际可选课程以教务系统为准。")
                .setContentIntent(open)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .setTimeoutAfter(15 * 60_000L)
                .build()
            ctx.getSystemService(NotificationManager::class.java)?.notify(CHANNEL, ID, message)
        }
    }
}

class SelectionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != SelectionAlarms.ACTION || !intent.hasExtra(SelectionAlarms.EXTRA)) return
        SelectionStore.reconcile(context, firedAt = intent.getLongExtra(SelectionAlarms.EXTRA, 0))
    }
}
