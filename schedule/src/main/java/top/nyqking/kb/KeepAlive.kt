package top.nyqking.kb

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import java.time.LocalDateTime

/**
 * 后台保活：让小组件和上课提醒在 App 不在前台时也能准时更新。
 *
 * Android 本身不允许 App 永远在后台运行，国产系统还会额外冻结后台 App。这里做三层：
 * 1. 体检：看通知、精确闹钟、电池优化、后台限制这几项是否放行，并一键跳到对应的系统设置页；
 * 2. 兜底：每半小时一次的系统定时任务（JobScheduler），闹钟被吞掉时也能把小组件和提醒补上；
 * 3. 可选的“常驻通知”：开一个低打扰的前台服务，系统基本不会杀它，还能每分钟自检一次。
 */
object KeepAlive {
    private const val TAG = "KeepAlive"
    private const val PREFS = "keep_alive"
    private const val KEY_SERVICE = "service_enabled"
    private const val KEY_AUTOSTART_VISITED = "autostart_visited"
    const val JOB_ID = 4301
    private const val JOB_PERIOD_MS = 30 * 60_000L

    data class Status(
        val notifications: Boolean,
        /** Android 12 起要单独授权“闹钟和提醒”；更早的系统总是 true */
        val exactAlarms: Boolean,
        /** 已关闭电池优化（系统叫“不受限制”） */
        val batteryUnrestricted: Boolean,
        /** 用户在应用信息里手动限制了后台活动 */
        val backgroundRestricted: Boolean,
        /** 用户说已经去设置过自启动（系统查不到这一项，只能记下来） */
        val autostartVisited: Boolean,
        val serviceEnabled: Boolean,
        val widgetMissedTick: Boolean,
        val hasWidgets: Boolean,
    ) {
        /** 必要的几项都放行了 */
        val essentialsOk: Boolean get() = notifications && exactAlarms && batteryUnrestricted && !backgroundRestricted

        /** 0–4：体检卡片上的进度 */
        val score: Int get() = listOf(notifications, exactAlarms, batteryUnrestricted && !backgroundRestricted, autostartVisited || serviceEnabled).count { it }
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun status(ctx: Context): Status {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pm = ctx.getSystemService(PowerManager::class.java)
        val activity = ctx.getSystemService(ActivityManager::class.java)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        return Status(
            notifications = nm?.areNotificationsEnabled() ?: true,
            exactAlarms = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am?.canScheduleExactAlarms() == true,
            batteryUnrestricted = pm?.isIgnoringBatteryOptimizations(ctx.packageName) == true,
            backgroundRestricted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && activity?.isBackgroundRestricted == true,
            autostartVisited = prefs(ctx).getBoolean(KEY_AUTOSTART_VISITED, false),
            serviceEnabled = isServiceEnabled(ctx),
            widgetMissedTick = WidgetHealth.missedTick(ctx),
            hasWidgets = WidgetUpdater.hasAnyWidget(ctx),
        )
    }

    /** 系统给 App 分的活跃等级；越靠后越容易被推迟。只用于界面上的说明文字。 */
    fun standbyBucketLabel(ctx: Context): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        val bucket = ctx.getSystemService(UsageStatsManager::class.java)?.appStandbyBucket ?: return null
        return when (bucket) {
            UsageStatsManager.STANDBY_BUCKET_ACTIVE -> "活跃"
            UsageStatsManager.STANDBY_BUCKET_WORKING_SET -> "常用"
            UsageStatsManager.STANDBY_BUCKET_FREQUENT -> "较常用"
            UsageStatsManager.STANDBY_BUCKET_RARE -> "不常用"
            else -> "受限"
        }
    }

    // ---- 跳转到系统设置 ----

    fun openNotificationSettings(activity: Activity) {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName)
        if (!tryStart(activity, intent)) openAppDetails(activity)
    }

    fun openExactAlarmSettings(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + activity.packageName))
            if (tryStart(activity, intent)) return
        }
        openAppDetails(activity)
    }

    /** 弹系统自带的“允许在后台运行吗”确认框；个别系统没有这个框时退到电池优化列表 */
    @SuppressLint("BatteryLife")
    fun requestIgnoreBatteryOptimizations(activity: Activity) {
        val ask = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + activity.packageName))
        if (tryStart(activity, ask)) return
        if (tryStart(activity, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))) return
        openAppDetails(activity)
    }

    /**
     * 各家手机“自启动 / 后台启动管理”的页面。页面路径随系统版本变化，逐个尝试，
     * 都打不开就进应用信息页。打开过一次就记下来，体检里这一项算作已处理。
     */
    fun openAutostartSettings(activity: Activity): Boolean {
        prefs(activity).edit().putBoolean(KEY_AUTOSTART_VISITED, true).apply()
        for (component in autostartComponents()) {
            val intent = Intent().setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (tryStart(activity, intent)) return true
        }
        openAppDetails(activity)
        return false
    }

    fun openAppDetails(activity: Activity) {
        tryStart(activity, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + activity.packageName)))
    }

    private fun tryStart(activity: Activity, intent: Intent): Boolean = try {
        activity.startActivity(intent)
        true
    } catch (e: Exception) {
        false
    }

    internal fun brand(): String {
        val m = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()
        return when {
            "vivo" in m || "iqoo" in m -> "vivo"
            "xiaomi" in m || "redmi" in m || "poco" in m -> "xiaomi"
            "huawei" in m -> "huawei"
            "honor" in m -> "honor"
            "oppo" in m || "oneplus" in m || "realme" in m -> "oppo"
            "samsung" in m -> "samsung"
            "meizu" in m -> "meizu"
            else -> "other"
        }
    }

    /** 用在提示文字里的手机叫法 */
    fun brandName(): String = when (brand()) {
        "vivo" -> "vivo 手机"
        "xiaomi" -> "小米手机"
        "huawei" -> "华为手机"
        "honor" -> "荣耀手机"
        "oppo" -> "OPPO、一加手机"
        "samsung" -> "三星手机"
        "meizu" -> "魅族手机"
        else -> "这台手机"
    }

    /** 这台手机上“自启动”那一项的叫法，用在按钮文字上 */
    fun autostartLabel(): String = when (brand()) {
        "vivo" -> "后台高耗电与自启动"
        "xiaomi" -> "自启动"
        "huawei", "honor" -> "应用启动管理"
        "oppo" -> "自启动与后台行为"
        "samsung" -> "电池与后台使用"
        "meizu" -> "后台管理"
        else -> "后台运行"
    }

    private fun autostartComponents(): List<ComponentName> = when (brand()) {
        "vivo" -> listOf(
            ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
            ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
        )
        "xiaomi" -> listOf(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        )
        "huawei" -> listOf(
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
        )
        "honor" -> listOf(
            ComponentName("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
        )
        "oppo" -> listOf(
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
            ComponentName("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
        )
        "samsung" -> listOf(
            ComponentName("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"),
        )
        "meizu" -> listOf(
            ComponentName("com.meizu.safe", "com.meizu.safe.permission.SmartBGActivity"),
        )
        else -> emptyList()
    }

    /** 这台手机上还需要用户手动改的地方，按系统叫法写，方便在设置里搜索 */
    fun manualSteps(): String = when (brand()) {
        "vivo" -> "在“设置”里搜索“后台耗电管理”，把上理助手改成“允许后台高耗电”；再搜索“自启动”，打开上理助手。"
        "xiaomi" -> "在上理助手的应用信息里，把“省电策略”改成“无限制”，并打开“自启动”。"
        "huawei", "honor" -> "在“设置”里搜索“应用启动管理”，找到上理助手，关掉“自动管理”，打开“允许自启动”和“允许后台活动”。"
        "oppo" -> "在上理助手的应用信息里进“耗电管理”，打开“允许后台行为”和“允许自启动”。"
        "samsung" -> "在上理助手的应用信息里进“电池”，选“不受限制”；并确认它不在“深度睡眠应用”列表里。"
        "meizu" -> "在“手机管家”的后台管理里，把上理助手设为“允许后台运行”。"
        else -> "在上理助手的应用信息里进“电池”，选“不受限制”。"
    }

    // ---- 常驻通知（前台服务） ----

    fun isServiceEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_SERVICE, false)

    @Volatile
    private var attendanceOwner: Long? = null

    internal fun separateServiceNeeded(ctx: Context) = isServiceEnabled(ctx) && attendanceOwner == null

    fun setServiceEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_SERVICE, on).apply()
        if (on && attendanceOwner == null) KeepAliveService.start(ctx) else KeepAliveService.stop(ctx)
        reconcileWatchdog(ctx)
    }

    /** 防漏签已有前台通知时，将“下一节课”合并到那里。原设置保留，关闭监控后才恢复独立通知。 */
    @Synchronized
    fun monitorStarted(ctx: Context, generation: Long) {
        attendanceOwner = generation
        if (isServiceEnabled(ctx)) KeepAliveService.stop(ctx)
    }

    @Synchronized
    fun monitorStopped(ctx: Context, generation: Long) {
        if (attendanceOwner != generation) return
        attendanceOwner = null
        if (isServiceEnabled(ctx) && ScheduleStore.load(ctx) != null) KeepAliveService.start(ctx)
    }

    fun monitorSummary(ctx: Context): String? {
        if (!isServiceEnabled(ctx)) return null
        val (title, text) = KeepAliveService.summary(ctx)
        return "$title · $text"
    }

    // ---- 兜底定时任务 ----

    internal fun reconcileWatchdog(ctx: Context, widgets: Boolean = WidgetUpdater.hasAnyWidget(ctx)) {
        val settings = ClassReminders.readSettings(ctx)
        val notifications = ClassReminders.hasNotificationPermission(ctx)
        val needed = widgets || isServiceEnabled(ctx) || settings.autoDnd ||
            (notifications && (settings.enabled || settings.liveEnabled))
        if (!needed || ScheduleStore.load(ctx) == null) {
            val scheduler = ctx.getSystemService(JobScheduler::class.java)
            if (scheduler?.getPendingJob(JOB_ID) != null) scheduler.cancel(JOB_ID)
            return
        }
        ensureWatchdog(ctx)
    }

    private fun ensureWatchdog(ctx: Context) {
        val js = ctx.getSystemService(JobScheduler::class.java) ?: return
        if (js.getPendingJob(JOB_ID) != null) return
        val job = JobInfo.Builder(JOB_ID, ComponentName(ctx, KeepAliveJob::class.java))
            .setPeriodic(JOB_PERIOD_MS)
            .setPersisted(true)
            .build()
        runCatching { js.schedule(job) }.onFailure { Log.w(TAG, "schedule watchdog failed", it) }
    }

    /** 资料、时区或系统授权发生变化时，只走一条刷新路径。组件更新会同时维护兜底任务和常驻通知。 */
    fun onAppStart(ctx: Context) {
        if (ScheduleStore.load(ctx) == null) {
            ctx.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
            return
        }
        resyncAll(ctx)
    }

    internal fun stopForLogout(ctx: Context) {
        setServiceEnabled(ctx, false)
        ctx.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
    }

    /** 重新约一遍所有闹钟、刷新小组件和上课通知；兜底任务和常驻服务自检时用 */
    internal fun resyncAll(ctx: Context) {
        runCatching { WidgetUpdater.updateAll(ctx) }.onFailure { Log.w(TAG, "widget refresh failed", it) }
        runCatching { ClassReminders.reschedule(ctx) }.onFailure { Log.w(TAG, "reschedule failed", it) }
        runCatching { ClassSession.sync(ctx) }.onFailure { Log.w(TAG, "session sync failed", it) }
    }
}

/** 每半小时由系统唤醒一次：闹钟被系统吞掉时，把小组件和上课提醒补回来 */
class KeepAliveJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread {
            KeepAlive.resyncAll(applicationContext)
            jobFinished(params, false)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true
}

/**
 * 可选的常驻通知。通知栏里只有一行最低优先级、不响不震的“下一节课”，
 * 换来的是系统几乎不会杀掉 App；顺便每分钟看一眼小组件有没有错过刷新，错过了立刻补。
 */
class KeepAliveService : Service() {
    private var lastText: String? = null
    private var lastMinute = -1L

    private val tick = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            onMinute()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(tick, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(tick, filter)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        starting = false
        // 先进前台再判断，否则系统会认为没按约定进前台而让 App 崩溃
        val ok = runCatching {
            val n = build(this)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, n)
            }
        }.onFailure { Log.w("KeepAlive", "startForeground failed", it) }.isSuccess
        if (!ok || !KeepAlive.separateServiceNeeded(this)) {
            running = false
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }
        running = true
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        runCatching { unregisterReceiver(tick) }
        super.onDestroy()
    }

    private fun onMinute() {
        if (!KeepAlive.separateServiceNeeded(this)) return
        val minute = System.currentTimeMillis() / 60_000L
        if (minute == lastMinute) return
        lastMinute = minute
        val ctx = applicationContext
        Thread {
            // 小组件约好的刷新过了 3 分钟还没到，说明闹钟被系统吞了，就地补上
            if (WidgetHealth.missedTick(ctx)) KeepAlive.resyncAll(ctx)
            val n = build(ctx)
            val text = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() + "|" +
                n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            if (text != lastText && running && KeepAlive.separateServiceNeeded(ctx)) {
                lastText = text
                runCatching { ctx.getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, n) }
            }
        }.start()
    }

    private fun stopForegroundCompat() = stopForeground(STOP_FOREGROUND_REMOVE)

    companion object {
        const val NOTIF_ID = 4300
        const val CHANNEL = "keep_alive"

        @Volatile
        private var running = false

        @Volatile private var starting = false

        @Synchronized
        fun start(ctx: Context) {
            if (starting || running || !KeepAlive.separateServiceNeeded(ctx)) return
            starting = true
            runCatching { ctx.startForegroundService(Intent(ctx, KeepAliveService::class.java)) }
                .onFailure {
                    starting = false
                    Log.i("KeepAlive", "cannot start keep-alive service now: ${it.message}")
                }
        }

        fun stop(ctx: Context) {
            starting = false
            running = false
            runCatching { ctx.stopService(Intent(ctx, KeepAliveService::class.java)) }
        }

        /** 课表或小组件刷新后，顺手更新常驻通知里的“下一节” */
        fun refresh(ctx: Context) {
            if (!KeepAlive.separateServiceNeeded(ctx)) return
            if (!running) return start(ctx)
            runCatching { ctx.getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, build(ctx)) }
        }

        private fun ensureChannel(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL) != null) return
            val ch = NotificationChannel(CHANNEL, "后台守护（常驻通知）", NotificationManager.IMPORTANCE_MIN).apply {
                description = "让小组件和上课提醒在后台也能准时更新。不响铃、不震动，可以在 App 里随时关掉。"
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            }
            nm.createNotificationChannel(ch)
        }

        internal fun summary(ctx: Context): Pair<String, String> {
            val now = LocalDateTime.now(SCHOOL_ZONE).withSecond(0).withNano(0)
            val cd = WidgetModels.countdown(runCatching { ScheduleStore.load(ctx) }.getOrNull(), now, java.time.ZoneId.systemDefault())
            return when (cd.kind) {
                WidgetModels.Countdown.Kind.LIVE -> "正在上课 · ${cd.staticText}" to "${cd.title} · ${cd.subtitle}"
                WidgetModels.Countdown.Kind.NEXT -> "下一节 · ${cd.staticText}" to "${cd.title} · ${cd.subtitle}"
                WidgetModels.Countdown.Kind.NONE -> cd.title to "正在维护小组件与上课提醒"
            }
        }

        internal fun build(ctx: Context): Notification {
            ensureChannel(ctx)
            val (title, text) = summary(ctx)
            val open = PendingIntent.getActivity(
                ctx, 30,
                ScheduleNavigation.intent(ctx),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            return Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.kb_ic_notif_class)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .build()
        }
    }
}
