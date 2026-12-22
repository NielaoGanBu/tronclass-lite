package top.nyqking.tronclasslite.data

import android.annotation.SuppressLint
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.content.pm.PackageManager
import android.Manifest
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import java.io.IOException
import kotlin.math.min
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import top.nyqking.tronclasslite.MainActivity
import top.nyqking.tronclasslite.R

internal object NoticeDelivery {
    const val CHANNEL = "public_announcements"
    const val ACTION = "top.nyqking.tronclasslite.OPEN_NOTICE"
    const val ID = "notice_id"
    const val JOB = 4490
    private const val TAG = "application.notice"
    private const val PUBLIC = 4491
    private const val TRIAL = 4492

    fun permission(ctx: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun allowed(ctx: Context): Boolean {
        val manager = ctx.getSystemService(NotificationManager::class.java) ?: return false
        return permission(ctx) && manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    /** 复用系统调度。没有网络时由系统推迟，不启动前台服务或唤醒锁。 */
    fun schedule(ctx: Context, enabled: Boolean): Boolean = runCatching {
        val scheduler = ctx.getSystemService(JobScheduler::class.java) ?: return false
        if (!enabled) {
            scheduler.cancel(JOB)
            return true
        }
        if (scheduler.getPendingJob(JOB) != null) return true
        val work = JobInfo.Builder(JOB, ComponentName(ctx, NoticeJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true).setPeriodic(15L * 60_000L).build()
        scheduler.schedule(work) == JobScheduler.RESULT_SUCCESS
    }.getOrDefault(false)

    fun cancel(ctx: Context, trial: Boolean) {
        runCatching {
            ctx.getSystemService(NotificationManager::class.java)?.cancel(TAG, if (trial) TRIAL else PUBLIC)
        }
    }

    @SuppressLint("MissingPermission")
    fun post(ctx: Context, item: AppNotice, now: Long) {
        if (!allowed(ctx) || !item.available(now)) return
        runCatching {
            val manager = ctx.getSystemService(NotificationManager::class.java) ?: return
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "应用通知", NotificationManager.IMPORTANCE_DEFAULT))
            val key = if (item.trial) TRIAL else PUBLIC
            val intent = Intent(ctx, MainActivity::class.java)
                .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .setAction(ACTION).putExtra(ID, item.id)
            val open = PendingIntent.getActivity(ctx, key, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val title = (if (item.trial) "测试 · " else "") + item.title
            val notification = Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(title).setContentText(item.body.take(120))
                .setContentIntent(open).setTimeoutAfter(item.expiresAtMs - now)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true)
                .setCategory(Notification.CATEGORY_STATUS).build()
            manager.notify(TAG, key, notification)
        }
    }
}

/** 同进程内共享收件箱，前台与 JobService 不会双投。关订阅时废弃在途响应、清除消息及调度。 */
internal class NoticeCenter(
    context: Context,
    private val transport: NoticeTransport = NoticeHttp(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    // 前台与 JobService 共用，明确只持有进程级 Application。
    private val ctx = context.applicationContext as Application
    private val prefs = ctx.getSharedPreferences("public_notices", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private var epoch = 0L
    private val state = MutableStateFlow(
        runCatching { prefs.getString("inbox", null)?.let(NoticeCodec::decode) }.getOrNull()
            ?.compact(clock()) ?: NoticeInbox(),
    )
    val inbox = state.asStateFlow()
    private val failed = MutableStateFlow(false)
    val unavailable = failed.asStateFlow()
    private val scheduled = MutableStateFlow(true)
    val backgroundAvailable = scheduled.asStateFlow()
    private val loading = MutableStateFlow(false)
    val refreshing = loading.asStateFlow()

    private fun store(next: NoticeInbox) {
        val old = state.value
        if (old == next) return
        if (next.subscribed) prefs.edit { putString("inbox", NoticeCodec.encode(next)) }
        else prefs.edit { clear() }
        state.value = next
        for (trial in listOf(false, true)) {
            val posted = if (trial) "test_posted" else "posted"
            val previous = prefs.getLong(posted, 0)
            if (!next.alerts || previous !in next.unread) {
                NoticeDelivery.cancel(ctx, trial)
                if (previous != 0L) prefs.edit { remove(posted) }
            }
            // 离线期间如有多条新消息，仅提醒最新的一条，其余保留未读。
            val latest = next.items.firstOrNull {
                it.trial == trial && it.id in next.unread && it.id !in old.unread
            }
            if (latest != null && next.alerts && NoticeDelivery.allowed(ctx)) {
                prefs.edit { putLong(posted, latest.id) }
                NoticeDelivery.post(ctx, latest, clock())
            }
        }
    }

    @Synchronized
    fun subscribe(enabled: Boolean) {
        if (enabled == state.value.subscribed) return
        epoch++
        failed.value = false
        store(NoticeInbox(subscribed = enabled))
        scheduled.value = NoticeDelivery.schedule(ctx, enabled)
    }

    @Synchronized
    fun alerts(enabled: Boolean): Boolean {
        if (enabled && (!state.value.subscribed || !NoticeDelivery.allowed(ctx))) return false
        store(state.value.copy(alerts = enabled))
        return true
    }

    @Synchronized
    fun mark(id: Long? = null) {
        val current = state.value
        store(if (id == null) current.copy(unread = emptySet()) else current.markRead(id))
    }

    @Synchronized
    fun mutePopup(id: Long) = store(state.value.mute(id))

    fun popup(after: Long) = state.value.popup(clock(), after)

    @Synchronized
    fun reconcile() {
        val current = state.value
        val next = current.compact(clock())
        store(if (next.alerts && !NoticeDelivery.allowed(ctx)) next.copy(alerts = false) else next)
        if (next.subscribed) scheduled.value = NoticeDelivery.schedule(ctx, true)
    }

    private fun ticket() = synchronized(this) { epoch.takeIf { state.value.subscribed } }

    suspend fun refresh(): Boolean = refreshAfter(null)

    /** 正在读取旧快照时收到更高版本的 SSE，等本次结束后再次核对，不能丢掉该事件。 */
    private suspend fun refreshAfter(revision: Long?): Boolean = lock.withLock {
        val request = ticket() ?: return@withLock true
        if (revision != null && revision <= state.value.revision) return@withLock true
        loading.value = true
        try {
            val fresh = transport.feed()
            currentCoroutineContext().ensureActive()
            synchronized(this) {
                if (request != epoch) return@withLock true
                if (fresh.revision < state.value.revision) throw IOException("消息列表版本过旧")
                store(state.value.update(fresh, clock()))
                failed.value = false
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            synchronized(this) {
                if (request == epoch) {
                    store(state.value.compact(clock()))
                    failed.value = true
                }
            }
            false
        } finally {
            loading.value = false
        }
    }

    suspend fun trial(code: String): Long? {
        val request = ticket() ?: return null
        if (!NoticeCodec.codePattern.matches(code)) return null
        return try {
            val notice = transport.test(code)
            currentCoroutineContext().ensureActive()
            synchronized(this) {
                if (request != epoch) return null
                store(state.value.insertTrial(notice, clock()))
                notice.id
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) { null }
    }

    /** 仅在前台且已订阅时调用。CDN 缓冲或 SSE 断开时，独立的定时刷新仍继续运行。 */
    suspend fun foreground() = coroutineScope {
        val active = ticket() ?: return@coroutineScope
        reconcile()
        launch {
            var backoff = 3000L
            while (isActive && active == ticket()) {
                try {
                    transport.changes().collect { revision ->
                        backoff = 3000L
                        if (active == ticket()) refreshAfter(revision)
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { /* 使用定时补取 */ }
                delay(backoff + Random.nextLong(1500))
                backoff = min(backoff * 2, 90_000L)
            }
        }
        launch {
            inbox.collectLatest { box ->
                val next = box.items.minOfOrNull { it.expiresAtMs } ?: return@collectLatest
                delay((next - clock()).coerceAtLeast(1L))
                reconcile()
            }
        }
        while (isActive && active == ticket()) {
            refresh()
            delay(60_000L + Random.nextLong(5000))
        }
    }

    companion object {
        @Volatile private var shared: NoticeCenter? = null
        fun get(ctx: Context) = shared ?: synchronized(this) {
            shared ?: NoticeCenter(ctx).also { shared = it }
        }
    }
}

class NoticeJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        running = scope.launch {
            val service = NoticeCenter.get(this@NoticeJob)
            val retry = !service.refresh()
            if (isActive) jobFinished(params, retry)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
