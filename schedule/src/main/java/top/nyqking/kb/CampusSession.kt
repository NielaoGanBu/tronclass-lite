package top.nyqking.kb

import android.content.Context
import android.webkit.CookieManager
import androidx.core.content.edit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import top.nyqking.wallet.WhxinnaSessionStore

/**
 * 三个服务共享校方浏览器登录，但业务请求只使用各自域名的会话。
 * 不读取、保存或转发登录表单；只在校方响应中确认账号后提交离线数据。
 */
object CampusSession {
    private const val CLASSROOM_ORIGIN = UsstPortal.CLASSROOM
    private const val PREFS = "usst_sso"
    private const val HAS_SESSION = "verified_school_session"
    // 这是宿主已有的站点与用户联合标识，只用于阻止不同账号混用离线课表，不随分享或备份导出。
    private const val PROFILE = "classroom_profile"
    private const val DORM_OWNER = "verified_dorm_owner"
    private val STALE = java.time.Duration.ofHours(12)
    private const val DORM_READING = "last_dorm_reading"
    @Volatile private var activeProfile: String? = null
    // In-memory only. Never take a name from an imported schedule, wallet, or previous session.
    internal class VerifiedName(val profile: String, val student: String, val name: String)
    internal val academicName = MutableStateFlow<VerifiedName?>(null)

    private val requests = Mutex()
    private val dormRequests = Mutex()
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
    fun expireOnlineSession(context: Context? = null) {
        generation.incrementAndGet()
        activeProfile = null
        academicName.value = null
        status.value = Status.Idle
        if (context != null) SelectionStore.detach(context, clear = false)
    }

    /** 只处理本校的标准畅课站点。其他站点的登录、换站和退出都不能触发教务请求。 */
    fun loginDestination(url: String): String? = UsstPortal.schoolNavigation(url)

    fun isUsst(site: String) = site.trimEnd('/').equals(CLASSROOM_ORIGIN, ignoreCase = true)

    @Synchronized
    fun clearBrowserSession(context: Context) {
        expireOnlineSession()
        SelectionStore.detach(context, clear = true)
        DormNetworkStore.clear(context)
        ZhuliWallet.clear(context)
        WhxinnaSessionStore.clearAll(context)
        prefs(context).edit { remove(HAS_SESSION).remove(DORM_OWNER).remove(DORM_READING) }
        // Explicit school logout or site switch only. Never erase the shared CAS jar on
        // dorm expiry, transport failure, or temporary loss of the classroom session.
        runCatching { CookieManager.getInstance().removeAllCookies(null) }
    }

    @Synchronized
    internal fun forgetLocalProfile(context: Context) {
        clearBrowserSession(context)
        prefs(context).edit { remove(PROFILE) }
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

    /**
     * 畅课会话过期后，只经学校统一认证的跳转续一次，不接触密码。学校要求重新输入密码时返回 false，
     * 断网和服务故障照常抛出。调用方仍须重新核实账号，统一认证里可能已换成别人。
     */
    suspend fun renewClassroom(valid: () -> Boolean): Boolean = try {
        schoolRequest(valid) { portal, _ ->
            portal.resume(UsstPortal.Service.CLASSROOM)
            portal.flushCookies()
        }
        true
    } catch (_: UsstPortal.SignInRequired) {
        false
    }

    /** 首次认证后同步课表、考试、成绩。恢复旧绑定时补全缺失的课表或教务身份。 */
    suspend fun linkClassroom(
        context: Context, key: String, fresh: Boolean, missingName: Boolean = false, valid: () -> Boolean,
    ): String? {
        if (!valid()) return null
        if (!acceptsProfile(context, key)) return "离线课表与当前学校账号不一致，请先备份并退出原账号"
        val store = prefs(context)
        synchronized(this) {
            if (!valid()) return null
            if (activeProfile != null && activeProfile != key) expireOnlineSession(context)
            activeProfile = key
            SelectionScope.fromProfile(key)?.let { SelectionStore.activate(context, it.profile) }
            store.edit { putBoolean(HAS_SESSION, true) }
        }
        val saved = withContext(Dispatchers.IO) { ScheduleStore.read(context) }
        if (!valid() || saved?.username?.isBlank() == true) return null
        // 旧版或导入的课表不能仅凭本地 username 获得查电费资格。升级后在后台补一次教务核验。
        if (!fresh && saved != null && verifiedDormOwner(context, key, saved.username) != null) {
            // Cold restore normally skips academic sync. If the classroom supplied only an ID,
            // use one read against the already verified school account, without opening a login.
            if (missingName && academicName.value == null) try {
                schoolRequest(valid) { portal, guard ->
                    val name = UsstAcademicApi(portal).studentName(saved.username)
                    synchronized(this) {
                        guard()
                        if (name != null && key == activeProfile && verifiedDormOwner(context, key, saved.username) != null) {
                            academicName.value = VerifiedName(key, saved.username, name)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The classroom remains usable with the generic salutation.
            }
            // 课表、考试和成绩超过半天没更新时在后台同步。失败不提示，本机内容照常可用。
            if (saved.savedAt?.isBefore(java.time.Instant.now().minus(STALE)) == true) try {
                sync(context, saved.username, valid = valid)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (status.value is Status.Failed) status.value = Status.Idle
            }
            return null
        }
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

    internal fun academicFailure(error: Exception): String = when (error) {
        is java.net.UnknownHostException -> "无法解析学校域名，请检查网络或私人 DNS。已保留本地课表"
        is java.net.SocketTimeoutException -> "教务请求超时，请稍后刷新。已保留本地课表"
        is javax.net.ssl.SSLException -> "教务站 HTTPS 验证失败，请检查网络及系统时间。已保留本地课表"
        is UsstPortal.HttpFailure -> "学校服务返回 HTTP ${error.status}，请稍后刷新。已保留本地课表"
        is org.json.JSONException -> "教务返回的数据格式异常，已保留本地课表"
        else -> "暂时无法连接教务系统，已保留本地数据"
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
                    val store = prefs(context)
                    store.edit {
                        putBoolean(HAS_SESSION, true)
                        activeProfile?.let { key ->
                            academicName.value = bundle.studentName?.let { VerifiedName(key, bundle.student, it) }
                            putString(PROFILE, key)
                            val owner = DormElectricity.owner(key, bundle.student)
                            if (owner != store.getString(DORM_OWNER, null)) remove(DORM_READING)
                            putString(DORM_OWNER, owner)
                        }
                    }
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
                    else -> Status.Failed(academicFailure(e))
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
            prefs(context).edit { putBoolean(HAS_SESSION, true) }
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

    /** 打开自主选课时读取本人已选。先补齐账号绑定，教务会话过期则经统一认证续一次。 */
    internal suspend fun officialRoster(context: Context, scope: SelectionScope): OfficialRoster = OfficialRoster.step("ACCOUNT") {
        if (!hasVerifiedSession(context)) throw UsstPortal.SignInRequired()
        val student = withContext(Dispatchers.IO) { ScheduleStore.read(context)?.username?.takeIf(String::isNotBlank) }
        if (student == null || verifiedDormOwner(context, scope.profile, student) == null)
            sync(context, student, valid = { activeProfile == scope.profile })
        selectionRead(context, scope, recover = true) { portal, _ -> OfficialRoster.read(portal) }
    }

    /**
     * 复用教务互斥锁、账号代次和本站 Cookie。后台监测不恢复 SSO；只有用户当面打开的只读查询才传 recover，
     * 且续登后仍要核对学号。
     */
    internal suspend fun <T> selectionRead(
        context: Context, scope: SelectionScope, valid: () -> Boolean = { true },
        bindCookies: Boolean = false, recover: Boolean = false,
        action: (UsstPortal, String) -> T,
    ): T = schoolRequest({ valid() && activeProfile == scope.profile }) { portal, guard ->
        val student = ScheduleStore.read(context)?.username?.takeIf { it.isNotBlank() }
            ?: throw WatchFailure(WatchBlock.SESSION)
        if (scope.term != SelectionRound.TERM || verifiedDormOwner(context, scope.profile, student) == null)
            throw WatchFailure(WatchBlock.SESSION)
        // 核实当前教务 Cookie 所属学号，不能把本学期课表当作下一学期已选。
        val same = if (bindCookies) portal.selectionGuard() else null
        val api = UsstAcademicApi(portal)
        try {
            api.studentName(student)
        } catch (e: UsstPortal.SignInRequired) {
            if (!recover) throw e
            portal.resume(UsstPortal.Service.ACADEMIC)
            api.studentName(student)
            portal.flushCookies()
        }
        same?.invoke()
        guard()
        action(portal, student).also { guard() }
    }

    /** 只有一次成功的教务同步能建立绑定。备份、演示、畅课的数字 ID 均不能建立绑定。 */
    private fun verifiedDormOwner(context: Context, profile: String, student: String): String? {
        val store = prefs(context)
        if (profile != store.getString(PROFILE, null) || !hasVerifiedSession(context)) return null
        return DormElectricity.owner(profile, student)?.takeIf { it == store.getString(DORM_OWNER, null) }
    }

    internal data class DormAccess(val owner: String, val last: DormSnapshot?)

    internal fun dormAccess(context: Context, profile: String, student: String): DormAccess? {
        val owner = DormElectricity.owner(profile, student) ?: return null
        // 一次读取完整偏好快照。不能在主线程等待教务同步的文件写锁，也不能跨两次读取拼接不同账号。
        val values = prefs(context).all
        if (values[HAS_SESSION] != true || values[PROFILE] != profile || values[DORM_OWNER] != owner) return null
        return DormAccess(owner, DormElectricity.decode(values[DORM_READING] as? String))
    }

    /** 和教务请求共用账号代次，但不占用教务互斥锁。校外超时不会阻塞课表、成绩或点名。 */
    internal suspend fun refreshDorm(
        context: Context,
        profile: String,
        student: String,
        afterWebLogin: Boolean,
        transport: UsstPortal.Transport? = null,
        network: DormNetwork = DormNetwork.Direct,
        dormCallback: String? = null,
    ): DormResult {
        val ticket = generation.get()
        return withContext(Dispatchers.IO) {
            val job = currentCoroutineContext()
            fun current() = ticket == generation.get() && profile == activeProfile &&
                verifiedDormOwner(context, profile, student) != null
            fun guard() {
                job.ensureActive()
                if (!current()) throw CancellationException("学校账号已切换")
            }
            if (!current() || ScheduleStore.read(context)?.username != student) {
                return@withContext DormResult.Failed(DormProblem.VERIFY_STUDENT)
            }
            if (network == DormNetwork.Invalid || network is DormNetwork.Automatic && network.profile != profile) {
                return@withContext DormResult.Failed(DormProblem.INVALID_NETWORK)
            }
            val client = try {
                transport ?: when (network) {
                    DormNetwork.Direct -> UsstPortal.SchoolHttps()
                    DormNetwork.Invalid -> return@withContext DormResult.Failed(DormProblem.INVALID_NETWORK)
                    is DormNetwork.Relay -> {
                        UsstPortal.SchoolHttps(DormTunnel.create(context, network, ::guard))
                    }
                }
            } catch (e: DormAccessFailure) {
                return@withContext DormResult.Failed(e.problem)
            }
            val scoped = object : UsstPortal.Transport by client {
                override fun setCookie(url: String, value: String) = synchronized(this@CampusSession) {
                    guard()
                    client.setCookie(url, value)
                }
            }
            // Two campus pages or a network transition must not race a rotating session.
            dormRequests.withLock {
                guard()
                val portal = UsstPortal(scoped, ::guard)
                val result = DormElectricity.query(portal, student, afterWebLogin, dormCallback)
                synchronized(this@CampusSession) {
                    guard()
                    if (ScheduleStore.read(context)?.username != student) {
                        return@synchronized DormResult.Failed(DormProblem.VERIFY_STUDENT)
                    }
                    if (result is DormResult.Updated) {
                        prefs(context).edit { putString(DORM_READING, DormElectricity.encode(result.snapshot)) }
                    }
                    result
                }
            }
        }
    }
}
