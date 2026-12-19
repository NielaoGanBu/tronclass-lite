package top.nyqking.kb

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import top.nyqking.kb.ui.clockRange
import top.nyqking.kb.ui.hasValidRoom
import top.nyqking.kb.ui.hm
import top.nyqking.kb.ui.md
import top.nyqking.kb.ui.relativeDayLabel
import top.nyqking.kb.ui.sectionsText

/**
 * 课前通知提醒引擎：
 * - 普通课程：高优先级横幅 + App 自己驱动的两下短震（不依赖系统“通知振动”开关）。
 * - 「不得翘课」：闹钟级强提醒。前台服务循环响铃 + 持续强震最长 1 分钟，锁屏时直接全屏弹出，
 *   可“我出发了”或“5 分钟后再提醒”；另可提前 30 分钟先拉响一次预提醒。
 * 零常驻后台，AlarmManager 每次只预约最近的一条，触发后再续约下一条。
 */
object ClassReminders {
    private const val PREFS = "class_reminders"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_LEAD_MIN = "lead_minutes"
    private const val KEY_MUST_STRONG = "must_strong"
    private const val KEY_MUST_EARLY = "must_extra_early"
    private const val KEY_MUST_RING = "must_ring"
    private const val KEY_LIVE = "live_progress"
    private const val KEY_AUTO_DND = "auto_dnd"
    private const val KEY_LAST_FIRED = "last_fired_key"

    // 1.6 的两个渠道把震动交给系统，很多手机上“通知振动”默认关掉或被省电策略吞掉，等于没震。
    // 1.8 起震动和响铃由 App 自己驱动，旧渠道删除，换新渠道（渠道一旦建好就改不了声音和震动）。
    private val LEGACY_CHANNELS = listOf("class_reminder", "must_attend_reminder")
    const val CHANNEL_NORMAL = "class_reminder_v2"
    const val CHANNEL_MUST = "must_alarm_v2"
    const val CHANNEL_LIVE = "live_class"

    private const val ACTION_FIRE = "top.nyqking.kb.ACTION_CLASS_REMINDER"
    private const val REQ_ALARM = 1001
    private const val REQ_SNOOZE = 1002

    const val SNOOZE_MINUTES = 5L

    data class Settings(
        val enabled: Boolean = false,
        val leadMinutes: Int = 15,
        val mustStrongEnabled: Boolean = true,
        val mustExtraEarly: Boolean = true,
        /** 不得翘课强提醒是否响铃（关掉只震动）；正在上别的课时总是只震动 */
        val mustRing: Boolean = true,
        /** 上课期间在通知栏 / 状态栏显示实时进度 */
        val liveEnabled: Boolean = true,
        /** 上课自动开勿扰，下课恢复 */
        val autoDnd: Boolean = false,
    )

    const val KIND_CLASS = "class"
    const val KIND_EXAM = "exam"
    const val KIND_TASK = "task"
    const val KIND_EVENT = "event"

    data class ScheduledEvent(
        val fireAt: LocalDateTime,
        val slot: Schedule.Slot,
        val leadMinutes: Int,
        val isMust: Boolean,
        val mustReason: String,
        val isEarlyWarning: Boolean,
        val kind: String = KIND_CLASS,
        /** 考试 / 日程 / 作业用：替代“第 x–y 节”的那一行，以及唯一键 */
        val detail: String? = null,
        val id: String? = null,
        val actualFireAt: Instant? = null,
    ) {
        private fun timeZone(deviceZone: ZoneId): ZoneId =
            if (kind == KIND_CLASS || kind == KIND_EXAM) SCHOOL_ZONE else deviceZone

        fun fireInstant(deviceZone: ZoneId): Instant = actualFireAt ?: fireAt.atZone(timeZone(deviceZone)).toInstant()

        fun startInstant(deviceZone: ZoneId): Instant = slot.startAt.atZone(timeZone(deviceZone)).toInstant()

        fun endInstant(deviceZone: ZoneId): Instant = slot.endAt.atZone(timeZone(deviceZone)).toInstant()

        val key: String get() = if (id != null) {
            "$kind|$id|${slot.date}|${if (isEarlyWarning) "early" else "main"}|$leadMinutes"
        } else {
            "${Schedule.occurrenceKey(slot.course, slot.week)}|${slot.date}|${if (isEarlyWarning) "early" else "main"}|$leadMinutes"
        }
    }

    /** 一条要弹出的提醒，随 Intent 在闹钟、前台服务、全屏页之间传递 */
    data class Alert(
        val key: String,
        val course: String,
        val room: String,
        val time: String,
        val sections: String,
        val isMust: Boolean,
        val reason: String,
        val lead: Int,
        val early: Boolean,
        /** 上课时刻（epoch ms），全屏页据此实时倒计时 */
        val startAt: Long,
        val kind: String = KIND_CLASS,
    ) {
        val place: String get() = if (hasValidRoom(room)) room else course

        fun into(intent: Intent): Intent = intent
            .putExtra(EXTRA_KEY, key)
            .putExtra(EXTRA_COURSE, course)
            .putExtra(EXTRA_ROOM, room)
            .putExtra(EXTRA_TIME, time)
            .putExtra(EXTRA_SECTIONS, sections)
            .putExtra(EXTRA_IS_MUST, isMust)
            .putExtra(EXTRA_MUST_REASON, reason)
            .putExtra(EXTRA_LEAD, lead)
            .putExtra(EXTRA_EARLY, early)
            .putExtra(EXTRA_START_AT, startAt)
            .putExtra(EXTRA_KIND, kind)

        companion object {
            private const val EXTRA_KEY = "r_key"
            private const val EXTRA_COURSE = "r_course"
            private const val EXTRA_ROOM = "r_room"
            private const val EXTRA_TIME = "r_time"
            private const val EXTRA_SECTIONS = "r_sections"
            private const val EXTRA_IS_MUST = "r_is_must"
            private const val EXTRA_MUST_REASON = "r_must_reason"
            private const val EXTRA_LEAD = "r_lead"
            private const val EXTRA_EARLY = "r_early"
            private const val EXTRA_START_AT = "r_start_at"
            private const val EXTRA_KIND = "r_kind"

            fun from(intent: Intent?): Alert? {
                intent ?: return null
                val course = intent.getStringExtra(EXTRA_COURSE).orEmpty()
                if (course.isEmpty()) return null
                return Alert(
                    key = intent.getStringExtra(EXTRA_KEY).orEmpty(),
                    course = course,
                    room = intent.getStringExtra(EXTRA_ROOM).orEmpty(),
                    time = intent.getStringExtra(EXTRA_TIME).orEmpty(),
                    sections = intent.getStringExtra(EXTRA_SECTIONS).orEmpty(),
                    isMust = intent.getBooleanExtra(EXTRA_IS_MUST, false),
                    reason = intent.getStringExtra(EXTRA_MUST_REASON).orEmpty(),
                    lead = intent.getIntExtra(EXTRA_LEAD, 15),
                    early = intent.getBooleanExtra(EXTRA_EARLY, false),
                    startAt = intent.getLongExtra(EXTRA_START_AT, 0L),
                    kind = intent.getStringExtra(EXTRA_KIND) ?: KIND_CLASS,
                )
            }

            fun of(ev: ScheduledEvent, deviceZone: ZoneId) = Alert(
                key = ev.key,
                course = ev.slot.course.name,
                room = ev.slot.course.room,
                time = clockRange(ev.startInstant(deviceZone), ev.endInstant(deviceZone), deviceZone),
                sections = ev.detail ?: ev.slot.course.sectionsText(),
                isMust = ev.isMust,
                reason = ev.mustReason,
                lead = ev.leadMinutes,
                early = ev.isEarlyWarning,
                startAt = ev.startInstant(deviceZone).toEpochMilli(),
                kind = ev.kind,
            )
        }
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun readSettings(ctx: Context): Settings {
        val p = prefs(ctx)
        return Settings(
            enabled = p.getBoolean(KEY_ENABLED, false),
            leadMinutes = p.getInt(KEY_LEAD_MIN, 15).coerceIn(5, 60),
            mustStrongEnabled = p.getBoolean(KEY_MUST_STRONG, true),
            mustExtraEarly = p.getBoolean(KEY_MUST_EARLY, true),
            mustRing = p.getBoolean(KEY_MUST_RING, true),
            liveEnabled = p.getBoolean(KEY_LIVE, true),
            autoDnd = p.getBoolean(KEY_AUTO_DND, false),
        )
    }

    fun saveSettings(ctx: Context, settings: Settings) {
        prefs(ctx).edit()
            .putBoolean(KEY_ENABLED, settings.enabled)
            .putInt(KEY_LEAD_MIN, settings.leadMinutes)
            .putBoolean(KEY_MUST_STRONG, settings.mustStrongEnabled)
            .putBoolean(KEY_MUST_EARLY, settings.mustExtraEarly)
            .putBoolean(KEY_MUST_RING, settings.mustRing)
            .putBoolean(KEY_LIVE, settings.liveEnabled)
            .putBoolean(KEY_AUTO_DND, settings.autoDnd)
            .apply()
        ensureChannels(ctx)
        KeepAlive.reconcileWatchdog(ctx)
        reschedule(ctx)
        ClassSession.sync(ctx)
    }

    fun hasNotificationPermission(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    /** Android 14 起全屏弹出需要用户单独允许；没允许时只会是横幅 + 响铃震动 */
    fun canFullScreen(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return true
        return ctx.getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() ?: false
    }

    fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        LEGACY_CHANNELS.forEach { runCatching { nm.deleteNotificationChannel(it) } }

        val normal = NotificationChannel(CHANNEL_NORMAL, "上课前提醒", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "课前按时弹出教室、课名与节次（震动由 App 自己控制）"
            enableVibration(false)
            enableLights(true)
            lightColor = Color.parseColor("#2556D8")
        }
        val must = NotificationChannel(CHANNEL_MUST, "「不得翘课」闹钟级强提醒", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "标记为不得翘课的课程：全屏弹出、循环响铃与持续强震（铃声和震动由 App 自己控制）"
            enableVibration(false)
            setSound(null, null)
            enableLights(true)
            lightColor = Color.parseColor("#D92D3A")
            lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
            setBypassDnd(true)
        }
        val live = NotificationChannel(CHANNEL_LIVE, "上课实时进度", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "上课期间常驻：教室、剩余时间与进度条"
            enableVibration(false)
            setSound(null, null)
            setShowBadge(false)
            lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannels(listOf(normal, must, live))
    }

    private fun findNextEvent(ctx: Context, now: Instant, deviceZone: ZoneId): ScheduledEvent? {
        val settings = readSettings(ctx)
        if (!settings.enabled) return null
        val schedule = ScheduleStore.load(ctx) ?: return null
        return findNextEvent(schedule, settings, now, Agenda.load(ctx), deviceZone)
    }

    internal fun nextBatch(schedule: Schedule, settings: Settings, now: LocalDateTime, agenda: List<AgendaItem>) =
        nextBatch(schedule, settings, now.toInstant(SCHOOL_ZONE), agenda, SCHOOL_ZONE)

    internal fun nextBatch(
        schedule: Schedule, settings: Settings, now: Instant, agenda: List<AgendaItem>, deviceZone: ZoneId,
    ): List<ScheduledEvent> {
        val schoolNow = now.schoolTime()
        val candidates = classEvents(schedule, settings, schoolNow) + examEvents(schedule, schoolNow) +
            agendaEvents(agenda, now, deviceZone)
        val first = candidates.minOfOrNull { it.fireInstant(deviceZone) } ?: return emptyList()
        return candidates.filter { it.fireInstant(deviceZone) == first }.sortedByDescending { it.isMust }
    }

    internal fun findNextEvent(
        schedule: Schedule, settings: Settings, now: Instant, agenda: List<AgendaItem>, deviceZone: ZoneId,
    ): ScheduledEvent? = nextBatch(schedule, settings, now, agenda, deviceZone).firstOrNull()

    internal fun findNextEvent(schedule: Schedule, settings: Settings, now: LocalDateTime, agenda: List<AgendaItem>): ScheduledEvent? =
        nextBatch(schedule, settings, now, agenda).firstOrNull()

    private fun syntheticSlot(name: String, place: String, start: LocalDateTime, end: LocalDateTime) = Schedule.Slot(
        Schedule.Course(name, place, "", start.dayOfWeek.value, 0, 0, emptySet()),
        start.toLocalDate(),
        0,
        start.toLocalTime(),
        end.toLocalTime(),
        endDate = end.toLocalDate(),
    )

    /** 考试：前一晚 21:00 提醒一次，开考前 60 分钟闹钟级强提醒 */
    internal fun examEvents(schedule: Schedule, now: LocalDateTime): List<ScheduledEvent> = schedule.exams.flatMap { e ->
        val start = e.startAt ?: return@flatMap emptyList()
        val end = e.endAt ?: start
        val slot = syntheticSlot(e.name, e.room, start, end)
        val detail = listOfNotNull(e.seat.takeIf { it.isNotBlank() }?.let { "座位 $it" }, e.campus.takeIf { it.isNotBlank() }).joinToString(" · ")
        val id = "${e.name}|$start"
        listOf(
            ScheduledEvent(start.toLocalDate().minusDays(1).atTime(21, 0), slot, 0, false, "", true, KIND_EXAM, detail, id),
            ScheduledEvent(start.minusMinutes(60), slot, 60, true, e.title, false, KIND_EXAM, detail, id),
        ).filter { it.fireAt.isAfter(now) }
    }

    /** 不逐日扫描：直接定位到第一次尚未过提醒时间的周日程，截止日仍由 occursOn 判断。 */
    private fun nextEventStart(item: AgendaItem, now: Instant, zone: ZoneId): LocalDateTime? {
        if (!item.weekly) return item.dueAt
        val cutoff = now.plusSeconds(item.remind * 60L)
        val first = maxOf(item.date, cutoff.atZone(zone).toLocalDate())
            .with(TemporalAdjusters.nextOrSame(item.date.dayOfWeek))
            .atTime(item.start)
        val next = if (first.atZone(zone).toInstant().isAfter(cutoff)) first else first.plusWeeks(1)
        return next.takeIf { item.occursOn(it.toLocalDate()) }
    }

    /** 日程：开始前 remind 分钟；作业：截止前 remind 分钟 */
    internal fun agendaEvents(items: List<AgendaItem>, now: LocalDateTime) =
        agendaEvents(items, now.toInstant(SCHOOL_ZONE), SCHOOL_ZONE)

    internal fun agendaEvents(items: List<AgendaItem>, now: Instant, zone: ZoneId): List<ScheduledEvent> = items.mapNotNull { item ->
        if (item.remind < 0 || (item.kind == AgendaItem.Kind.TASK && item.done)) return@mapNotNull null
        val start = when (item.kind) {
            AgendaItem.Kind.TASK -> item.dueAt
            AgendaItem.Kind.EVENT -> nextEventStart(item, now, zone) ?: return@mapNotNull null
        }
        val fire = start.atZone(zone).toInstant().minusSeconds(item.remind * 60L)
        if (!fire.isAfter(now)) return@mapNotNull null
        val end = if (item.kind == AgendaItem.Kind.EVENT) start.toLocalDate().atTime(item.end ?: item.start) else start
        val detail = when (item.kind) {
            AgendaItem.Kind.TASK -> listOf(item.course, "截止 ${start.toLocalDate().monthValue}月${start.dayOfMonth}日 ${start.toLocalTime().hm()}")
            AgendaItem.Kind.EVENT -> listOf(item.course)
        }.filter { it.isNotBlank() }.joinToString(" · ")
        ScheduledEvent(
            LocalDateTime.ofInstant(fire, zone),
            syntheticSlot(item.title, item.place, start, end),
            item.remind,
            false,
            item.note,
            false,
            if (item.kind == AgendaItem.Kind.TASK) KIND_TASK else KIND_EVENT,
            detail,
            item.id,
            actualFireAt = fire,
        )
    }

    internal fun findNextEvent(schedule: Schedule, settings: Settings, now: LocalDateTime): ScheduledEvent? {
        return classEvents(schedule, settings, now).minByOrNull { it.fireAt }
    }

    private fun classEvents(schedule: Schedule, settings: Settings, now: LocalDateTime): List<ScheduledEvent> {
        // 正式提醒一定不早于额外预提醒；正式提醒已过的课，两种都无需再排。
        val firstDay = schedule.nextAfter(now.plusMinutes(settings.leadMinutes.toLong()))?.date ?: return emptyList()
        val events = mutableListOf<ScheduledEvent>()
        // 次日凌晨的 30 分钟预提醒可能早于或恰好撞上当天深夜的正式提醒。
        for (d in listOf(firstDay, firstDay.plusDays(1))) {
            for (slot in schedule.slotsOn(d)) {
                val mustReason = schedule.mustReason(slot)
                val isMust = mustReason != null
                val candidates = mutableListOf<ScheduledEvent>()

                val mainFire = slot.startAt.minusMinutes(settings.leadMinutes.toLong())
                if (mainFire.isAfter(now)) {
                    candidates += ScheduledEvent(mainFire, slot, settings.leadMinutes, isMust, mustReason.orEmpty(), false)
                }

                // 不得翘课专属防睡过头预提醒（提前时间小于 25 分钟时，提前 30 分钟先拉响一次）
                if (isMust && settings.mustStrongEnabled && settings.mustExtraEarly && settings.leadMinutes < 25) {
                    val earlyFire = slot.startAt.minusMinutes(30L)
                    if (earlyFire.isAfter(now)) {
                        candidates += ScheduledEvent(earlyFire, slot, 30, true, mustReason.orEmpty(), true)
                    }
                }

                events += candidates
            }
        }
        return events
    }

    fun nextSummary(ctx: Context, now: Instant = Instant.now()): String? {
        val deviceZone = ZoneId.systemDefault()
        val ev = findNextEvent(ctx, now, deviceZone) ?: return null
        val deviceNow = LocalDateTime.ofInstant(now, deviceZone)
        val deviceFireAt = LocalDateTime.ofInstant(ev.fireInstant(deviceZone), deviceZone)
        val dayStr = relativeDayLabel(deviceNow.toLocalDate(), deviceFireAt.toLocalDate())
        val clock = deviceFireAt.toLocalTime().hm()
        val time = if (ev.fireAt == deviceFireAt) clock
            else "$clock（东八区 ${ev.fireAt.toLocalDate().md()} ${ev.fireAt.toLocalTime().hm()}）"
        val roomOrName = if (hasValidRoom(ev.slot.course.room)) ev.slot.course.room else ev.slot.course.name
        val tag = when {
            ev.kind == KIND_EXAM -> if (ev.isEarlyWarning) " · 考试预提醒" else " · 考试强提醒"
            ev.kind == KIND_TASK -> " · 作业截止"
            ev.kind == KIND_EVENT -> " · 日程"
            ev.isEarlyWarning -> " · 不得翘课 30 分预提醒"
            ev.isMust -> " · 不得翘课强提醒"
            else -> ""
        }
        return "下次提醒：$dayStr $time · $roomOrName$tag"
    }

    fun reschedule(ctx: Context) {
        val settings = readSettings(ctx)
        if (!settings.enabled || !hasNotificationPermission(ctx)) {
            cancel(ctx, includeSnooze = true)
            return
        }
        ensureChannels(ctx)
        val deviceZone = ZoneId.systemDefault()
        val batch = ScheduleStore.load(ctx)?.let {
            nextBatch(it, settings, Instant.now(), Agenda.load(ctx), deviceZone)
        }.orEmpty()
        val ev = batch.firstOrNull()
        if (ev == null) {
            cancel(ctx)
            return
        }
        val intent = Alert.of(ev, deviceZone).into(Intent(ctx, ReminderReceiver::class.java).setAction(ACTION_FIRE))
        batch.drop(1).forEachIndexed { i, other ->
            intent.putExtra("also_$i", Alert.of(other, deviceZone).into(Intent()).extras)
        }
        val pi = PendingIntent.getBroadcast(ctx, REQ_ALARM, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        setAlarm(ctx, ev.fireInstant(deviceZone).toEpochMilli(), pi)
    }

    private fun setAlarm(ctx: Context, triggerMs: Long, pi: PendingIntent) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        if (exact) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
        } else {
            am.setWindow(AlarmManager.RTC_WAKEUP, triggerMs, 60_000L, pi)
        }
    }

    fun cancel(ctx: Context, includeSnooze: Boolean = false) {
        if (includeSnooze) cancelRequest(ctx, REQ_SNOOZE)
        cancelRequest(ctx, REQ_ALARM)
    }

    private fun cancelRequest(ctx: Context, request: Int) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(ctx, ReminderReceiver::class.java).setAction(ACTION_FIRE)
        val pi = PendingIntent.getBroadcast(ctx, request, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE)
        if (pi != null) {
            am.cancel(pi)
            pi.cancel()
        }
    }

    /** “5 分钟后再提醒”：单独一条闹钟，不占用常规提醒的位置 */
    fun snooze(ctx: Context, alert: Alert) {
        val again = alert.copy(key = "${alert.key}|snooze|${System.currentTimeMillis()}")
        val intent = again.into(Intent(ctx, ReminderReceiver::class.java).setAction(ACTION_FIRE))
        val pi = PendingIntent.getBroadcast(ctx, REQ_SNOOZE, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        setAlarm(ctx, System.currentTimeMillis() + SNOOZE_MINUTES * 60_000L, pi)
    }

    /** 在提醒设置里一键测试普通通知或「不得翘课」强提醒效果（走和真实提醒完全一样的流程） */
    fun sendTestNotification(ctx: Context, isMust: Boolean) {
        if (!hasNotificationPermission(ctx)) return
        ensureChannels(ctx)
        val settings = readSettings(ctx)
        val startAt = System.currentTimeMillis() + settings.leadMinutes * 60_000L
        val alert = if (isMust) {
            Alert(
                key = "test|must|${System.currentTimeMillis()}",
                course = "毛泽东思想和中国特色社会主义理论体系概论",
                room = "综合楼D区101",
                time = "18:00–20:10",
                sections = "第 11–13 节",
                isMust = true,
                reason = "每节雷达点名 · 考勤占20%",
                lead = settings.leadMinutes,
                early = false,
                startAt = startAt,
            )
        } else {
            Alert(
                key = "test|normal|${System.currentTimeMillis()}",
                course = "大学物理A(2)",
                room = "三教406",
                time = "13:00–14:25",
                sections = "第 6–7 节",
                isMust = false,
                reason = "",
                lead = settings.leadMinutes,
                early = false,
                startAt = startAt,
            )
        }
        deliver(ctx, alert, settings, test = true)
    }

    internal fun handleFired(ctx: Context, intent: Intent) {
        val settings = readSettings(ctx)
        val alert = Alert.from(intent)
        if (alert != null && settings.enabled && hasNotificationPermission(ctx)) {
            val lastKey = prefs(ctx).getString(KEY_LAST_FIRED, null)
            if (alert.key.isNotEmpty() && alert.key != lastKey) {
                prefs(ctx).edit().putString(KEY_LAST_FIRED, alert.key).apply()
                ensureChannels(ctx)
                // 强提醒服务只有一个全屏位置，其余同刻事件分别保留通知。
                var index = 0
                while (true) {
                    val extras = intent.getBundleExtra("also_${index++}") ?: break
                    val other = Alert.from(Intent().putExtras(extras)) ?: continue
                    postNotification(ctx, other, strong = other.isMust && settings.mustStrongEnabled)
                }
                deliver(ctx, alert, settings, test = false)
            }
        }
        // 立刻预约下一节课的提醒
        reschedule(ctx)
    }

    private fun deliver(ctx: Context, alert: Alert, settings: Settings, test: Boolean) {
        if (alert.isMust && settings.mustStrongEnabled) {
            // 正在上别的课时（课前提醒常常落在上一节课里）只震不响，免得在课堂上炸铃
            val inOtherClass = !test && ScheduleStore.load(ctx)?.liveAt(LocalDateTime.now(SCHOOL_ZONE))?.course?.name.let {
                it != null && it != alert.course
            }
            val ring = settings.mustRing && !inOtherClass
            if (MustAlarmService.start(ctx, alert, ring)) return
            // 前台服务被系统拒绝时退回：横幅 + App 直接驱动的强震
            postNotification(ctx, alert, strong = true)
            Buzz.must(ctx, repeat = false)
            return
        }
        postNotification(ctx, alert, strong = false)
        Buzz.normal(ctx)
    }

    // 畅课通知为 410、411，课表闹钟和服务使用 4100–4300。普通提醒另用 tag 与 ID 区间。
    internal const val NOTIFICATION_TAG = "schedule.reminder"
    private fun notifId(alert: Alert) = (alert.key.hashCode() and 0x7FFF) + 10_000

    internal fun clearForLogout(ctx: Context) {
        prefs(ctx).edit().clear().apply()
        cancel(ctx, includeSnooze = true)
        val manager = ctx.getSystemService(NotificationManager::class.java) ?: return
        manager.activeNotifications.filter { it.tag == NOTIFICATION_TAG }.forEach { manager.cancel(it.tag, it.id) }
    }

    /** 提前量写成人话：90 → “1 小时 30 分钟”，1440 → “1 天” */
    fun leadText(minutes: Int): String = when {
        minutes >= 1440 && minutes % 1440 == 0 -> "${minutes / 1440} 天"
        minutes >= 60 && minutes % 60 == 0 -> "${minutes / 60} 小时"
        minutes > 60 -> "${minutes / 60} 小时 ${minutes % 60} 分钟"
        else -> "$minutes 分钟"
    }

    internal fun title(alert: Alert, strong: Boolean): String = when {
        alert.kind == KIND_EXAM && alert.early -> "考试提醒 · ${alert.time.substringBefore("–")} · ${alert.place}"
        alert.kind == KIND_EXAM -> "📝 考试 · ${alert.lead} 分钟后开考 · ${alert.place}"
        alert.kind == KIND_TASK -> "📌 作业截止 · 还有 ${leadText(alert.lead)} · ${alert.course}"
        alert.kind == KIND_EVENT -> "${leadText(alert.lead)}后 · ${alert.course}"
        strong && alert.early -> "⚠ 不得翘课预提醒 · 30 分钟后 · ${alert.place}"
        strong -> "⚠ 不得翘课 · ${alert.lead} 分钟后上课 · ${alert.place}"
        alert.isMust -> "不得翘课 · ${alert.lead} 分钟后 · ${alert.place}"
        else -> "${alert.lead} 分钟后上课 · ${alert.place}"
    }

    internal fun body(alert: Alert): String = if (alert.kind != KIND_CLASS) {
        buildString {
            if (alert.kind == KIND_EXAM) append("${alert.course} · ")
            append(alert.time)
            if (alert.kind != KIND_EXAM && alert.room.isNotBlank()) append(" · ${alert.room}")
            if (alert.sections.isNotBlank()) append(" · ${alert.sections}")
            if (alert.reason.isNotBlank()) append("\n${alert.reason}")
        }
    } else buildString {
        val validRoom = hasValidRoom(alert.room)
        if (validRoom) append("${alert.course} · ")
        append(alert.time)
        if (alert.sections.isNotBlank()) append(" · ${alert.sections}")
        if (!validRoom) append(" · ${alert.room.ifBlank { "未排地点" }}")
        if (alert.isMust) {
            append("\n")
            append(if (alert.reason.isNotBlank()) "不得翘课理由：${alert.reason}" else "已标记为「不得翘课」，请提前出发别迟到！")
        }
    }

    internal fun openAppIntent(ctx: Context, code: Int): PendingIntent {
        val openIntent = ScheduleNavigation.intent(ctx)
        return PendingIntent.getActivity(ctx, code, openIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun postNotification(ctx: Context, alert: Alert, strong: Boolean) {
        val id = notifId(alert)
        val title = title(alert, strong)
        val bigBody = body(alert)
        val builder = NotificationCompat.Builder(ctx, if (strong) CHANNEL_MUST else CHANNEL_NORMAL)
            .setSmallIcon(R.drawable.kb_ic_notif_class)
            .setContentTitle(title)
            .setContentText(
                if (alert.kind == KIND_CLASS && alert.isMust && alert.reason.isNotBlank()) "理由：${alert.reason} · ${alert.course}"
                else bigBody.lineSequence().first(),
            )
            .setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(title).bigText(bigBody))
            .setColor(if (alert.isMust || alert.kind == KIND_EXAM) Color.parseColor("#D92D3A") else Color.parseColor("#2556D8"))
            .setColorized(strong)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(ctx, id))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(if (strong) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_HIGH)
            .setCategory(if (strong) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER)
        if (strong) builder.setSubText("不得翘课强提醒")
        try {
            NotificationManagerCompat.from(ctx).notify(NOTIFICATION_TAG, id, builder.build())
        } catch (_: SecurityException) {
            // 权限可能在调度和投递之间撤销
            return
        }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ClassReminders.handleFired(context.applicationContext, intent)
    }
}

/** App 自己驱动的震动：走闹钟用途，不受“通知振动”开关和部分系统的通知震动策略影响 */
object Buzz {
    private val NORMAL = longArrayOf(0, 220, 140, 220)
    private val NORMAL_AMP = intArrayOf(0, 200, 0, 200)

    /** 急促三连 + 长震，循环播放时每轮间隔 0.7 秒 */
    private val MUST = longArrayOf(0, 380, 120, 380, 120, 900, 700)
    private val MUST_AMP = intArrayOf(0, 255, 0, 255, 0, 255, 0)

    private fun vibrator(ctx: Context): android.os.Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ctx.getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            ctx.getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator
        }

    /** 普通课：两下清晰短震。手机调成静音（非震动）时尊重用户，不震 */
    fun normal(ctx: Context) {
        val audio = ctx.getSystemService(AudioManager::class.java)
        if (audio?.ringerMode == AudioManager.RINGER_MODE_SILENT) return
        play(ctx, NORMAL, NORMAL_AMP, -1)
    }

    /** 不得翘课：闹钟级强震，repeat=true 时循环直到 [stop] */
    fun must(ctx: Context, repeat: Boolean) = play(ctx, MUST, MUST_AMP, if (repeat) 0 else -1)

    fun stop(ctx: Context) {
        runCatching { vibrator(ctx)?.cancel() }
    }

    private fun play(ctx: Context, timings: LongArray, amplitudes: IntArray, repeat: Int) {
        val v = vibrator(ctx) ?: return
        if (!v.hasVibrator()) return
        val effect = if (v.hasAmplitudeControl()) {
            android.os.VibrationEffect.createWaveform(timings, amplitudes, repeat)
        } else {
            android.os.VibrationEffect.createWaveform(timings, repeat)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                v.vibrate(effect, android.os.VibrationAttributes.createForUsage(android.os.VibrationAttributes.USAGE_ALARM))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(
                    effect,
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_ALARM)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
            }
        }
    }
}
