package top.nyqking.kb

import android.content.Context
import android.webkit.CookieManager
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 两个服务共享校方浏览器登录，但业务请求只使用各自域名的会话。
 * 不读取、保存或转发登录表单；只在校方响应中确认账号后提交离线数据。
 */
object CampusSession {
    private const val CLASSROOM_ORIGIN = UsstPortal.CLASSROOM
    private const val PREFS = "usst_sso"
    private const val HAS_SESSION = "verified_school_session"
    // 这是宿主已有的站点与用户联合标识，只用于阻止不同账号混用离线课表，不随分享或备份导出。
    private const val PROFILE = "classroom_profile"
    @Volatile private var activeProfile: String? = null
    private val requests = Mutex()
    private val generation = AtomicLong()
    internal val status = MutableStateFlow<Status>(Status.Idle)

    internal sealed interface Status {
        data object Idle : Status
        data object Syncing : Status
        data class Updated(val revision: Long, val partial: Boolean) : Status
        data class Failed(val reason: String) : Status
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun hasVerifiedSession(context: Context) = prefs(context).getBoolean(HAS_SESSION, false)

    fun acceptsProfile(context: Context, key: String): Boolean =
        prefs(context).getString(PROFILE, null)?.let { it == key || !ScheduleStore.hasSnapshot(context) } ?: true

    @Synchronized
    fun expireOnlineSession() {
        generation.incrementAndGet()
        activeProfile = null
        status.value = Status.Idle
    }

    /** 只处理本校的标准畅课站点。其他站点的登录、换站和退出都不能触发教务请求。 */
    fun loginDestination(url: String): String? = UsstPortal.schoolNavigation(url)

    fun isUsst(site: String) = site.trimEnd('/').equals(CLASSROOM_ORIGIN, ignoreCase = true)

    @Synchronized
    fun clearBrowserSession(context: Context) {
        expireOnlineSession()
        prefs(context).edit().remove(HAS_SESSION).apply()
    }

    internal fun forgetLocalProfile(context: Context) {
        prefs(context).edit().remove(PROFILE).apply()
    }

    private suspend fun <T> schoolRequest(
        valid: () -> Boolean = { true },
        action: (UsstPortal, () -> Unit) -> T,
    ): T {
        val ticket = generation.get()
        return withContext(Dispatchers.IO) {
            val job = currentCoroutineContext()
            fun guard() {
                job.ensureActive()
                if (ticket != generation.get() || !valid()) throw CancellationException("学校账号已切换")
            }
            requests.withLock {
                guard()
                val portal = UsstPortal(ensureCurrent = ::guard)
                action(portal, ::guard).also { guard() }
            }
        }
    }

    /** 首次统一认证后同步课表、考试、成绩。恢复旧畅课绑定时只补缺失的课表。 */
    suspend fun linkClassroom(context: Context, key: String, fresh: Boolean, valid: () -> Boolean): String? {
        if (!valid()) return null
        if (!acceptsProfile(context, key)) return "离线课表与当前学校账号不一致，请先备份并退出原账号"
        activeProfile = key
        val store = prefs(context)
        store.edit().putBoolean(HAS_SESSION, true).apply()
        val saved = withContext(Dispatchers.IO) { ScheduleStore.read(context) }
        if (!valid() || saved?.username?.isBlank() == true) return null
        if (!fresh && saved != null && store.getString(PROFILE, null) == key) return null
        return try {
            val result = sync(context, saved?.username, fromClassroom = true, valid = valid)
            if (result.partial) "已同步课表，部分教务信息可稍后刷新" else "已同步课表、考试和成绩"
        } catch (e: CancellationException) {
            throw e
        } catch (_: UsstPortal.SignInRequired) {
            "畅课已登录，请在课表中完成学校验证"
        } catch (e: ScheduleApi.Rejected) {
            e.message
        } catch (_: Exception) {
            "畅课已登录，教务暂时不可用，可从课表重试"
        }
    }

    internal suspend fun sync(
        context: Context,
        expected: String?,
        fromClassroom: Boolean = false,
        afterWebLogin: Boolean = false,
        valid: () -> Boolean = { true },
    ): Status.Updated {
        val ticket = generation.get()
        status.value = Status.Syncing
        try {
            return schoolRequest(valid) { portal, guard ->
                if (!afterWebLogin && !hasVerifiedSession(context)) throw UsstPortal.SignInRequired()
                if (fromClassroom) portal.resume(UsstPortal.Service.ACADEMIC)
                val api = UsstAcademicApi(portal)
                val bundle = try {
                    api.bundle(expected)
                } catch (e: UsstPortal.SignInRequired) {
                    if (fromClassroom || afterWebLogin) throw e
                    portal.resume(UsstPortal.Service.ACADEMIC)
                    api.bundle(expected)
                }
                val result = synchronized(this) {
                    guard()
                    val updated = ScheduleStore.save(context, bundle.data, bundle.student)
                    val grades = bundle.grades?.let {
                        runCatching { ScheduleAccount.saveGrades(context, bundle.student, it) }.getOrNull()
                    }
                    prefs(context).edit().apply {
                        putBoolean(HAS_SESSION, true)
                        activeProfile?.let { putString(PROFILE, it) }
                    }.apply()
                    Status.Updated(
                        revision = updated.savedAt?.toEpochMilli() ?: System.currentTimeMillis(),
                        partial = grades == null || bundle.data.isNull("exams") || bundle.data.optBoolean("examsStale"),
                    ).also { status.value = it }
                }
                runCatching { CookieManager.getInstance().flush() }
                KeepAlive.resyncAll(context)
                CalendarExport.resyncIfEnabled(context)
                result
            }
        } catch (e: Exception) {
            if (ticket == generation.get() && status.value == Status.Syncing) {
                status.value = when (e) {
                    is CancellationException -> Status.Idle
                    is UsstPortal.SignInRequired -> Status.Failed("学校需要确认身份，请继续统一认证")
                    is ScheduleApi.Rejected -> Status.Failed(e.message ?: "教务数据异常，已保留原课表")
                    else -> Status.Failed("暂时无法连接教务系统，已保留本地数据")
                }
            }
            throw e
        }
    }

    private suspend fun <T> query(
        context: Context,
        afterWebLogin: Boolean,
        action: (UsstAcademicApi) -> T,
    ): T = schoolRequest { portal, guard ->
        if (!afterWebLogin && !hasVerifiedSession(context)) throw UsstPortal.SignInRequired()
        val api = UsstAcademicApi(portal)
        val result = try {
            action(api)
        } catch (e: UsstPortal.SignInRequired) {
            if (afterWebLogin) throw e
            portal.resume(UsstPortal.Service.ACADEMIC)
            action(api)
        }
        if (afterWebLogin) synchronized(this) {
            guard()
            prefs(context).edit().putBoolean(HAS_SESSION, true).apply()
        }
        result
    }

    internal suspend fun grades(context: Context, username: String, afterWebLogin: Boolean): GradesStore.Saved {
        val ticket = generation.get()
        val response = query(context, afterWebLogin) { it.grades(username) }
        return withContext(Dispatchers.IO) {
            synchronized(this@CampusSession) {
                if (ticket != generation.get()) throw CancellationException("学校账号已切换")
                ScheduleAccount.saveGrades(context, username, response)
            }
        }
    }

    internal suspend fun rooms(
        context: Context, username: String, week: Int, day: Int, sections: List<Int>, afterWebLogin: Boolean,
    ) = query(context, afterWebLogin) { it.rooms(username, week, day, sections) }
}
