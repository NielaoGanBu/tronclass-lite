package top.nyqking.tronclasslite.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import top.nyqking.kb.CampusSession
import top.nyqking.kb.ui.ProvideZhuliWallet
import top.nyqking.kb.ui.ScheduleHost
import top.nyqking.kb.ui.SchedulePages
import top.nyqking.tronclasslite.BuildConfig
import top.nyqking.tronclasslite.R
import top.nyqking.tronclasslite.RollcallWatch
import top.nyqking.tronclasslite.data.AccountPreferences
import top.nyqking.tronclasslite.data.ActivityItem
import top.nyqking.tronclasslite.data.AnswerOutcome
import top.nyqking.tronclasslite.data.AppUpdateInfo
import top.nyqking.tronclasslite.data.NoticeCenter
import top.nyqking.tronclasslite.data.SchoolSession
import top.nyqking.tronclasslite.data.AppUpdater
import top.nyqking.tronclasslite.data.BulletinHistory
import top.nyqking.tronclasslite.data.BulletinItem
import top.nyqking.tronclasslite.data.CachedHome
import top.nyqking.tronclasslite.data.Course
import top.nyqking.tronclasslite.data.CourseDisplay
import top.nyqking.tronclasslite.data.CourseTonePreferences
import top.nyqking.tronclasslite.data.CourseTones
import top.nyqking.tronclasslite.data.Fmt
import top.nyqking.tronclasslite.data.ForumCategoryItem
import top.nyqking.tronclasslite.data.ForumTopicItem
import top.nyqking.tronclasslite.data.HomeRefresh
import top.nyqking.tronclasslite.data.HomeSnapshot
import top.nyqking.tronclasslite.data.QrRollcallPayload
import top.nyqking.tronclasslite.data.RollcallItem
import top.nyqking.tronclasslite.data.SessionExpiredException
import top.nyqking.tronclasslite.data.ShareCopies
import top.nyqking.tronclasslite.data.Store
import top.nyqking.tronclasslite.data.TronClassApi
import top.nyqking.tronclasslite.data.UpdateCheckResult
import top.nyqking.tronclasslite.data.UserInfo
import top.nyqking.tronclasslite.data.accountKey
import top.nyqking.tronclasslite.data.refreshError
import top.nyqking.wallet.WhxinnaWalletAccess

/** 回到前台时，作业和课程超过这个时间没更新就在后台同步一次。 */
private const val REFRESH_AFTER = 5 * 60_000L

/** Re-evaluate the latest notification after session verification or update dismissal. */
internal class RollcallNavigation {
    private var consumed = 0

    fun consume(request: Int, signedIn: Boolean, updateVisible: Boolean): Boolean {
        if (request <= consumed || !signedIn || updateVisible) return false
        consumed = request
        return true
    }
}

sealed interface Route {
    data object Home : Route
    data object RollcallPage : Route
    data class CoursePage(val course: Course, val originGrid: Boolean? = null) : Route
    data class ActivityPage(
        val activityId: Long,
        val courseId: Long,
        val courseName: String,
        val initial: ActivityItem? = null,
    ) : Route
    data class BulletinPage(val bulletin: BulletinItem) : Route
    data class ForumCategoryPage(
        val courseId: Long,
        val courseName: String,
        val category: ForumCategoryItem,
    ) : Route
    data class TopicDetailPage(
        val courseId: Long,
        val courseName: String,
        val topic: ForumTopicItem,
    ) : Route
    data class WebPortalPage(
        val title: String,
        val subtitle: String,
        val url: String,
    ) : Route
    data class ScanPage(val target: ScanTarget) : Route
}

sealed interface ScanTarget {
    data object BathDevice : ScanTarget
    data object Unified : ScanTarget
    data object Smart : ScanTarget
    data class RollcallQr(val rollcallId: Long, val courseName: String) : ScanTarget
}

class AppState internal constructor(val store: Store, initialHome: HomeSnapshot = HomeSnapshot()) {
    internal val messages by lazy { NoticeCenter.get(store.application) }
    internal var messageTarget by mutableStateOf<Long?>(null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val api = TronClassApi(store)
    internal val scanActions = ScanActions(scope, store.sessionEpoch::capture,
        answer = { api.answerQrRollcall(it.rollcallId, it.data) },
        refresh = { loadRollcalls(quiet = true) })
    private val shares = ShareCopies(File(store.application.cacheDir, "shares"))
    private var shareCleanup: Job? = null

    private fun scheduleShareCleanup() {
        shareCleanup?.cancel()
        shareCleanup = scope.launch(Dispatchers.IO) {
            while (isActive) delay(shares.cleanup() ?: break)
        }
    }

    internal suspend fun externalCopy(source: File, name: String): File = try {
        store.sessionEpoch.io { ticket -> shares.create(source, name, store.sessionEpoch, ticket) }
    } finally {
        scheduleShareCleanup()
    }

    internal var watch: RollcallWatch? = null
        private set
    private var foreground = true
    internal val browsing = CourseBrowsing(
        scope, store.sessionEpoch, api::loadCourseHub, ::handleExpired, ::showNotice,
    )

    private var account: AccountPreferences? = null
    internal var readBulletins by mutableStateOf(BulletinHistory())
        private set

    internal fun markCourseRead(courseId: Long, items: List<BulletinItem>) {
        readBulletins = account?.markCourseRead(readBulletins, courseId, items) ?: return
    }

    internal var sectionOrder by mutableStateOf<List<CourseSection>>(CourseSection.entries)
        private set

    internal fun updateSectionOrder(next: List<CourseSection>) {
        account?.saveSectionOrder(next.map { it.id }) ?: return
        sectionOrder = next
    }

    internal var display by mutableStateOf(CourseDisplay())
        private set

    internal fun updateDisplay(next: CourseDisplay) {
        account?.save(next) ?: return
        display = next
    }

    private var tonePreferences: CourseTonePreferences? = null
    // Map.equals 忽略顺序，切换学期时也要保留自动色缓存的新访问顺序。
    internal var courseTones by mutableStateOf(CourseTones(), referentialEqualityPolicy())
        private set

    internal fun selectCourseTone(id: Long, slot: Int?) {
        tonePreferences?.let { courseTones = it.select(courseTones, id, slot) }
    }

    var booting by mutableStateOf(true)
    /** 正在读取本机缓存。只有几十毫秒，期间不显示离线首页，避免闪一下。 */
    internal var opening by mutableStateOf(false)
        private set
    /** 正在显示缓存，账号还没有联网核实过。 */
    private var unverified = false
    private var verifyJob: Job? = null
    private var savedHome: CachedHome? = null
    private var saveJob: Job? = null
    private var syncedAt = 0L
    var user by mutableStateOf<UserInfo?>(null)
    var sessionExpired by mutableStateOf(false)
    var restoreFailed by mutableStateOf(false)
    internal var offlineProfile by mutableStateOf<String?>(null)
        private set
    var themeMode by mutableStateOf(store.themeMode)
    var site by mutableStateOf(store.baseUrl)
        private set

    internal fun changeSite(normalized: String) {
        if (normalized == site) return
        offlineProfile = null
        CampusSession.clearBrowserSession(store.application)
        store.clearSession(normalized)
        site = normalized
        tab = if (CampusSession.isUsst(site)) LiteTab.Today else LiteTab.Rollcall
    }

    internal var lastStudy by mutableStateOf(LiteTab.Tasks)
        private set
    private var selectedTab by mutableStateOf(if (CampusSession.isUsst(store.baseUrl)) LiteTab.Today else LiteTab.Rollcall)
    var tab: LiteTab
        get() = selectedTab
        set(value) {
            if (value in DockPage.Study) lastStudy = value
            selectedTab = value
        }
    var pendingScheduleShare by mutableStateOf<String?>(null)
    var resumeCount by mutableIntStateOf(0)
        private set
    var backStack by mutableStateOf<List<Route>>(listOf(Route.Home))
    var navigatingBack by mutableStateOf(false)

    private var home by mutableStateOf(initialHome)
    val semesters get() = home.semesters
    val selectedSemesterId get() = home.selectedSemesterId
    val courses get() = home.courses
    val todos get() = home.todos
    val loadingCourses get() = home.loadingCourses
    val loadingTodos get() = home.loadingTodos
    val loadingCore get() = loadingCourses || loadingTodos
    val courseError get() = home.courseError
    val todoError get() = home.todoError
    private val homeRefresh = HomeRefresh(
        scope = scope,
        semesters = api::semesters,
        courses = api::courses,
        todos = api::todos,
        onState = {
            home = it
            keepHome(it)
        },
        onCoursesReady = { changed, manual ->
            watch?.courses = courses
            tonePreferences?.let { courseTones = it.assign(courseTones, courses.map(Course::id)) }
            if (changed) resetRollcalls()
            loadRollcalls(quiet = !manual, forceScan = manual)
        },
        onExpired = ::handleExpired,
        onError = ::showNotice,
    )

    var rollcalls by mutableStateOf<List<RollcallItem>>(emptyList())
    var rollcallError by mutableStateOf<String?>(null)
    var loadingRollcalls by mutableStateOf(false)
    var hasLoadedRollcalls by mutableStateOf(false)
    private var rollcallJob: Job? = null
    private var rollcallGeneration = 0L
    /** 是否已成功加载过至少一轮点名列表（空列表也算），用作「新点名」提醒门控。 */
    private var rollcallsLoadedOnce = false
    var notice by mutableStateOf<String?>(null)

    var updateUrl by mutableStateOf(store.updateUrl)
    var checkingUpdate by mutableStateOf(false)
    var availableUpdate by mutableStateOf<AppUpdateInfo?>(null)
    var showUpdateSheet by mutableStateOf(false)
    var lastUpdateStatus by mutableStateOf<String?>(null)

    val currentRoute: Route get() = backStack.lastOrNull() ?: Route.Home

    fun start() {
        scheduleShareCleanup()
        val ticket = store.sessionEpoch.capture()
        scope.launch {
            booting = true
            opening = true
            restoreFailed = false
            offlineProfile = null
            var expectedProfile: String? = null
            try {
                val expected = store.expectedUser() ?: return@launch
                store.sessionEpoch.requireCurrent(ticket)
                if (CampusSession.isUsst(store.baseUrl)) expectedProfile = accountKey(store.baseUrl, expected)
                val cached = store.readHome(expected)
                store.sessionEpoch.requireCurrent(ticket)
                if (cached != null && compatibleProfile(UserInfo(expected, cached.name))) {
                    showCached(ticket, UserInfo(expected, cached.name), cached)
                    return@launch
                }
                opening = false
                val verified = api.restoreSession(expected)
                activateAccount(ticket, verified, null)
                refreshAll()
                linkSchedule(fresh = false)
            } catch (e: CancellationException) {
                throw e
            } catch (_: SessionExpiredException) {
                if (ticket == store.sessionEpoch.capture()) handleExpired()
            } catch (_: Exception) {
                // 保留待校验的绑定。网络恢复前不展示畅课数据，也不自动打开登录页。
                if (ticket == store.sessionEpoch.capture()) {
                    // 离线读数须同时匹配本机加密绑定与已核实的教务学号，不能只凭导入课表显示。
                    offlineProfile = expectedProfile
                    restoreFailed = true
                }
            } finally {
                booting = false
                opening = false
            }
        }
    }

    /** 立即进入首页显示上次内容，核实和同步都在后台进行。 */
    private fun showCached(ticket: Long, info: UserInfo, cached: CachedHome) {
        activateAccount(ticket, info, null)
        savedHome = cached
        unverified = true
        homeRefresh.restore(cached.home)
        watch?.courses = courses
        tonePreferences?.let { courseTones = it.assign(courseTones, courses.map(Course::id)) }
        verifyCached()
    }

    private fun verifyCached() {
        if (verifyJob?.isActive == true) return
        val ticket = store.sessionEpoch.capture()
        val expected = store.userId
        verifyJob = scope.launch {
            try {
                val info = api.restoreSession(expected)
                store.sessionEpoch.requireCurrent(ticket)
                unverified = false
                if (info.name != "同学") user = info
                refreshAll()
                linkSchedule(fresh = false)
            } catch (e: CancellationException) {
                throw e
            } catch (_: SessionExpiredException) {
                if (ticket == store.sessionEpoch.capture()) handleExpired()
            } catch (_: Exception) {
                // 断网或学校维护不影响查看上次内容。回到前台或手动刷新时再试。
                if (ticket == store.sessionEpoch.capture()) showNotice("暂时连不上学校服务，先显示上次同步的内容")
            }
        }
    }

    /** 同步完成且内容有变化时，加密保存一份供下次打开。 */
    private fun keepHome(next: HomeSnapshot) {
        val name = user?.name ?: return
        if (unverified || next.loadingCourses || next.loadingTodos) return
        if (next.courseError == null && next.todoError == null) syncedAt = SystemClock.elapsedRealtime()
        val value = CachedHome(name, HomeSnapshot(next.semesters, next.selectedSemesterId, next.courses, next.todos))
        if (next.semesters.isEmpty() || value == savedHome) return
        savedHome = value
        saveJob?.cancel()
        saveJob = scope.launch { store.saveHome(value) }
    }

    internal fun compatibleProfile(info: UserInfo): Boolean =
        !CampusSession.isUsst(store.baseUrl) ||
            CampusSession.acceptsProfile(store.application, accountKey(store.baseUrl, info.id))

    private fun activateAccount(ticket: Long, info: UserInfo, sealed: String?) {
        if (!compatibleProfile(info)) throw SessionExpiredException()
        store.activate(ticket, info.id, sealed)
        watch = RollcallWatch.attach(store).also {
            it.onExpired = ::handleExpired
            it.foreground = foreground
        }
        account = store.accountPreferences().also {
            display = it.courses()
            sectionOrder = CourseSection.restoreOrder(it.sectionOrder())
            readBulletins = it.history()
        }
        val prefs = store.courseTonePreferences()
        tonePreferences = prefs
        courseTones = prefs.load()
        user = info
    }

    private fun linkSchedule(fresh: Boolean) {
        if (!CampusSession.isUsst(store.baseUrl)) return
        val ticket = store.sessionEpoch.capture()
        scope.launch {
            val profile = account?.key ?: return@launch
            val feedback = CampusSession.linkClassroom(store.application, profile, fresh, missingName = user?.name == "同学") {
                store.sessionEpoch.capture() == ticket
            }
            if (feedback != null && store.sessionEpoch.capture() == ticket) showNotice(feedback)
        }
    }

    fun onAuthenticated(ticket: Long, info: UserInfo, sealed: String?) {
        activateAccount(ticket, info, sealed)
        offlineProfile = null
        sessionExpired = false
        restoreFailed = false
        backStack = listOf(Route.Home)
        lastStudy = LiteTab.Tasks
        tab = if (CampusSession.isUsst(store.baseUrl)) LiteTab.Today else LiteTab.Rollcall
        showNotice(if (sealed == null) "设备安全存储不可用，下次需重新登录" else "欢迎回来，${info.name}")
        refreshAll()
        linkSchedule(fresh = true)
    }

    fun logout() = clearAccount(expired = false)

    private fun clearAccount(expired: Boolean) {
        RollcallWatch.clear(store.application)
        watch?.onExpired = null
        watch = null
        verifyJob?.cancel()
        unverified = false
        savedHome = null
        homeRefresh.clear()
        resetRollcalls()
        if (expired) CampusSession.expireOnlineSession(store.application) else CampusSession.clearBrowserSession(store.application)
        store.clearSession()
        readBulletins = BulletinHistory()
        account = null
        display = CourseDisplay()
        sectionOrder = CourseSection.entries
        tonePreferences = null
        courseTones = CourseTones()
        user = null
        offlineProfile = null
        lastStudy = LiteTab.Tasks
        pendingScheduleShare = null
        tab = if (CampusSession.isUsst(store.baseUrl)) LiteTab.Today else LiteTab.Rollcall
        notice = null
        backStack = listOf(Route.Home)
        sessionExpired = expired
        restoreFailed = false
    }

    private fun resetRollcalls() {
        cancelRollcallRefresh()
        rollcallsLoadedOnce = false
        rollcalls = emptyList()
        hasLoadedRollcalls = false
        rollcallError = null
    }

    fun updateTheme(mode: String) {
        store.themeMode = mode
        themeMode = mode
    }

    private var updateGeneration = 0L

    fun updateSourceUrl(url: String) {
        updateGeneration++
        checkingUpdate = false
        availableUpdate = null
        showUpdateSheet = false
        store.updateUrl = url
        updateUrl = store.updateUrl
        lastUpdateStatus = null
    }

    fun checkUpdate(silent: Boolean = false) {
        if (checkingUpdate) return
        checkingUpdate = true
        val generation = updateGeneration
        val source = store.updateUrl
        scope.launch {
            try {
                val res = AppUpdater.check(source, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME)
                if (generation != updateGeneration) return@launch
                when (res) {
                    is UpdateCheckResult.Available -> {
                        availableUpdate = res.info
                        lastUpdateStatus = "发现新版本 v${res.info.versionName}"
                        val skipped = silent && !res.info.force && store.ignoredUpdateVersion == res.info.versionName
                        if (!skipped) {
                            showUpdateSheet = true
                        }
                    }
                    is UpdateCheckResult.UpToDate -> {
                        availableUpdate = null
                        lastUpdateStatus = "已是最新版 v${res.currentVersionName}"
                        if (!silent) {
                            showNotice("当前已是最新版 v${res.currentVersionName}")
                        }
                    }
                    is UpdateCheckResult.Failed -> {
                        availableUpdate = null
                        if (!silent) {
                            lastUpdateStatus = res.message
                            showNotice(res.message)
                        }
                    }
                }
            } finally {
                if (generation == updateGeneration) checkingUpdate = false
            }
        }
    }

    fun showNotice(msg: String) {
        notice = msg
    }

    fun push(route: Route) {
        navigatingBack = false
        backStack = backStack + route
    }

    fun pop(): Boolean {
        if (backStack.size <= 1) return false
        navigatingBack = true
        backStack = backStack.dropLast(1)
        return true
    }

    fun openCourse(course: Course, originGrid: Boolean? = null) = push(Route.CoursePage(course, originGrid))

    fun openActivity(activityId: Long, courseId: Long, courseName: String, initial: ActivityItem? = null) =
        push(Route.ActivityPage(activityId, courseId, courseName, initial))

    fun openBulletin(bulletin: BulletinItem) {
        if (bulletin.id > (readBulletins.through[bulletin.courseId] ?: 0L)) {
            val recent = account?.markRead(readBulletins.recent, listOf(bulletin.id)) ?: return
            readBulletins = readBulletins.copy(recent = recent)
        }
        push(Route.BulletinPage(bulletin))
    }

    fun openForumCategory(courseId: Long, courseName: String, category: ForumCategoryItem) =
        push(Route.ForumCategoryPage(courseId, courseName, category))

    fun openTopic(courseId: Long, courseName: String, topic: ForumTopicItem) =
        push(Route.TopicDetailPage(courseId, courseName, topic))

    fun openWebPortal(title: String, subtitle: String, url: String) =
        push(Route.WebPortalPage(title, subtitle, url))

    fun openRollcall(refresh: Boolean = false) {
        if (user == null) return
        if (CampusSession.isUsst(site)) {
            // 不丢弃原来的学习分段、课程详情和课表周次，连续通知也只保留一个签到页。
            if (currentRoute is Route.ScanPage) pop()
            if (currentRoute != Route.RollcallPage) push(Route.RollcallPage)
        } else {
            navigatingBack = true
            backStack = listOf(Route.Home)
            tab = LiteTab.Rollcall
        }
        if (refresh) loadRollcalls(quiet = false)
    }

    fun openScan(target: ScanTarget) {
        if (currentRoute is Route.ScanPage) return
        if (target == ScanTarget.Unified && (currentRoute != Route.Home || !CampusSession.isUsst(site))) return
        push(Route.ScanPage(target))
    }

    internal suspend fun signScanned(
        qr: QrRollcallPayload,
        actions: ScanActions = scanActions,
    ): AnswerOutcome {
        if (user == null) return AnswerOutcome(false, "请先登录学校账号后再签到")
        val status = rollcalls.firstOrNull { it.id == qr.rollcallId }?.let(Fmt::attendanceBucket)
        return actions.sign(qr, status == Fmt.AttendanceBucket.ON_CALL || status == Fmt.AttendanceBucket.LATE)
    }

    /**
     * 刷新学期、课程、待办与点名。[userInitiated] 为 true（顶栏 / 页面上的刷新按钮）时点名刷新会做逐课兜底扫描，
     * 启动、登录等非主动场景保持静默刷新语义。
     */
    fun refreshAll(userInitiated: Boolean = false) {
        if (user == null) return
        // 缓存还没核实过时，刷新也先核实账号，通过后会接着同步。
        if (unverified) verifyCached() else homeRefresh.refresh(userInitiated)
    }

    fun switchSemester(semId: Long) {
        if (user != null && !unverified) homeRefresh.switchSemester(semId)
    }

    /**
     * 刷新今日点名。
     * - 静默轮询（[quiet] 且非 [forceScan]）遇到正在进行的请求时直接跳过；
     * - 手动刷新（`!quiet` 或 [forceScan]）会取消正在进行的请求并立即重新发起，绝不静默丢弃；
     * - 每次请求带单调递增的代次，晚返回的旧请求不会覆盖新结果，也不会提前清掉 loading 状态。
     */
    fun loadRollcalls(quiet: Boolean = false, forceScan: Boolean = !quiet) {
        if (user == null) return
        val running = rollcallJob?.takeIf { it.isActive }
        if (running != null) {
            // 静默轮询不打断进行中的请求；手动刷新取消旧请求后立即重发
            if (quiet && !forceScan) return
            running.cancel()
        }
        val gen = ++rollcallGeneration
        val visible = !quiet || (!hasLoadedRollcalls && rollcallError == null)
        loadingRollcalls = visible
        val baseline = rollcalls
        val baselineOnly = !rollcallsLoadedOnce && RollcallWatch.running.value?.watch !== watch
        rollcallJob = scope.launch {
            try {
                val next = api.todayRollcalls(
                    courses = courses,
                    forceScan = forceScan,
                    previous = baseline,
                    onPrimaryResult = { error ->
                        if (gen == rollcallGeneration) rollcallError = error?.let { refreshError("点名", it) }
                    },
                ) { partial ->
                    if (gen == rollcallGeneration) {
                        applyRollcalls(partial, baselineOnly)
                        // 主列表已展示，辅助接口 / 逐课兜底在后台继续合并
                        hasLoadedRollcalls = true
                        loadingRollcalls = false
                    }
                }
                if (gen == rollcallGeneration) {
                    applyRollcalls(next, baselineOnly)
                    // 点名轮询先发现网络恢复了，接着把账号和首页也同步好。
                    if (unverified) verifyCached()
                }
            } catch (_: SessionExpiredException) {
                if (gen == rollcallGeneration) handleExpired()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 非会话类错误：保留上一次的列表，不用空结果覆盖
                if (gen == rollcallGeneration) {
                    val message = rollcallError ?: refreshError("点名", e)
                    rollcallError = message
                    if (!quiet) showNotice(message)
                }
            } finally {
                if (gen == rollcallGeneration) {
                    loadingRollcalls = false
                    rollcallJob = null
                }
            }
        }
    }

    private fun applyRollcalls(next: List<RollcallItem>, baselineOnly: Boolean) {
        watch?.observe(next, baselineOnly)?.let { showNotice("新点名：${it.courseName}") }
        rollcallsLoadedOnce = true
        if (rollcalls != next) {
            rollcalls = next
        }
    }

    private fun cancelRollcallRefresh() {
        rollcallGeneration++
        rollcallJob?.cancel()
        rollcallJob = null
        loadingRollcalls = false
    }

    /** App 回到前台：立即静默刷新一次点名。 */
    fun onForeground() {
        resumeCount++
        if (user == null) return
        if (unverified) return verifyCached()
        loadRollcalls(quiet = true)
        // 离开一阵子再回来，作业和课程也在后台更新，不用手动刷新。
        if (!loadingCore && SystemClock.elapsedRealtime() - syncedAt > REFRESH_AFTER) refreshAll()
    }

    fun handleExpired() {
        val known = user != null
        clearAccount(expired = true)
        if (known) showNotice("学校登录已失效，请重新登录")
    }

    fun setVisible(visible: Boolean) {
        foreground = visible
        watch?.foreground = visible
    }

    fun dispose() {
        setVisible(false)
        watch?.onExpired = null
        scope.cancel()
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class)
@Composable
fun TronClassLiteRoot(
    store: Store,
    rollcallRequest: Int = 0,
    requestedPage: LiteTab? = null,
    onPageHandled: () -> Unit = {},
    sharedSchedule: String? = null,
    onShareHandled: () -> Unit = {},
    noticeTarget: Long? = null,
    onNoticeHandled: () -> Unit = {},
) {
    val app = remember { AppState(store) }

    LaunchedEffect(Unit) { app.start() }
    LaunchedEffect(app.booting) {
        if (!app.booting) app.checkUpdate(silent = true)
    }
    DisposableEffect(Unit) { onDispose { app.dispose() } }

    // 前台生命周期：ON_RESUME 立即刷新，ON_STOP 暂停轮询
    val lifecycleOwner = LocalLifecycleOwner.current
    var inForeground by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycleOwner) {
        app.setVisible(inForeground)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> inForeground = true
                Lifecycle.Event.ON_RESUME -> {
                    inForeground = true
                    app.onForeground()
                }
                Lifecycle.Event.ON_STOP -> inForeground = false
                else -> Unit
            }
            app.setVisible(inForeground)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 已登录且 App 在前台时，无论处于哪个页面都每 4 秒静默轮询今日点名；
    // 只更新列表数据（无变化时不重排 UI），不打断弹窗或扫码。
    LaunchedEffect(app.user, app.courses, inForeground) {
        if (app.user == null || !inForeground) return@LaunchedEffect
        while (isActive) {
            delay(4_000)
            app.loadRollcalls(quiet = true)
        }
    }

    LaunchedEffect(app.notice) {
        if (app.notice != null) {
            delay(2_600)
            app.notice = null
        }
    }

    LaunchedEffect(sharedSchedule) {
        if (sharedSchedule != null) {
            app.messageTarget = null
            app.pendingScheduleShare = sharedSchedule
            onShareHandled()
        }
    }
    val inbox by app.messages.inbox.collectAsState()
    LaunchedEffect(inForeground, inbox.subscribed) {
        if (inForeground && inbox.subscribed) app.messages.foreground()
    }
    LaunchedEffect(inForeground, app.resumeCount) {
        if (inForeground) app.messages.reconcile()
    }
    LaunchedEffect(noticeTarget) {
        if (noticeTarget != null) {
            // 只按本地存量消息定位。任何 Intent 都不能传入正文、网址或测试码。
            if (inbox.subscribed && inbox.items.any { it.id == noticeTarget }) app.messageTarget = noticeTarget
            onNoticeHandled()
        }
    }
    ClassroomContent(app, rollcallRequest, requestedPage, onPageHandled, inForeground,
        onNotificationRefresh = { app.loadRollcalls() })
}

/** 将渲染和生命周期分开，避免页面预览、转场测试触发账号校验和点名轮询。 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class)
@Composable
internal fun ClassroomContent(
    app: AppState,
    rollcallRequest: Int = 0,
    requestedPage: LiteTab? = null,
    onPageHandled: () -> Unit = {},
    foreground: Boolean = true,
    onNotificationRefresh: () -> Unit = {},
    relayDigest: String = BuildConfig.USST_RELAY_DIGEST,
    relayHost: String = "",
    relayIp: String = "",
) {
    TronClassLiteTheme(themeMode = app.themeMode, courseTones = app.courseTones) {
        val usst = CampusSession.isUsst(app.site)
        val classroomProfile = remember(usst, app.site, app.user?.id) {
            app.user?.id?.takeIf { usst && it > 0 }?.let { accountKey(app.site, it) }
        }
        val walletContext = LocalContext.current.applicationContext
        val walletAccess = remember(classroomProfile) {
            classroomProfile?.let { WhxinnaWalletAccess(walletContext, it) }
        }
        DisposableEffect(walletAccess) {
            onDispose { walletAccess?.close() }
        }
        val hostContent: @Composable () -> Unit = {
            ScheduleHost(
            enabled = usst,
            relayDigest = relayDigest,
            relayHost = relayHost,
            relayIp = relayIp,
            classroomProfile = classroomProfile ?: app.offlineProfile,
            offlineRestore = app.restoreFailed && app.user == null,
            showingHome = app.currentRoute == Route.Home,
            allowSharePreview = app.currentRoute !is Route.ScanPage && app.currentRoute != Route.RollcallPage,
            showingWeek = app.tab == LiteTab.Schedule && app.currentRoute == Route.Home,
            showingCampus = app.tab == LiteTab.Tools && app.currentRoute == Route.Home,
            dark = LocalLiteColors.current.dark,
            themeMode = app.themeMode,
            onTheme = app::updateTheme,
            requestedShare = app.pendingScheduleShare,
            onConsumeShare = { app.pendingScheduleShare = null },
            appVersion = BuildConfig.VERSION_NAME,
            onShowToast = app::showNotice,
            onLogout = app::logout,
            onNavigateWeek = { app.tab = LiteTab.Schedule },
            resumeCount = app.resumeCount,
            foreground = foreground,
            classroomSummary = { ClassroomSummary(app) },
            classroomCourse = { slot ->
                val current = app.semesters.firstOrNull { it.isActive }?.id
                if (app.user == null || (current != null && current != app.selectedSemesterId)) null
                else findClassroomCourse(slot, app.courses)?.let { course -> { app.openCourse(course) } }
            },
            ) { campus ->
                CompositionLocalProvider(LocalCampusTimeMillis provides campus.timeMillis) {
                    CampusContent(app, campus, usst, rollcallRequest, requestedPage, onPageHandled, foreground, onNotificationRefresh)
                }
            }
        }
        // Keep one stable composition branch while login changes; swapping wrapper composables here
        // would discard ScheduleHost's in-flight offline rollcall and editor state.
        val bathScanner: top.nyqking.kb.ui.BathScanner = { accept, close ->
            androidx.compose.ui.window.Dialog(
                onDismissRequest = close,
                properties = androidx.compose.ui.window.DialogProperties(
                    usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
                    securePolicy = androidx.compose.ui.window.SecureFlagPolicy.SecureOn,
                ),
            ) {
                ScanScreen(app, ScanTarget.BathDevice, onDeviceCode = accept, onClose = close)
            }
        }
        androidx.compose.runtime.CompositionLocalProvider(top.nyqking.kb.ui.LocalBathScanner provides bathScanner) {
            ProvideZhuliWallet(walletAccess, hostContent)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class)
@Composable
private fun CampusContent(
    app: AppState,
    campus: SchedulePages,
    usst: Boolean,
    rollcallRequest: Int,
    requestedPage: LiteTab?,
    onPageHandled: () -> Unit,
    foreground: Boolean,
    onNotificationRefresh: () -> Unit,
) {
    val p = LocalLiteColors.current
    val tabs = DockPage.pages(usst)
    val windowWidth = LocalWindowInfo.current.containerSize.width
    val compactHeader = with(LocalDensity.current) { windowWidth.toDp() < 365.dp || fontScale > 1.15f }
    var reauth by remember(app.user, campus.cached) { mutableStateOf(false) }
    var afterSignIn by remember(app.site, campus.cached) { mutableStateOf<LiteTab?>(null) }
    val offline = app.user == null && campus.cached && usst
    val showHome = app.user != null || offline
    fun resumeAfterLogin(target: LiteTab) {
        afterSignIn = target
        if (app.restoreFailed) app.start() else reauth = true
    }
    LaunchedEffect(app.user, app.restoreFailed, app.sessionExpired) {
        val target = afterSignIn ?: return@LaunchedEffect
        if (app.user != null) {
            afterSignIn = null
            if (target == LiteTab.Rollcall) app.openRollcall() else app.tab = target
        } else if (app.restoreFailed || (app.sessionExpired && !reauth)) {
            afterSignIn = null
        }
    }
    LaunchedEffect(tabs, app.user, campus.cached) {
        if (tabs.none { app.tab in it }) app.tab = tabs.first().section
        if (offline && !app.tab.academic) app.tab = LiteTab.Today
    }
    val view = LocalView.current
    val window = LocalActivity.current?.window
    DisposableEffect(window, p.dark) {
        if (window != null) WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !p.dark
            isAppearanceLightNavigationBars = !p.dark
        }
        onDispose { }
    }
    var showSettings by remember(app.user) { mutableStateOf(false) }
    var showUpdateSourceDialog by remember(app.user) { mutableStateOf(false) }
    var showAttendance by remember(app.user) { mutableStateOf(false) }
    val messages by app.messages.inbox.collectAsState()

    // Even a tapped system notification must wait for the camera, cashier or an order.
    // The message list remains reachable when deliberately opened from settings.
    val deferTarget = app.messageTarget != 0L && (app.currentRoute is Route.ScanPage || campus.noticesHeld)
    LaunchedEffect(app.messageTarget, deferTarget) {
        if (app.messageTarget != null && !deferTarget) {
            showSettings = false
            showAttendance = false
            showUpdateSourceDialog = false
            campus.dismissForNavigation()
        }
    }

    LaunchedEffect(requestedPage, showHome) {
        if (requestedPage != null && showHome) {
            if (tabs.any { requestedPage in it }) {
                app.backStack = listOf(Route.Home)
                campus.dismissForNavigation()
                app.messageTarget = null
                showAttendance = false
                showSettings = false
                showUpdateSourceDialog = false
                reauth = false
                afterSignIn = null
                app.tab = requestedPage
                if (requestedPage == LiteTab.Tools) campus.openSelection()
            }
            onPageHandled()
        }
    }

    val navigation = remember { RollcallNavigation() }
    val updateVisible = app.showUpdateSheet && app.availableUpdate != null
    LaunchedEffect(rollcallRequest, app.user, updateVisible) {
        if (navigation.consume(rollcallRequest, app.user != null, updateVisible)) {
            app.messageTarget = null
            showSettings = false
            showAttendance = false
            showUpdateSourceDialog = false
            reauth = false
            afterSignIn = null
            app.openRollcall()
            onNotificationRefresh()
        }
    }

    BackHandler(enabled = app.backStack.size > 1) {
        app.pop()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(p.canvas)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
    ) {
        when {
            app.opening || (app.booting && !offline) || (!campus.ready && app.user == null) -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CampusMark(64.dp)
                        Spacer(Modifier.height(16.dp))
                        Text(stringResource(R.string.app_name), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = p.ink)
                        Spacer(Modifier.height(6.dp))
                        // 有缓存时这一页只停留一瞬，文字和进度条等确实要等了再出现。
                        var waiting by remember { mutableStateOf(false) }
                        LaunchedEffect(Unit) { delay(600); waiting = true }
                        Column(Modifier.alpha(if (waiting) 1f else 0f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("正在连接学校…", style = MaterialTheme.typography.bodyMedium, color = p.ink3)
                            Spacer(Modifier.height(18.dp))
                            LinearProgressIndicator(Modifier.width(64.dp).height(3.dp), color = p.primary, trackColor = p.cardAlt)
                        }
                    }
                }
            }

            app.restoreFailed && !offline -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        LiteIconView(LiteIcon.School, p.ink2, size = 36.dp)
                        Spacer(Modifier.height(16.dp))
                        Text("暂时无法验证学校会话", style = MaterialTheme.typography.titleMedium, color = p.ink)
                        Text("已保留登录信息，请检查网络后重试。", color = p.ink3)
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = app::start, modifier = Modifier.width(240.dp).height(44.dp)) { Text("重试") }
                        TextButton(onClick = app::logout) { Text("清除畅课会话并重新登录") }
                    }
                }
            }

            !showHome || reauth -> {
                LoginScreen(app, campus, reauth, onCancel = {
                    if (app.user == null) afterSignIn = null
                    reauth = false
                })
            }

            // 会话更新时连同转场中的旧页面、首页滚动位置和搜索条件一起丢弃。
            else -> key(app.browsing.session, app.user?.id, usst) {
                val browse = rememberHomeBrowseState()
                val homeState = rememberSaveableStateHolder()
                val selectedPage = tabs.indexOfFirst { requestedPage != null && requestedPage in it }
                    .takeIf { it >= 0 } ?: tabs.indexOfFirst { app.tab in it }.coerceAtLeast(0)
                val pagerState = rememberPagerState(
                    initialPage = selectedPage,
                    pageCount = { tabs.size },
                )
                // 点击、拖动和外部通知共用同一个 Pager 时钟，连续点按只保留最后一次目标。
                LaunchedEffect(selectedPage) {
                    if (selectedPage != pagerState.currentPage || pagerState.currentPageOffsetFraction != 0f) {
                        pagerState.animateScrollToPage(
                            page = selectedPage,
                            animationSpec = spring(dampingRatio = .92f, stiffness = 520f),
                        )
                    }
                }
                LaunchedEffect(pagerState) {
                    // 首帧只是初始位置，不是一次手势。不能把它写回并盖掉冷启动组件的指定目标。
                    // settledPage 可能先于惯性滚动结束变化。一起观察停止状态，否则刚滑完的下一次点击会回到旧页。
                    snapshotFlow { if (pagerState.isScrollInProgress) null else pagerState.currentPage }.drop(1).collect { page ->
                        if (page != null) app.tab = tabs[page].target(app.lastStudy)
                    }
                }

                val activeScan = app.currentRoute as? Route.ScanPage
                val unified = activeScan?.target == ScanTarget.Unified
                val baseRoute = if (activeScan != null) {
                    app.backStack.dropLast(1).lastOrNull() ?: Route.Home
                } else {
                    app.currentRoute
                }
                var lastScanTarget by remember { mutableStateOf<ScanTarget>(ScanTarget.Smart) }
                if (activeScan != null && !unified) {
                    lastScanTarget = activeScan.target
                }

                // 全页面弹簧视差前进/返回转场动画（扫码页以叠加浮层切换，避免底层首页卸载重建闪烁）
                val clip = remember { CourseCoverClip() }
                val visibleCourses = rememberVisibleCourses(browse.courses(browse.grid), clip)
                val pagerOnCourses by remember(pagerState, tabs) {
                    derivedStateOf {
                        !pagerState.isScrollInProgress && app.tab == LiteTab.Courses &&
                            LiteTab.Courses in tabs[pagerState.settledPage] && pagerState.currentPageOffsetFraction == 0f
                    }
                }
                SharedTransitionLayout(Modifier.onPlaced { clip.root = it }) {
                    val sharedScope = this
                    AnimatedContent(
                        targetState = baseRoute,
                        transitionSpec = {
                            val slideSpec = spring<IntOffset>(dampingRatio = 0.86f, stiffness = 420f)
                            if (app.navigatingBack) {
                                (slideInHorizontally(slideSpec) { -it / 6 } +
                                    scaleIn(initialScale = 0.96f, animationSpec = spring(0.86f, 420f)) +
                                    fadeIn(tween(200)))
                                    .togetherWith(
                                        slideOutHorizontally(tween(220)) { it / 3 } +
                                            scaleOut(targetScale = 0.97f, animationSpec = tween(200)) +
                                            fadeOut(tween(170)),
                                    )
                            } else {
                                (slideInHorizontally(slideSpec) { it / 3 } +
                                    scaleIn(initialScale = 0.97f, animationSpec = spring(0.86f, 420f)) +
                                    fadeIn(tween(200)))
                                    .togetherWith(
                                        slideOutHorizontally(tween(220)) { -it / 6 } +
                                            scaleOut(targetScale = 0.96f, animationSpec = tween(200)) +
                                            fadeOut(tween(170)),
                                    )
                            }
                        },
                        label = "route_transition",
                    ) { route ->
                        val coverTransition = CourseCoverTransition(
                            sharedScope, this, clip, visibleCourses, app.tab, pagerOnCourses,
                            browse.grid, (route as? Route.CoursePage)?.originGrid,
                        )
                        CompositionLocalProvider(LocalCoverTransition provides coverTransition) {
                            when (route) {
                                Route.Home -> homeState.SaveableStateProvider("home") {
                                    val liveCount = app.rollcalls.count {
                                        Fmt.attendanceBucket(it) == Fmt.AttendanceBucket.IN_PROGRESS
                                    }
                                    HomeSurface { capture ->
                                        val scrolled by remember(browse) {
                                            derivedStateOf {
                                                when (app.tab) {
                                                    LiteTab.Rollcall -> browse.attendance.canScrollBackward
                                                    LiteTab.Tasks -> browse.tasks.canScrollBackward
                                                    LiteTab.Courses -> browse.courses(browse.grid).canScrollBackward
                                                    else -> false
                                                }
                                            }
                                        }
                                        // 全屏左右跟手滑动切页 + 景深微缩放，与底部悬浮 Dock 1:1 联动
                                        HorizontalPager(
                                            state = pagerState,
                                            beyondViewportPageCount = 1,
                                            userScrollEnabled = !campus.editing && activeScan == null,
                                            key = { tabs[it].name },
                                            modifier = capture.fillMaxSize().then(
                                                if (unified) Modifier.clearAndSetSemantics {} else Modifier,
                                            ),
                                        ) { page ->
                                            val tab = tabs[page].target(app.lastStudy)
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .then(if (pagerState.settledPage == page) Modifier else Modifier.clearAndSetSemantics {})
                                                    .graphicsLayer {
                                                        val distance = abs(pagerState.currentPage - page + pagerState.currentPageOffsetFraction)
                                                            .coerceIn(0f, 1f)
                                                        val s = 1f - 0.025f * distance
                                                        scaleX = s
                                                        scaleY = s
                                                        alpha = 1f - 0.14f * distance
                                                    },
                                            ) {
                                                when {
                                                    tab.academic -> {
                                                        Box(
                                                            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                                                                .padding(top = LiteSize.bar, bottom = LiteSize.dock + 20.dp),
                                                        ) {
                                                            when (tab) {
                                                                LiteTab.Today -> campus.today()
                                                                LiteTab.Schedule -> campus.week()
                                                                else -> campus.tools { resumeAfterLogin(LiteTab.Tools) }
                                                            }
                                                        }
                                                    }
                                                    offline -> OfflineClassroom(tab, app.restoreFailed) { resumeAfterLogin(tab) }
                                                    tab == LiteTab.Rollcall -> RollcallScreen(app, browse.attendance)
                                                    tab == LiteTab.Tasks -> TasksScreen(app, browse)
                                                    else -> CoursesScreen(app, browse)
                                                }
                                            }
                                        }
                                        val shownPage = if (pagerState.isScrollInProgress && pagerState.targetPage == selectedPage) {
                                            tabs[selectedPage]
                                        } else tabs[pagerState.currentPage]
                                        val shownTab = shownPage.target(app.lastStudy)
                                        if (!unified) GlassTopBar(
                                            modifier = Modifier.trackCoverBar(clip.homeBar),
                                            title = shownTab.label,
                                            headingContent = if (shownPage == DockPage.Study) {
                                                { StudySwitcher(app.lastStudy) { app.tab = it } }
                                            } else null,
                                            animateHeading = true,
                                            scrolled = scrolled,
                                            status = when {
                                                offline -> null
                                                shownTab.academic -> if (campus.syncing || campus.error != null) p.amberFill else p.ok
                                                app.rollcallError != null || app.loadingCore || app.loadingRollcalls -> p.amberFill
                                                else -> p.ok
                                            },
                                            subtitle = when {
                                                shownTab == LiteTab.Today -> if (compactHeader) campus.date.substringBefore(' ')
                                                    else "${campus.date} · ${campus.summary.substringBefore(" · ")}"
                                                shownTab == LiteTab.Schedule -> when {
                                                    campus.syncing -> "正在同步教务数据"
                                                    campus.demo -> "本机演示"
                                                    campus.error != null -> "同步未完成"
                                                    campus.cached -> "周课表 · 已缓存"
                                                    else -> "教务数据待同步"
                                                }
                                                shownTab == LiteTab.Tools -> when {
                                                    campus.syncing -> "正在同步教务数据"
                                                    campus.error != null -> "教务同步未完成"
                                                    offline && !campus.demo -> "离线 · 校园工具"
                                                    campus.demo -> "校园工具 · 本机演示"
                                                    else -> "宿舍与教务工具"
                                                }
                                                offline -> "离线模式"
                                                else -> "${app.user?.name.orEmpty()} · 直连学校"
                                            },
                                            actions = {
                                                if (shownTab == LiteTab.Today && campus.cached) {
                                                    GlassIconButton(
                                                        icon = LiteIcon.Bell,
                                                        label = if (campus.remindersEnabled) "上课提醒已开启" else "上课提醒未开启",
                                                        tint = if (campus.remindersEnabled) p.accent else p.ink,
                                                        onClick = campus.reminders,
                                                    )
                                                }
                                                // The campus dock already has a scan button on every page.
                                                if (!offline && !usst && !shownTab.academic) {
                                                    GlassIconButton(icon = LiteIcon.Scan, onClick = { app.openScan(ScanTarget.Smart) })
                                                }
                                                if (!offline && !campus.editing) {
                                                    GlassIconButton(
                                                        icon = LiteIcon.Refresh,
                                                        label = if (shownTab == LiteTab.Tools) "刷新教务数据" else "刷新",
                                                        spinning = if (shownTab.academic) campus.syncing else app.loadingCore || app.loadingRollcalls,
                                                        onClick = {
                                                            if (shownTab.academic) campus.refresh()
                                                            if (!shownTab.academic || shownTab == LiteTab.Today) {
                                                                app.refreshAll(userInitiated = true)
                                                            }
                                                        },
                                                    )
                                                }
                                                if (usst && (!campus.editing || liveCount > 0)) {
                                                    RollcallShortcut(if (offline) 0 else liveCount, compactHeader) {
                                                        if (offline) resumeAfterLogin(LiteTab.Rollcall) else app.openRollcall()
                                                    }
                                                }
                                                if (!campus.editing) Box(contentAlignment = Alignment.TopEnd) {
                                                    GlassIconButton(
                                                        icon = LiteIcon.Settings,
                                                        onClick = { showSettings = true },
                                                    )
                                                    if (app.availableUpdate != null || messages.unread.isNotEmpty()) {
                                                        Box(
                                                            modifier = Modifier
                                                                .offset(x = (-6).dp, y = 6.dp)
                                                                .size(8.dp)
                                                                .clip(CircleShape)
                                                                .background(p.accent),
                                                        )
                                                    }
                                                }
                                            },
                                        )

                                        fun leaveScanner(page: DockPage?) {
                                            if (!unified || app.currentRoute !== activeScan) return
                                            if (page != null) {
                                                pagerState.requestScrollToPage(tabs.indexOf(page))
                                                app.tab = page.target(app.lastStudy)
                                            }
                                            app.pop()
                                        }
                                        val pagerProgress = pagerState.currentPage + pagerState.currentPageOffsetFraction
                                        val dock: @Composable BoxScope.((DockPage?) -> Unit) -> Unit = { leave ->
                                            LiquidGlassDock(
                                                selected = if (unified) DockItem.Scan else shownPage,
                                                tabs = DockPage.dock(usst),
                                                liveRollcallCount = liveCount,
                                                todoCount = if (offline) 0 else app.todos.size,
                                                externalProgress = if (unified) 2f else DockPage.progress(pagerProgress, usst),
                                                onSelect = { item ->
                                                    when (item) {
                                                        DockItem.Scan -> if (!pagerState.isScrollInProgress &&
                                                            pagerState.currentPage == selectedPage && foreground &&
                                                            !campus.hasOverlay && !updateVisible && app.currentRoute == Route.Home
                                                        ) app.openScan(ScanTarget.Unified)
                                                        is DockPage -> if (unified) leave(item)
                                                            else app.tab = item.target(app.lastStudy)
                                                    }
                                                },
                                                modifier = Modifier.align(Alignment.BottomCenter).trackCoverBar(clip.dock),
                                            )
                                        }
                                        if (unified) {
                                            UnifiedScanPage(
                                                app = app, foreground = foreground && !updateVisible && !campus.hasOverlay &&
                                                    !pagerState.isScrollInProgress && app.currentRoute === activeScan,
                                                onLeave = ::leaveScanner, dock = dock,
                                            )
                                        } else if (!campus.editing) dock(::leaveScanner)
                                    }
                                }

                                Route.RollcallPage -> InteractiveSwipeBackContainer(onBack = { app.pop() }) {
                                    LaunchedEffect(rollcallRequest) { browse.attendance.scrollToItem(0) }
                                    HomeSurface { capture ->
                                        Box(capture.fillMaxSize()) { RollcallScreen(app, browse.attendance, hasDock = false) }
                                        GlassTopBar(
                                            title = "课堂签到",
                                            onBack = { app.pop() },
                                            scrolled = browse.attendance.canScrollBackward,
                                        ) {
                                            GlassIconButton(LiteIcon.Scan, { app.openScan(ScanTarget.Smart) })
                                            GlassIconButton(LiteIcon.Refresh, { app.loadRollcalls() }, spinning = app.loadingRollcalls)
                                            if (app.watch != null) GlassIconButton(
                                                LiteIcon.Bell, { showAttendance = true }, label = "签到提醒",
                                            )
                                        }
                                    }
                                }

                                is Route.CoursePage -> {
                                    InteractiveSwipeBackContainer(onBack = { app.pop() }) {
                                        CourseDetailScreen(app, route.course) { app.pop() }
                                    }
                                }

                                is Route.ActivityPage -> {
                                    InteractiveSwipeBackContainer(onBack = { app.pop() }) {
                                        ActivityDetailScreen(
                                            app = app,
                                            activityId = route.activityId,
                                            courseId = route.courseId,
                                            courseName = route.courseName,
                                            initialActivity = route.initial,
                                            onBack = { app.pop() },
                                        )
                                    }
                                }

                                is Route.BulletinPage -> {
                                    InteractiveSwipeBackContainer(onBack = { app.pop() }) {
                                        BulletinDetailScreen(app, route.bulletin) { app.pop() }
                                    }
                                }

                                is Route.ForumCategoryPage -> {
                                    InteractiveSwipeBackContainer(onBack = { app.pop() }) {
                                        ForumCategoryScreen(
                                            app = app,
                                            courseId = route.courseId,
                                            courseName = route.courseName,
                                            category = route.category,
                                            onBack = { app.pop() },
                                        )
                                    }
                                }

                                is Route.TopicDetailPage -> {
                                    InteractiveSwipeBackContainer(onBack = { app.pop() }) {
                                        TopicDetailScreen(
                                            app = app,
                                            courseId = route.courseId,
                                            courseName = route.courseName,
                                            initialTopic = route.topic,
                                            onBack = { app.pop() },
                                        )
                                    }
                                }

                                is Route.WebPortalPage -> {
                                    InteractiveSwipeBackContainer(onBack = { app.pop() }) {
                                        WebPortalScreen(
                                            app = app,
                                            title = route.title,
                                            subtitle = route.subtitle,
                                            url = route.url,
                                            onBack = { app.pop() },
                                        )
                                    }
                                }

                                is Route.ScanPage -> Unit
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = activeScan != null && !unified,
                    enter = fadeIn(tween(200)) + slideInVertically(
                        spring(dampingRatio = 0.88f, stiffness = 420f),
                    ) { it / 10 },
                    exit = fadeOut(tween(180)) + slideOutVertically(tween(180)) { it / 10 },
                ) {
                    ScanScreen(app, lastScanTarget, active = activeScan != null && !unified && foreground && !updateVisible) {
                        if (app.currentRoute === activeScan) app.pop()
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = app.notice != null,
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 64.dp, start = 20.dp, end = 20.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color(0xE0111827),
                shadowElevation = 6.dp,
            ) {
                Text(
                    text = app.notice.orEmpty(),
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                )
            }
        }
    }

    if (showAttendance) app.watch?.let { watch ->
        ModalBottomSheet(
            onDismissRequest = { showAttendance = false },
            containerColor = p.raised,
            scrimColor = p.scrim,
        ) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp)) {
                Text("签到提醒", style = MaterialTheme.typography.titleLarge, color = p.ink)
                Spacer(Modifier.height(12.dp))
                AttendanceSettings(watch)
            }
        }
    }

    if (showSettings) {
        ModalBottomSheet(
            onDismissRequest = { showSettings = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = p.raised,
            scrimColor = p.scrim,
            shape = RoundedCornerShape(topStart = LiteSize.sheet, topEnd = LiteSize.sheet),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text("设置与账号", style = MaterialTheme.typography.titleLarge, color = p.ink)
                Surface(shape = RoundedCornerShape(16.dp), color = p.cardAlt) {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CampusMark(44.dp)
                        Column(Modifier.weight(1f)) {
                            Text(
                                when {
                                    campus.demo -> "演示数据"
                                    offline -> "离线模式"
                                    else -> SchoolSession.salutation(app.user, app.store.userId, campus.studentName)
                                },
                                color = p.ink, style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                if (usst) "上海理工大学 · ${campus.summary}" else app.store.baseUrl,
                                color = p.ink3, style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                if (offline && !campus.demo) {
                    Button(onClick = { showSettings = false; reauth = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("学校统一登录")
                    }
                }
                NoticeSettingsRow(messages) {
                    showSettings = false
                    app.messageTarget = 0L
                }
                if (usst) campus.settings { showSettings = false }
                else top.nyqking.kb.ui.AuthorCard()
                app.watch?.let {
                    Text("签到提醒", style = MaterialTheme.typography.titleSmall, color = p.ink)
                    AttendanceSettings(it)
                }
                if (!offline) AccountDiagnostics(app)

                Text("外观主题", style = MaterialTheme.typography.titleSmall, color = p.ink)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf("auto" to "系统", "light" to "浅色", "dark" to "深色", "oled" to "纯黑").forEach { (mode, label) ->
                        val selected = app.themeMode == mode
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) p.primary else p.cardAlt)
                                .springClickable { app.updateTheme(mode) }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                color = if (selected) p.onPrimary else p.ink2,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = p.cardAlt,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${stringResource(R.string.app_name)} v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = p.ink,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = app.lastUpdateStatus ?: "点击检查最新版",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (app.availableUpdate != null) p.accent else p.ink3,
                                )
                            }
                            if (app.availableUpdate != null) {
                                GlassBadge("有新版", p.accent, p.accentSoft)
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1.3f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(p.primary)
                                    .springClickable(enabled = !app.checkingUpdate) {
                                        if (app.availableUpdate != null) {
                                            showSettings = false
                                            app.showUpdateSheet = true
                                        } else {
                                            app.checkUpdate(silent = false)
                                        }
                                    }
                                    .padding(vertical = 9.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (app.checkingUpdate) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(13.dp),
                                            strokeWidth = 1.7.dp,
                                            color = p.onPrimary,
                                        )
                                        Spacer(Modifier.width(6.dp))
                                    }
                                    Text(
                                        text = when {
                                            app.checkingUpdate -> "检查中…"
                                            app.availableUpdate != null -> "升级 v${app.availableUpdate!!.versionName}"
                                            else -> "检查最新版"
                                        },
                                        color = p.onPrimary,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = p.card,
                                modifier = Modifier
                                    .weight(1f)
                                    .springClickable { showUpdateSourceDialog = true },
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 9.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "更新源设置",
                                        color = p.ink2,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                        }
                    }
                }

                OutlinedButton(
                    onClick = {
                        showSettings = false
                        if (usst) campus.confirmLogout() else app.logout()
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Text(if (campus.demo) "退出演示" else "退出学校账号", color = p.amber, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(6.dp))
            }
        }
    }

    if (showUpdateSourceDialog) {
        UpdateSourceDialog(
            currentUrl = app.updateUrl,
            onDismiss = { showUpdateSourceDialog = false },
            onSave = { nextUrl ->
                app.updateSourceUrl(nextUrl)
                showUpdateSourceDialog = false
                app.checkUpdate(silent = false)
            },
        )
    }

    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    ForegroundNotice(
        app.messages, messages, foreground,
        allowed = lifecycleState == Lifecycle.State.RESUMED && showHome && !app.booting && !reauth &&
            app.currentRoute == Route.Home && app.tab != LiteTab.Rollcall && !campus.noticesHeld &&
            !campus.hasOverlay && !showSettings && !showUpdateSourceDialog && !showAttendance &&
            !updateVisible && requestedPage == null && app.pendingScheduleShare == null && app.messageTarget == null,
    ) { app.messageTarget = it }

    app.messageTarget?.takeUnless { deferTarget }?.let { target ->
        NoticeDialog(app.messages, target, app.resumeCount, onDismiss = { app.messageTarget = null })
    }

    val pendingUpdate = app.availableUpdate
    if (app.showUpdateSheet && pendingUpdate != null) {
        UpdateModalSheet(
            app = app,
            info = pendingUpdate,
            onDismiss = { app.showUpdateSheet = false },
        )
    }
}


// The welcome artwork and the camera are always dark, even with a light app theme.
@Composable
internal fun ImmersiveBars() {
    val window = LocalActivity.current?.window ?: return
    val view = LocalView.current
    val dark = LocalLiteColors.current.dark
    DisposableEffect(window, dark) {
        val bars = WindowCompat.getInsetsController(window, view)
        bars.isAppearanceLightStatusBars = false
        bars.isAppearanceLightNavigationBars = false
        onDispose {
            bars.isAppearanceLightStatusBars = !dark
            bars.isAppearanceLightNavigationBars = !dark
        }
    }
}
