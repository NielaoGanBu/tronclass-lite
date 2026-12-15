package top.nyqking.tronclasslite.ui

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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import top.nyqking.tronclasslite.BuildConfig
import top.nyqking.tronclasslite.data.AccountPreferences
import top.nyqking.tronclasslite.data.CourseDisplay
import top.nyqking.tronclasslite.data.ActivityItem
import top.nyqking.tronclasslite.data.AppUpdateInfo
import top.nyqking.tronclasslite.data.AppUpdater
import top.nyqking.tronclasslite.data.BulletinHistory
import top.nyqking.tronclasslite.data.BulletinItem
import top.nyqking.tronclasslite.data.Course
import top.nyqking.tronclasslite.data.CourseTonePreferences
import top.nyqking.tronclasslite.data.CourseTones
import top.nyqking.tronclasslite.data.Fmt
import top.nyqking.tronclasslite.data.ForumCategoryItem
import top.nyqking.tronclasslite.data.ForumTopicItem
import top.nyqking.tronclasslite.data.HomeRefresh
import top.nyqking.tronclasslite.data.HomeSnapshot
import top.nyqking.tronclasslite.data.RollcallItem
import top.nyqking.tronclasslite.RollcallWatch
import top.nyqking.tronclasslite.data.SessionExpiredException
import top.nyqking.tronclasslite.data.Store
import top.nyqking.tronclasslite.data.ShareCopies
import java.io.File
import top.nyqking.tronclasslite.data.TronClassApi
import top.nyqking.tronclasslite.data.UpdateCheckResult
import top.nyqking.tronclasslite.data.UserInfo
import top.nyqking.tronclasslite.data.refreshError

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
    data object Smart : ScanTarget
    data class RollcallQr(val rollcallId: Long, val courseName: String) : ScanTarget
}

class AppState(val store: Store) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val api = TronClassApi(store)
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
    var user by mutableStateOf<UserInfo?>(null)
    var sessionExpired by mutableStateOf(false)
    var restoreFailed by mutableStateOf(false)
    var themeMode by mutableStateOf(store.themeMode)

    var tab by mutableStateOf(LiteTab.Rollcall)
    var backStack by mutableStateOf<List<Route>>(listOf(Route.Home))
    var navigatingBack by mutableStateOf(false)

    private var home by mutableStateOf(HomeSnapshot())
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
        onState = { home = it },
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
            restoreFailed = false
            try {
                val expected = store.expectedUser() ?: return@launch
                store.sessionEpoch.requireCurrent(ticket)
                val verified = api.verifySession(expected)
                activateAccount(ticket, verified, null)
                refreshAll()
            } catch (e: CancellationException) {
                throw e
            } catch (_: SessionExpiredException) {
                if (ticket == store.sessionEpoch.capture()) handleExpired()
            } catch (_: Exception) {
                // 保留待校验的绑定。网络恢复前不显示任何私有数据，也不自动打开登录页。
                if (ticket == store.sessionEpoch.capture()) restoreFailed = true
            } finally {
                booting = false
            }
        }
    }

    private fun activateAccount(ticket: Long, info: UserInfo, sealed: String?) {
        store.activate(ticket, info.id, sealed)
        watch = RollcallWatch.attach(store).also {
            it.onExpired = ::handleExpired
            it.foreground = foreground
        }
        account = store.accountPreferences().also {
            display = it.courses()
            readBulletins = it.history()
        }
        val prefs = store.courseTonePreferences()
        tonePreferences = prefs
        courseTones = prefs.load()
        user = info
    }

    fun onAuthenticated(ticket: Long, info: UserInfo, sealed: String?) {
        activateAccount(ticket, info, sealed)
        sessionExpired = false
        backStack = listOf(Route.Home)
        tab = LiteTab.Rollcall
        showNotice(if (sealed == null) "设备安全存储不可用，下次需重新登录" else "欢迎回来，${info.name}")
        refreshAll()
    }

    fun logout() = clearAccount(expired = false)

    private fun clearAccount(expired: Boolean) {
        RollcallWatch.clear(store.application)
        watch?.onExpired = null
        watch = null
        homeRefresh.clear()
        resetRollcalls()
        store.clearSession()
        readBulletins = BulletinHistory()
        account = null
        display = CourseDisplay()
        tonePreferences = null
        courseTones = CourseTones()
        user = null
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

    fun jumpToRollcallTab() {
        navigatingBack = true
        backStack = listOf(Route.Home)
        tab = LiteTab.Rollcall
        loadRollcalls(quiet = false)
    }

    fun openScan(target: ScanTarget) = push(Route.ScanPage(target))

    /**
     * 刷新学期、课程、待办与点名。[userInitiated] 为 true（顶栏 / 页面上的刷新按钮）时点名刷新会做逐课兜底扫描，
     * 启动、登录等非主动场景保持静默刷新语义。
     */
    fun refreshAll(userInitiated: Boolean = false) {
        if (user != null) homeRefresh.refresh(userInitiated)
    }

    fun switchSemester(semId: Long) {
        if (user != null) homeRefresh.switchSemester(semId)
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
        if (user != null) loadRollcalls(quiet = true)
    }

    fun handleExpired() = clearAccount(expired = true)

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
fun TronClassLiteRoot(store: Store, rollcallRequest: Int = 0) {
    val app = remember { AppState(store) }
    val rootScope = rememberCoroutineScope()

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

    TronClassLiteTheme(themeMode = app.themeMode, courseTones = app.courseTones) {
        val p = LocalLiteColors.current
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

        val navigation = remember { RollcallNavigation() }
        val updateVisible = app.showUpdateSheet && app.availableUpdate != null
        LaunchedEffect(rollcallRequest, app.user, updateVisible) {
            if (navigation.consume(rollcallRequest, app.user != null, updateVisible)) {
                showSettings = false
                showUpdateSourceDialog = false
                app.jumpToRollcallTab()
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
                app.booting -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(56.dp).background(Color(0xFF1F3B6E), RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
                                LiteIconView(LiteIcon.Book, Color.White, size = 28.dp)
                            }
                            Spacer(Modifier.height(16.dp))
                            Text("畅课 Lite", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = p.ink)
                            Spacer(Modifier.height(6.dp))
                            Text("正在校验学校会话…", style = MaterialTheme.typography.bodyMedium, color = p.ink3)
                            Spacer(Modifier.height(18.dp))
                            LinearProgressIndicator(Modifier.width(64.dp).height(3.dp), color = p.primary, trackColor = p.cardAlt)
                        }
                    }
                }

                app.restoreFailed -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            LiteIconView(LiteIcon.School, p.ink2, size = 36.dp)
                            Spacer(Modifier.height(16.dp))
                            Text("暂时无法验证学校会话", style = MaterialTheme.typography.titleMedium, color = p.ink)
                            Text("已保留登录信息，请检查网络后重试。", color = p.ink3)
                            Spacer(Modifier.height(16.dp))
                            Button(onClick = app::start, modifier = Modifier.width(240.dp).height(44.dp)) { Text("重试") }
                            TextButton(onClick = app::logout) { Text("清除并重新登录") }
                        }
                    }
                }

                app.user == null -> {
                    LoginScreen(app)
                }

                // 会话更新时连同转场中的旧页面、首页滚动位置和搜索条件一起丢弃。
                else -> key(app.browsing.session, app.user?.id) {
                    val browse = rememberHomeBrowseState()
                    val pagerState = rememberPagerState(
                        initialPage = app.tab.ordinal,
                        pageCount = { LiteTab.entries.size },
                    )

                    LaunchedEffect(app.tab) {
                        if (pagerState.currentPage != app.tab.ordinal && !pagerState.isScrollInProgress) {
                            pagerState.animateScrollToPage(
                                page = app.tab.ordinal,
                                animationSpec = spring(dampingRatio = 0.74f, stiffness = 360f),
                            )
                        }
                    }

                    LaunchedEffect(pagerState.settledPage) {
                        val settled = LiteTab.entries.getOrNull(pagerState.settledPage)
                        if (settled != null && app.tab != settled) {
                            app.tab = settled
                        }
                    }

                    val activeScan = app.currentRoute as? Route.ScanPage
                    val baseRoute = if (activeScan != null) {
                        app.backStack.dropLast(1).lastOrNull() ?: Route.Home
                    } else {
                        app.currentRoute
                    }
                    var lastScanTarget by remember { mutableStateOf<ScanTarget>(ScanTarget.Smart) }
                    if (activeScan != null) {
                        lastScanTarget = activeScan.target
                    }

                    // 全页面弹簧视差前进/返回转场动画（扫码页以叠加浮层切换，避免底层首页卸载重建闪烁）
                    val clip = remember { CourseCoverClip() }
                    val visibleCourses = rememberVisibleCourses(browse.courses(browse.grid), clip)
                    val pagerOnCourses by remember(pagerState) {
                        derivedStateOf {
                            !pagerState.isScrollInProgress && pagerState.settledPage == LiteTab.Courses.ordinal &&
                                pagerState.currentPage == LiteTab.Courses.ordinal && pagerState.currentPageOffsetFraction == 0f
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
                                    Route.Home -> {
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
                                                    }
                                                }
                                            }
                                            // 全屏左右跟手滑动切页 + 景深微缩放，与底部悬浮 Dock 1:1 联动
                                            HorizontalPager(
                                                state = pagerState,
                                                beyondViewportPageCount = 1,
                                                modifier = capture.fillMaxSize(),
                                            ) { page ->
                                                val pageOffset = abs(
                                                    (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction,
                                                ).coerceIn(0f, 1f)
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .graphicsLayer {
                                                            val s = 1f - 0.032f * pageOffset
                                                            scaleX = s
                                                            scaleY = s
                                                            alpha = 1f - 0.14f * pageOffset
                                                        },
                                                ) {
                                                    when (LiteTab.entries[page]) {
                                                        LiteTab.Rollcall -> RollcallScreen(app, browse.attendance)
                                                        LiteTab.Tasks -> TasksScreen(app, browse)
                                                        LiteTab.Courses -> CoursesScreen(app, browse)
                                                    }
                                                }
                                            }
                                            GlassTopBar(
                                                modifier = Modifier.trackCoverBar(clip.homeBar),
                                                title = app.tab.label,
                                                scrolled = scrolled,
                                                status = when {
                                                    app.rollcallError != null -> p.amberFill
                                                    app.loadingCore || app.loadingRollcalls -> p.amberFill
                                                    else -> p.ok
                                                },
                                                subtitle = "${app.user?.name.orEmpty()} · 直连学校",
                                                actions = {
                                                    GlassIconButton(
                                                        icon = LiteIcon.Scan,
                                                        onClick = { app.openScan(ScanTarget.Smart) },
                                                    )
                                                    GlassIconButton(
                                                        icon = LiteIcon.Refresh,
                                                        spinning = app.loadingCore || app.loadingRollcalls,
                                                        onClick = { app.refreshAll(userInitiated = true) },
                                                    )
                                                    Box(contentAlignment = Alignment.TopEnd) {
                                                        GlassIconButton(
                                                            icon = LiteIcon.Settings,
                                                            onClick = { showSettings = true },
                                                        )
                                                        if (app.availableUpdate != null) {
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

                                            val pagerProgress = pagerState.currentPage + pagerState.currentPageOffsetFraction
                                            LiquidGlassDock(
                                                selected = app.tab,
                                                liveRollcallCount = liveCount,
                                                todoCount = app.todos.size,
                                                externalProgress = pagerProgress,
                                                onSelect = { nextTab ->
                                                    app.tab = nextTab
                                                    rootScope.launch {
                                                        pagerState.animateScrollToPage(
                                                            page = nextTab.ordinal,
                                                            animationSpec = spring(dampingRatio = 0.74f, stiffness = 360f),
                                                        )
                                                    }
                                                },
                                                modifier = Modifier.align(Alignment.BottomCenter).trackCoverBar(clip.dock),
                                            )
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
                        visible = activeScan != null,
                        enter = fadeIn(tween(200)) + slideInVertically(
                            spring(dampingRatio = 0.88f, stiffness = 420f),
                        ) { it / 10 },
                        exit = fadeOut(tween(180)) + slideOutVertically(tween(180)) { it / 10 },
                    ) {
                        ScanScreen(app, lastScanTarget) { app.pop() }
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
                    Surface(shape = RoundedCornerShape(14.dp), color = p.cardAlt) {
                        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
                            Text("当前用户：${app.user?.name.orEmpty()}（ID ${app.user?.id ?: 0}）", color = p.ink, style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.height(4.dp))
                            Text("直连地址：${app.store.baseUrl}", color = p.ink3, style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    app.watch?.let { AttendanceSettings(it) }
                    AccountDiagnostics(app)

                    Text("外观主题", style = MaterialTheme.typography.titleSmall, color = p.ink)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf("auto" to "跟随系统", "light" to "浅色", "dark" to "深色").forEach { (mode, label) ->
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
                                        text = "畅课 Lite v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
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
                            app.logout()
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) {
                        Text("退出当前学校账号", color = p.amber, fontWeight = FontWeight.SemiBold)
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

        val pendingUpdate = app.availableUpdate
        if (app.showUpdateSheet && pendingUpdate != null) {
            UpdateModalSheet(
                app = app,
                info = pendingUpdate,
                onDismiss = { app.showUpdateSheet = false },
            )
        }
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
