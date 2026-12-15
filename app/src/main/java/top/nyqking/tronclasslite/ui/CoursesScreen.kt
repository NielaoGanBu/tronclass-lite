package top.nyqking.tronclasslite.ui

import android.content.Context
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import kotlin.math.roundToInt
import top.nyqking.tronclasslite.data.ActivityItem
import top.nyqking.tronclasslite.data.Course
import top.nyqking.tronclasslite.data.CourseHubData
import top.nyqking.tronclasslite.data.ExamItem
import top.nyqking.tronclasslite.data.Fmt
import top.nyqking.tronclasslite.data.ForumCategoryItem
import top.nyqking.tronclasslite.data.InteractionItem
import top.nyqking.tronclasslite.data.QuestionnaireItem
import top.nyqking.tronclasslite.data.RollcallItem

@Composable
internal fun rememberHomeBrowseState(): HomeBrowseState {
    val context = LocalContext.current
    return remember(context) {
        val prefs = context.getSharedPreferences("course_view", Context.MODE_PRIVATE)
        HomeBrowseState(prefs.getBoolean("grid", false)) { next ->
            prefs.edit { putBoolean("grid", next) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class)
@Composable
internal fun CoursesScreen(app: AppState, browse: HomeBrowseState) {
    val p = LocalLiteColors.current
    var choosingTone by remember { mutableStateOf<Course?>(null) }
    choosingTone?.let { course ->
        CourseToneSheet(app, course) { choosingTone = null }
    }
    var showSemMenu by remember { mutableStateOf(false) }
    val grid = browse.grid
    var query by browse::courseQuery
    val all = app.courses
    val display = app.display
    val (courses, hidden) = remember(all, query, display) {
        val term = query.trim()
        display.arrange(all.filter { course ->
            course.name.contains(term, true) || course.fullName.contains(term, true) ||
                course.code.contains(term, true) || course.instructors.any { it.contains(term, true) }
        })
    }
    val currentSem = app.semesters.firstOrNull { it.id == app.selectedSemesterId }
    val motion = remember { CourseLayoutMotion(grid) }
    LaunchedEffect(grid) { motion.select(grid) }
    val tiles = motion.grid
    val transition = LocalCoverTransition.current
    val pull = rememberPullToRefreshState()
    val padding = homePadding()
    val refreshing = app.loadingCourses && all.isNotEmpty()
    val minCover = maxOf(136.dp, with(LocalDensity.current) { 112.sp.toDp() })
    val spacing = if (tiles) 12.dp else 8.dp
    LiteElasticOverscrollBox(Modifier.fillMaxSize()) {
        PullToRefreshBox(
            isRefreshing = refreshing, state = pull,
            onRefresh = { app.refreshAll(userInitiated = true) },
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pull, isRefreshing = refreshing,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = padding.calculateTopPadding()),
                    containerColor = p.raised, color = p.primary,
                )
            },
        ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val columns = if (!tiles) 1 else ((maxWidth - LiteSize.page * 2 + spacing) / (minCover + spacing))
                    .toInt().coerceAtLeast(1)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns), state = browse.courses(tiles), modifier = Modifier.fillMaxSize(),
                    contentPadding = padding, horizontalArrangement = Arrangement.spacedBy(spacing),
                    verticalArrangement = Arrangement.spacedBy(LiteSize.gap),
                ) {
                    item("controls", span = { GridItemSpan(maxLineSpan) }) {
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(Modifier.weight(1f)) {
                                if (app.semesters.isNotEmpty()) {
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = p.card,
                                        modifier = Modifier.widthIn(max = 220.dp).springClickable { showSemMenu = true },
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                modifier = Modifier.weight(1f, fill = false),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                text = currentSem?.name ?: "全部学期",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = p.ink,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            val angle by animateFloatAsState(if (showSemMenu) 180f else 0f, tween(200), label = "term")
                                            LiteIconView(LiteIcon.ChevronDown, p.ink2, size = 14.dp, modifier = Modifier.graphicsLayer { rotationZ = angle })
                                        }
                                    }
                                    DropdownMenu(
                                        expanded = showSemMenu,
                                        containerColor = p.raised,
                                        shape = RoundedCornerShape(16.dp),
                                        onDismissRequest = { showSemMenu = false },
                                    ) {
                                        app.semesters.forEach { sem ->
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        sem.name,
                                                        fontWeight = if (sem.id == app.selectedSemesterId) FontWeight.Bold else FontWeight.Normal,
                                                        color = if (sem.id == app.selectedSemesterId) p.primary else p.ink,
                                                    )
                                                },
                                                trailingIcon = {
                                                    if (sem.id == app.selectedSemesterId) LiteIconView(LiteIcon.Check, p.primary, size = 16.dp)
                                                },
                                                onClick = {
                                                    showSemMenu = false
                                                    app.switchSemester(sem.id)
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                            CourseViewSwitch(grid, browse::selectLayout)
                        }

                    }
                    if (all.isNotEmpty() || query.isNotEmpty()) item("search", span = { GridItemSpan(maxLineSpan) }) {
                        PaperSearch(query, "搜索课程、教师或课程代码") { query = it }
                    }
                    if (courses.isNotEmpty()) item("course_count", span = { GridItemSpan(maxLineSpan) }) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val style = MaterialTheme.typography.labelMedium
                            Text(courses.size.toString(), style = style, color = p.ink2, fontWeight = FontWeight.Bold)
                            Text(if (query.isBlank()) " 门课程" else " 门课程 · 已筛选", color = p.ink3, style = style)
                            Text(
                                currentSem?.name.orEmpty(), Modifier.weight(1f).padding(horizontal = 8.dp),
                                style = style, color = p.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            LiteIconView(LiteIcon.Palette, p.ink3, size = 14.dp)
                            Spacer(Modifier.width(4.dp))
                            Text("长按管理课程", style = style, color = p.ink3)
                        }
                    }
                    when {
                        app.loadingCourses && all.isEmpty() -> items(if (tiles) 4 else 6) {
                            if (tiles) SkeletonBlock(Modifier.fillMaxWidth().aspectRatio(1f), 20.dp)
                            else GlassCard {
                                Row(Modifier.fillMaxWidth().padding(16.dp)) {
                                    SkeletonBlock(Modifier.size(48.dp), 14.dp)
                                    Spacer(Modifier.width(12.dp))
                                    Column {
                                        SkeletonBlock(Modifier.fillMaxWidth(.6f).height(14.dp))
                                        Spacer(Modifier.height(8.dp))
                                        SkeletonBlock(Modifier.fillMaxWidth(.36f).height(10.dp))
                                    }
                                }
                            }
                        }
                        courses.isEmpty() && hidden.isEmpty() -> item("empty", span = { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.fillMaxWidth().heightIn(min = 280.dp), contentAlignment = Alignment.Center) {
                                val searching = query.isNotBlank() && all.isNotEmpty()
                                EmptyPlaceholder(
                                    LiteIcon.Book,
                                    if (searching) "没有匹配的课程" else app.courseError ?: "当前学期暂无课程",
                                    if (searching) "换个关键词试试" else "可以切换学期或点击刷新",
                                    if (searching) "清除搜索" else "刷新",
                                ) { if (searching) query = "" else app.refreshAll(userInitiated = true) }
                            }
                        }
                        else -> items(courses.size, key = { courses[it].id }) { idx ->
                            val course = courses[idx]
                            val row = idx / columns
                            val card = Modifier.padding(top = if (tiles && row > 0) 4.dp else 0.dp)
                            LiteElasticCard(row, (courses.size + columns - 1) / columns, card.courseCard(motion, row)) {
                                val chooseTone = { choosingTone = course }
                                val open = {
                                    // 点击边缘卡片时锁定普通转场，避免惯性滚动结束后半途配对。
                                    val origin = tiles.takeIf { transition?.canShare(course.id, it) == true }
                                    app.openCourse(course, originGrid = origin)
                                }
                                val pinned = course.id in display.pinned
                                if (tiles) CourseCover(course, pinned, chooseTone, open)
                                else CourseRow(course, query, pinned, chooseTone, open)
                            }
                        }
                    }
                    if (hidden.isNotEmpty()) {
                        item("hidden_header", span = { GridItemSpan(maxLineSpan) }) {
                            GlassCard(onClick = { browse.hiddenExpanded = !browse.hiddenExpanded }) {
                                Row(
                                    Modifier.fillMaxWidth().padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("已隐藏的课程（${hidden.size}）", Modifier.weight(1f),
                                        color = p.ink2, style = MaterialTheme.typography.titleSmall)
                                    LiteIconView(if (browse.hiddenExpanded) LiteIcon.ChevronDown else LiteIcon.ChevronRight,
                                        p.ink3, size = 16.dp)
                                }
                            }
                        }
                        if (browse.hiddenExpanded) items(
                            hidden.size, key = { "hidden_${hidden[it].id}" }, span = { GridItemSpan(maxLineSpan) },
                        ) { index ->
                            val course = hidden[index]
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.cardAlt)
                                    .springClickable(
                                        onLongClick = { choosingTone = course }, onLongClickLabel = "课程管理与配色",
                                        onClick = { app.updateDisplay(app.display.toggleHidden(course.id)) },
                                    ).padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                CourseGlyph(course.id, course.coverTitle(), 36.dp)
                                Text(course.name, Modifier.weight(1f), color = p.ink2, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                Text("取消隐藏", color = p.primary, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CourseRow(course: Course, query: String, pinned: Boolean, onChooseTone: () -> Unit, onClick: () -> Unit) {
    val p = LocalLiteColors.current
    val tone = courseToneOf(course.id)
    GlassCard(
        radius = 18.dp,
        modifier = Modifier.clip(RoundedCornerShape(18.dp)).springClickable(
            scaleTarget = .98f, pressedColor = tone.ink.copy(alpha = .04f),
            onLongClick = onChooseTone, onLongClickLabel = "课程管理与配色", onClick = onClick,
        ).semantics { role = Role.Button },
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 78.dp)
                .padding(start = 14.dp, end = 12.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.courseBounds(course.id, tiles = false)) {
                CourseGlyph(course.id, remember(course) { course.coverTitle() }, 48.dp)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(highlighted(course.name, query), color = p.ink, style = MaterialTheme.typography.titleMedium,
                    fontSize = 15.5.sp, lineHeight = 21.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(5.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).background(tone.mark, CircleShape))
                    Spacer(Modifier.width(6.dp))
                    val teachers = course.instructors.joinToString("、").ifBlank { "未填写教师" }
                    val style = MaterialTheme.typography.bodySmall
                    Text(
                        highlighted(teachers, query),
                        if (course.code.isBlank()) Modifier else Modifier.weight(.6f, fill = false),
                        style = style, fontWeight = FontWeight.SemiBold, color = p.ink2,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (course.code.isNotBlank()) {
                        Text(highlighted(" · ${course.code}", query), Modifier.weight(.4f), style = style,
                            color = p.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            if (pinned) PinnedMark(tone.mark) else LiteIconView(LiteIcon.ChevronRight, p.ink3, size = 16.dp)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class)
@Composable
fun CourseDetailScreen(
    app: AppState,
    course: Course,
    onBack: () -> Unit,
) {
    val p = LocalLiteColors.current
    val page = remember(app, course.id) { app.browsing.page(course) }
    var section by page::section
    var chapterFilter by page::chapterFilter
    var interactFilter by page::interactFilter
    val collapsedModules = page.collapsedModules
    val cached = page.hub
    val hub = cached ?: CourseHubData()
    val loading = page.loading
    val errMsg = page.error

    var choosingTone by remember(course.id) { mutableStateOf(false) }
    if (choosingTone) CourseToneSheet(app, course) { choosingTone = false }
    var activeExamSheet by remember { mutableStateOf<ExamItem?>(null) }
    var activeQuestSheet by remember { mutableStateOf<QuestionnaireItem?>(null) }

    fun refresh() = app.browsing.refresh(page)
    LaunchedEffect(page) { app.browsing.enter(page) }

    val chapterActivities = remember(hub.activities) {
        val core = hub.activities.filter { it.type !in setOf("exam", "forum", "questionnaire") }
        core.ifEmpty { hub.activities }
    }

    val onCallCount = remember(hub.rollcalls) {
        hub.rollcalls.count { Fmt.attendanceBucket(it) == Fmt.AttendanceBucket.ON_CALL }
    }
    val lateCount = remember(hub.rollcalls) {
        hub.rollcalls.count { Fmt.attendanceBucket(it) == Fmt.AttendanceBucket.LATE }
    }
    val leaveCount = remember(hub.rollcalls) {
        hub.rollcalls.count { Fmt.attendanceBucket(it) == Fmt.AttendanceBucket.LEAVE }
    }
    val absentCount = remember(hub.rollcalls) {
        hub.rollcalls.count { Fmt.attendanceBucket(it) == Fmt.AttendanceBucket.ABSENT }
    }
    val liveRollcalls = remember(hub.rollcalls) {
        hub.rollcalls.filter { Fmt.attendanceBucket(it) == Fmt.AttendanceBucket.IN_PROGRESS }
    }
    val finishedRollcalls = remember(hub.rollcalls) {
        hub.rollcalls.count { Fmt.attendanceBucket(it) != Fmt.AttendanceBucket.IN_PROGRESS }
    }
    val knownRollcalls = onCallCount + lateCount + leaveCount + absentCount
    val attendancePct = if (finishedRollcalls > 0 && knownRollcalls > 0) {
        (((onCallCount + lateCount) * 100f) / finishedRollcalls).roundToInt().coerceIn(0, 100)
    } else {
        -1
    }

    val liveInteractions = remember(hub.interactions) {
        hub.interactions.filter {
            val s = it.status.lowercase()
            s == "start" || s == "in_progress" || s == "ongoing"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.canvas),
    ) {
        GlassTopBar(
            modifier = Modifier.trackCoverBar(LocalCoverTransition.current?.clip?.detailBar),
            title = course.name,
            subtitle = course.instructors.joinToString("、").ifBlank { course.code },
            onBack = onBack,
            actions = {
                GlassIconButton(
                    icon = LiteIcon.More,
                    tint = courseToneOf(course.id).mark,
                    onClick = { choosingTone = true },
                )
                GlassIconButton(
                    icon = LiteIcon.External,
                    onClick = {
                        app.openWebPortal(
                            title = course.name,
                            subtitle = "畅课网页版",
                            url = app.api.courseWebUrl(course.id),
                        )
                    },
                )
                GlassIconButton(
                    icon = LiteIcon.Refresh,
                    spinning = loading,
                    onClick = ::refresh,
                )
            },
        )

        if (cached == null && errMsg == null) {
            Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                Box(Modifier.padding(horizontal = LiteSize.page)) { CourseHero(course, null) }
                LoadingPaper()
            }
        } else if (cached == null && errMsg != null) {
            EmptyPlaceholder(
                icon = LiteIcon.Book,
                title = "加载失败",
                subtitle = errMsg,
                actionLabel = "重试",
                onAction = ::refresh,
            )
        } else {
            LiteElasticOverscrollBox(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                val pull = rememberPullToRefreshState()
                LazyColumn(
                    state = page.list,
                    modifier = Modifier.fillMaxSize().pullToRefresh(
                        isRefreshing = loading, state = pull, onRefresh = ::refresh,
                    ),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 36.dp),
                    verticalArrangement = Arrangement.spacedBy(LiteSize.gap),
                ) {
                    item(key = "course_hero") {
                        // 详情页会保留滚动位置，预组合的头图也可能已经滚出屏幕。
                        val visible by remember(page) {
                            derivedStateOf {
                                val layout = page.list.layoutInfo
                                val viewport = CoverViewport(layout.viewportStartOffset, layout.viewportEndOffset)
                                layout.visibleItemsInfo.any { it.key == "course_hero" && viewport.contains(it.offset, it.size) }
                            }
                        }
                        CourseHero(course, hub.stats.completeness, visible)
                    }
                    item(key = "course_stats") {
                        GlassCard {
                            Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 14.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    val completedLabel = if (hub.stats.totalActivities > 0) {
                                        "${hub.stats.completedActivities}/${hub.stats.totalActivities}"
                                    } else {
                                        "${hub.activities.size}"
                                    }
                                    HeroStatColumn(
                                        label = if (hub.stats.totalActivities > 0) "已完成活动" else "学习活动",
                                        value = completedLabel,
                                        valueColor = p.ink,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Box(Modifier.width(0.6.dp).height(26.dp).background(p.line))
                                    HeroStatColumn(
                                        label = "课堂出勤率",
                                        value = if (attendancePct >= 0) "$attendancePct%" else "暂无",
                                        valueColor = if (attendancePct >= 80 || attendancePct < 0) p.ok else p.amber,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Box(Modifier.width(0.6.dp).height(26.dp).background(p.line))
                                    HeroStatColumn(
                                        label = "测验与讨论",
                                        value = "${hub.exams.size} / ${hub.forumCategories.size}",
                                        valueColor = p.ink,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }

                    // 2. 克制统一的 2×3 Bento 功能矩阵
                    item(key = "course_bento_grid") {
                        val column by animateFloatAsState((section.ordinal % 3).toFloat(), spring(.74f, 360f), label = "tile_x")
                        val row by animateFloatAsState((section.ordinal / 3).toFloat(), spring(.74f, 360f), label = "tile_y")
                        Column(
                            modifier = Modifier.drawBehind {
                                val gap = LiteSize.gap.toPx()
                                val tile = Size((size.width - gap * 2) / 3f, (size.height - gap) / 2f)
                                val radius = CornerRadius(LiteSize.card.toPx())
                                fun origin(x: Float, y: Float) = Offset(x * (tile.width + gap), y * (tile.height + gap))
                                repeat(CourseSection.entries.size) {
                                    drawRoundRect(p.card, origin((it % 3).toFloat(), (it / 3).toFloat()), tile, radius)
                                }
                                val point = origin(column, row)
                                drawRoundRect(p.primarySoft, point, tile, radius)
                                drawRoundRect(p.primary.copy(alpha = if (p.dark) .35f else .28f), point, tile, radius,
                                    style = Stroke(1.5.dp.toPx()))
                            },
                            verticalArrangement = Arrangement.spacedBy(LiteSize.gap),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                BentoNavTile(
                                    title = "章节课件",
                                    countText = "${chapterActivities.size} 项",
                                    icon = LiteIcon.Folder,
                                    selected = section == CourseSection.Chapters,
                                    modifier = Modifier.weight(1f),
                                    onClick = { section = CourseSection.Chapters },
                                )
                                BentoNavTile(
                                    title = "测试",
                                    countText = "${hub.exams.size} 场",
                                    icon = LiteIcon.Exam,
                                    selected = section == CourseSection.Exams,
                                    modifier = Modifier.weight(1f),
                                    onClick = { section = CourseSection.Exams },
                                )
                                BentoNavTile(
                                    title = "讨论",
                                    countText = "${hub.forumCategories.size} 板块",
                                    icon = LiteIcon.Forum,
                                    selected = section == CourseSection.Forum,
                                    modifier = Modifier.weight(1f),
                                    onClick = { section = CourseSection.Forum },
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                BentoNavTile(
                                    title = "问卷互动",
                                    countText = "${hub.questionnaires.size + hub.interactions.size} 项",
                                    icon = LiteIcon.Poll,
                                    selected = section == CourseSection.Interact,
                                    hasLiveDot = liveInteractions.isNotEmpty(),
                                    modifier = Modifier.weight(1f),
                                    onClick = { section = CourseSection.Interact },
                                )
                                BentoNavTile(
                                    title = "公告",
                                    countText = "${hub.bulletins.size} 条",
                                    icon = LiteIcon.Bell,
                                    selected = section == CourseSection.Bulletins,
                                    modifier = Modifier.weight(1f),
                                    onClick = { section = CourseSection.Bulletins },
                                )
                                BentoNavTile(
                                    title = "点名记录",
                                    countText = if (attendancePct >= 0) "$attendancePct% · ${hub.rollcalls.size}次" else "${hub.rollcalls.size} 次",
                                    icon = LiteIcon.Attendance,
                                    selected = section == CourseSection.Rollcalls,
                                    hasLiveDot = liveRollcalls.isNotEmpty(),
                                    modifier = Modifier.weight(1f),
                                    onClick = { section = CourseSection.Rollcalls },
                                )
                            }
                        }
                    }

                    // 3. 当前选中板块内容
                    when (section) {
                        CourseSection.Chapters -> {
                            item(key = "chapters_filter") {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 2.dp),
                                ) {
                                    listOf("全部", "作业", "课件", "其他").forEachIndexed { idx, label ->
                                        FilterChipPill(
                                            label = label,
                                            selected = chapterFilter == idx,
                                            onClick = { chapterFilter = idx },
                                        )
                                    }
                                }
                            }

                            val filtered = chapterActivities.filter { act ->
                                when (chapterFilter) {
                                    1 -> act.type == "homework"
                                    2 -> act.type == "material"
                                    3 -> act.type != "homework" && act.type != "material"
                                    else -> true
                                }
                            }
                            val grouped = filtered.groupBy { it.moduleId }
                            val orderedModules = hub.modules.filter { !it.isHidden && grouped[it.id]?.isNotEmpty() == true }

                            if (filtered.isEmpty()) {
                                item(key = "chapters_empty") {
                                    SectionEmptyBox(icon = LiteIcon.Folder, text = "该分类下暂无章节内容")
                                }
                            } else if (orderedModules.isNotEmpty()) {
                                orderedModules.forEach { mod ->
                                    val modActs = grouped[mod.id].orEmpty()
                                    val collapsed = collapsedModules[mod.id] == true
                                    item(key = "mod_${mod.id}") {
                                        GlassCard(
                                            onClick = { collapsedModules[mod.id] = !collapsed },
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(28.dp)
                                                        .clip(RoundedCornerShape(8.dp))
                                                        .background(p.cardAlt),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    LiteIconView(LiteIcon.Folder, tint = p.ink2, size = 15.dp)
                                                }
                                                Spacer(Modifier.width(10.dp))
                                                Text(
                                                    text = mod.name,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = p.ink,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                GlassBadge("${modActs.size} 项", p.ink2, p.cardAlt)
                                                Spacer(Modifier.width(8.dp))
                                                val rotation by animateFloatAsState(
                                                    if (collapsed) -90f else 0f, tween(200), label = "module",
                                                )
                                                LiteIconView(
                                                    icon = LiteIcon.ChevronDown,
                                                    tint = p.ink3,
                                                    size = 15.dp,
                                                    modifier = Modifier.graphicsLayer {
                                                        rotationZ = rotation
                                                    },
                                                )
                                            }
                                        }
                                    }
                                    item(key = "mod_list_${mod.id}") {
                                        androidx.compose.animation.AnimatedVisibility(
                                            visible = !collapsed,
                                            enter = expandVertically() + fadeIn(),
                                            exit = shrinkVertically() + fadeOut(),
                                        ) {
                                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                modActs.forEach { act ->
                                                    ActivityRowCard(act) {
                                                        app.openActivity(act.id, course.id, course.name, act)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                val ungrouped = grouped[null].orEmpty() +
                                    filtered.filter { act ->
                                        act.moduleId != null && orderedModules.none { it.id == act.moduleId }
                                    }
                                if (ungrouped.isNotEmpty()) {
                                    items(ungrouped, key = { "ungrouped_${it.id}" }) { act ->
                                        ActivityRowCard(act) { app.openActivity(act.id, course.id, course.name, act) }
                                    }
                                }
                            } else {
                                items(filtered, key = { "act_${it.id}" }) { act ->
                                    ActivityRowCard(act) { app.openActivity(act.id, course.id, course.name, act) }
                                }
                            }
                        }

                        CourseSection.Exams -> {
                            if (hub.exams.isEmpty()) {
                                item(key = "exams_empty") {
                                    SectionEmptyBox(icon = LiteIcon.Exam, text = "该课程暂无测验或随堂测试")
                                }
                            } else {
                                item(key = "exams_summary") {
                                    val doneCount = hub.exams.count { it.submitted || !it.score.isNullOrBlank() }
                                    SectionLabel(
                                        title = "课程测验",
                                        trailing = "共 ${hub.exams.size} 场 · 已交 $doneCount",
                                    )
                                }
                                items(hub.exams, key = { "exam_${it.kind}_${it.id}" }) { exam ->
                                    ExamRowCard(exam = exam, onClick = { activeExamSheet = exam })
                                }
                            }
                        }

                        CourseSection.Forum -> {
                            if (hub.forumCategories.isEmpty()) {
                                item(key = "forum_empty") {
                                    SectionEmptyBox(icon = LiteIcon.Forum, text = "该课程暂无讨论区板块")
                                }
                            } else {
                                item(key = "forum_summary") {
                                    SectionLabel(
                                        title = "讨论板块",
                                        trailing = "${hub.forumCategories.size} 个板块",
                                    )
                                }
                                items(hub.forumCategories, key = { "forum_${it.id}" }) { cat ->
                                    ForumCategoryCard(
                                        category = cat,
                                        onClick = { app.openForumCategory(course.id, course.name, cat) },
                                    )
                                }
                            }
                        }

                        CourseSection.Interact -> {
                            item(key = "interact_filter") {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 2.dp),
                                ) {
                                    listOf(
                                        "全部 (${hub.questionnaires.size + hub.interactions.size})",
                                        "问卷 (${hub.questionnaires.size})",
                                        "课堂互动 (${hub.interactions.size})",
                                    ).forEachIndexed { idx, label ->
                                        FilterChipPill(
                                            label = label,
                                            selected = interactFilter == idx,
                                            onClick = { interactFilter = idx },
                                        )
                                    }
                                }
                            }

                            if (liveInteractions.isNotEmpty() && interactFilter != 1) {
                                item(key = "live_interact_banner") {
                                    GlassCard(
                                        onClick = {
                                            app.openWebPortal(
                                                title = "${course.name} · 课堂互动",
                                                subtitle = "实时参与投票 / 提问 / 抢答",
                                                url = app.api.courseWebUrl(course.id),
                                            )
                                        },
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(p.accentSoft)
                                                .padding(14.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(38.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(p.accent),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                LiteIconView(LiteIcon.Poll, tint = p.card, size = 18.dp)
                                            }
                                            Spacer(Modifier.width(12.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "课堂互动正在进行 (${liveInteractions.size})",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = p.accent,
                                                )
                                                Text(
                                                    text = liveInteractions.first().title + " · 点击立即参与",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = p.ink2,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            LiteIconView(LiteIcon.ChevronRight, tint = p.accent, size = 16.dp)
                                        }
                                    }
                                }
                            }

                            val showQuests = interactFilter == 0 || interactFilter == 1
                            val showInter = interactFilter == 0 || interactFilter == 2
                            val visibleEmpty = (!showQuests || hub.questionnaires.isEmpty()) &&
                                (!showInter || hub.interactions.isEmpty())

                            if (visibleEmpty) {
                                item(key = "interact_empty") {
                                    SectionEmptyBox(icon = LiteIcon.Poll, text = "该课程暂无问卷或课堂互动记录")
                                }
                            } else {
                                if (showQuests && hub.questionnaires.isNotEmpty()) {
                                    if (interactFilter == 0) {
                                        item(key = "hdr_quests") {
                                            SectionLabel(title = "课程问卷", trailing = "${hub.questionnaires.size} 份")
                                        }
                                    }
                                    items(hub.questionnaires, key = { "quest_${it.id}" }) { q ->
                                        QuestionnaireRowCard(
                                            questionnaire = q,
                                            onClick = { activeQuestSheet = q },
                                        )
                                    }
                                }
                                if (showInter && hub.interactions.isNotEmpty()) {
                                    if (interactFilter == 0) {
                                        item(key = "hdr_interactions") {
                                            SectionLabel(
                                                title = "课堂互动历史",
                                                trailing = "${hub.interactions.size} 次",
                                                modifier = Modifier.padding(top = 4.dp),
                                            )
                                        }
                                    }
                                    items(hub.interactions, key = { "inter_${it.id}" }) { inter ->
                                        InteractionRowCard(
                                            interaction = inter,
                                            onClick = {
                                                app.openWebPortal(
                                                    title = inter.title,
                                                    subtitle = "${course.name} · 课堂互动",
                                                    url = app.api.courseWebUrl(course.id),
                                                )
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        CourseSection.Bulletins -> {
                            if (hub.bulletins.isEmpty()) {
                                item(key = "bulletins_empty") {
                                    SectionEmptyBox(icon = LiteIcon.Bell, text = "该课程暂无公告")
                                }
                            } else {
                                item("bulletin_actions") {
                                    BulletinActions(hub.bulletins.count { it.id !in app.readBulletins }) {
                                        app.markRead(hub.bulletins.map { it.id })
                                    }
                                }
                                items(hub.bulletins, key = { "b_${it.id}" }) { b ->
                                    BulletinCard(b, unread = b.id !in app.readBulletins) { app.openBulletin(b) }
                                }
                            }
                        }

                        CourseSection.Rollcalls -> {
                            if (liveRollcalls.isNotEmpty()) {
                                item(key = "live_rollcall_jump") {
                                    GlassCard(onClick = { app.jumpToRollcallTab() }) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(p.signalSoft)
                                                .padding(14.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(38.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(p.signal),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                LiteIconView(LiteIcon.Radar, tint = p.onSignal, size = 18.dp)
                                            }
                                            Spacer(Modifier.width(12.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "当前有 ${liveRollcalls.size} 场正在进行的点名",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = p.signal,
                                                )
                                                Text(
                                                    text = "点击跳转至「签到」页完成签到",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = p.ink2,
                                                )
                                            }
                                            LiteIconView(LiteIcon.ChevronRight, tint = p.signal, size = 16.dp)
                                        }
                                    }
                                }
                            }

                            item(key = "attendance_dashboard") {
                                AttendanceStatsCard(
                                    total = hub.rollcalls.size,
                                    onCall = onCallCount,
                                    late = lateCount,
                                    leave = leaveCount,
                                    absent = absentCount,
                                    attendancePct = attendancePct,
                                )
                            }

                            if (hub.rollcalls.isEmpty()) {
                                item(key = "rollcalls_empty") {
                                    SectionEmptyBox(icon = LiteIcon.Attendance, text = "本学期暂无该课程的点名记录")
                                }
                            } else {
                                items(hub.rollcalls, key = { "r_${it.id}" }) { r ->
                                    RollcallHistoryCard(r)
                                }
                            }
                        }
                    }
                }
                PullToRefreshDefaults.Indicator(
                    state = pull, isRefreshing = loading, modifier = Modifier.align(Alignment.TopCenter),
                    containerColor = p.raised, color = p.primary,
                )
            }
        }
    }

    activeExamSheet?.let { exam ->
        ModalBottomSheet(
            onDismissRequest = { activeExamSheet = null },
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
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassBadge(Fmt.examKindLabel(exam.kind), p.amber, p.amberSoft)
                    if (!exam.score.isNullOrBlank()) {
                        GlassBadge("得分 ${exam.score}", p.ok, p.okSoft)
                    } else if (exam.submitted) {
                        GlassBadge("已提交", p.ok, p.okSoft)
                    } else if (exam.isClosed) {
                        GlassBadge("已截止", p.ink3, p.cardAlt)
                    }
                }
                Text(exam.title, style = MaterialTheme.typography.titleLarge, color = p.ink)

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = p.cardAlt,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        exam.startTime?.let {
                            Text("开始时间：${Fmt.fullDateTime(it)}", style = MaterialTheme.typography.bodySmall, color = p.ink2)
                        }
                        exam.endTime?.let {
                            Text("截止时间：${Fmt.fullDateTime(it)}", style = MaterialTheme.typography.bodySmall, color = p.ink2)
                        }
                        if (exam.durationMinutes > 0) {
                            Text("限时作答：${exam.durationMinutes} 分钟", style = MaterialTheme.typography.bodySmall, color = p.ink2)
                        }
                        if (exam.subjectCount > 0) {
                            Text("题目数量：${exam.subjectCount} 题", style = MaterialTheme.typography.bodySmall, color = p.ink2)
                        }
                        if (exam.submitTimes > 0) {
                            Text("提交次数：${exam.userSubmitCount} / ${exam.submitTimes} 次", style = MaterialTheme.typography.bodySmall, color = p.ink2)
                        }
                        if (!exam.totalScore.isNullOrBlank()) {
                            Text("试卷满分：${exam.totalScore} 分", style = MaterialTheme.typography.bodySmall, color = p.ink2)
                        }
                    }
                }

                if (exam.description.isNotBlank()) {
                    RichContentView(
                        app = app,
                        html = exam.description,
                        emptyHint = "",
                        onImageClick = { _, _ -> },
                    )
                }

                Button(
                    onClick = {
                        val target = exam
                        activeExamSheet = null
                        app.openWebPortal(
                            title = target.title,
                            subtitle = "${course.name} · 在线测验",
                            url = app.api.examWebUrl(course.id, target.id, target.kind),
                        )
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = p.primary,
                        contentColor = p.onPrimary,
                    ),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Text(
                        text = if (exam.submitted || exam.isClosed) "查看试卷与作答记录" else "前往在线作答",
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Spacer(Modifier.height(4.dp))
            }
        }
    }

    activeQuestSheet?.let { quest ->
        ModalBottomSheet(
            onDismissRequest = { activeQuestSheet = null },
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
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassBadge("课程问卷", p.accent, p.accentSoft)
                    if (quest.anonymous) {
                        GlassBadge("匿名问卷", p.ink2, p.cardAlt)
                    }
                    if (quest.submitted) {
                        GlassBadge("已完成", p.ok, p.okSoft)
                    } else if (quest.isClosed) {
                        GlassBadge("已截止", p.ink3, p.cardAlt)
                    }
                }
                Text(quest.title, style = MaterialTheme.typography.titleLarge, color = p.ink)

                if (quest.startTime != null || quest.endTime != null) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = p.cardAlt,
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            quest.startTime?.let {
                                Text("开放时间：${Fmt.fullDateTime(it)}", style = MaterialTheme.typography.bodySmall, color = p.ink2)
                            }
                            quest.endTime?.let {
                                Text("截止时间：${Fmt.fullDateTime(it)}", style = MaterialTheme.typography.bodySmall, color = p.ink2)
                            }
                        }
                    }
                }

                if (quest.description.isNotBlank()) {
                    RichContentView(
                        app = app,
                        html = quest.description,
                        emptyHint = "",
                        onImageClick = { _, _ -> },
                    )
                }

                Button(
                    onClick = {
                        val target = quest
                        activeQuestSheet = null
                        app.openWebPortal(
                            title = target.title,
                            subtitle = "${course.name} · 课程问卷",
                            url = app.api.questionnaireWebUrl(course.id, target.id),
                        )
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = p.primary,
                        contentColor = p.onPrimary,
                    ),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Text(
                        text = if (quest.submitted || quest.isClosed) "查看问卷详情" else "立即填写问卷",
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

@Composable
private fun CourseHero(course: Course, progress: Int?, visible: Boolean = true) {
    val tone = courseToneOf(course.id)
    Column(
        (if (visible) Modifier.courseBounds(course.id) else Modifier)
            .fillMaxWidth().heightIn(min = 176.dp).clip(RoundedCornerShape(LiteSize.hero))
            .courseCover(course.id, tone, LocalLiteColors.current.dark, CoverKind.Hero, LiteSize.hero).padding(20.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(course.department.ifBlank { "课程空间" }, Modifier.weight(1f),
                color = tone.inkSoft, style = MaterialTheme.typography.labelMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (progress != null) StudyProgressRing(progress, tone)
        }
        Text(course.fullName.ifBlank { course.name }, style = MaterialTheme.typography.titleLarge,
            color = tone.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val byline = listOfNotNull(
            course.instructors.joinToString("、").takeIf { it.isNotBlank() }?.let { "主讲：$it" },
            course.code.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
        if (byline.isNotBlank()) Text(byline, style = MaterialTheme.typography.bodySmall,
            color = tone.inkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun StudyProgressRing(
    progress: Int,
    tone: CourseTone,
) {
    val pct = progress.coerceIn(0, 100)
    val fill = remember { Animatable(0f) }
    LaunchedEffect(pct) { fill.animateTo(pct / 100f, tween(600)) }
    Box(
        modifier = Modifier.size(56.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeW = 4.5.dp.toPx()
            drawArc(
                color = tone.ink.copy(alpha = .12f),
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                style = Stroke(width = strokeW, cap = StrokeCap.Round),
            )
            if (pct > 0) {
                drawArc(
                    color = tone.mark,
                    startAngle = -90f,
                    sweepAngle = 360f * fill.value,
                    useCenter = false,
                    style = Stroke(width = strokeW, cap = StrokeCap.Round),
                )
            }
        }
        Text(
            text = "$pct%",
            color = tone.ink,
            style = MaterialTheme.typography.labelMedium,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun HeroStatColumn(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    val p = LocalLiteColors.current
    Column(
        modifier = modifier.padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = value,
            color = valueColor,
            style = MaterialTheme.typography.displaySmall.copy(fontSize = 20.sp, lineHeight = 26.sp),
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            color = p.ink3,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
        )
    }
}

@Composable
private fun BentoNavTile(
    title: String,
    countText: String,
    icon: LiteIcon,
    selected: Boolean,
    modifier: Modifier = Modifier,
    hasLiveDot: Boolean = false,
    onClick: () -> Unit,
) {
    val p = LocalLiteColors.current
    val shape = RoundedCornerShape(16.dp)
    Surface(
        modifier = modifier.springClickable(scaleTarget = .98f, onClick = onClick),
        shape = shape,
        color = Color.Transparent,
    ) {
        Column(modifier = Modifier.padding(horizontal = 11.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LiteIconView(icon, if (selected) p.primary else p.ink2, size = 20.dp)
                if (hasLiveDot) {
                    if (icon == LiteIcon.Attendance) SignalDot()
                    else Box(Modifier.size(6.dp).background(p.accent, CircleShape))
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = title,
                color = if (selected) p.primary else p.ink,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = countText,
                color = p.ink3,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun FilterChipPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalLiteColors.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) p.primary else p.card)
            .border(0.75.dp, if (selected) Color.Transparent else p.line, RoundedCornerShape(999.dp))
            .springClickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            color = if (selected) p.onPrimary else p.ink2,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

@Composable
private fun SectionEmptyBox(icon: LiteIcon, text: String) {
    val p = LocalLiteColors.current
    GlassCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 30.dp, horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                modifier = Modifier.size(44.dp),
                shape = CircleShape,
                color = p.cardAlt,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    LiteIconView(icon, tint = p.ink3, size = 20.dp)
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(text, style = MaterialTheme.typography.bodySmall, color = p.ink3)
        }
    }
}

@Composable
private fun ExamRowCard(exam: ExamItem, onClick: () -> Unit) {
    val p = LocalLiteColors.current
    GlassCard(onClick = onClick) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(p.amberSoft),
                contentAlignment = Alignment.Center,
            ) {
                LiteIconView(LiteIcon.Exam, tint = p.amber, size = 18.dp)
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassBadge(Fmt.examKindLabel(exam.kind), p.amber, p.amberSoft)
                    when {
                        !exam.score.isNullOrBlank() -> GlassBadge("得分 ${exam.score}", p.ok, p.okSoft)
                        exam.submitted -> GlassBadge("已提交", p.ok, p.okSoft)
                        exam.isClosed -> GlassBadge("已截止", p.ink3, p.cardAlt)
                        !exam.isStarted -> GlassBadge("未开始", p.ink3, p.cardAlt)
                        else -> GlassBadge("进行中", p.primary, p.primarySoft)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(exam.title, style = MaterialTheme.typography.titleMedium, color = p.ink)
                val meta = buildList {
                    exam.endTime?.let { add("截止 ${Fmt.fullDateTime(it)}") }
                    if (exam.durationMinutes > 0) add("${exam.durationMinutes} 分钟")
                    if (exam.subjectCount > 0) add("${exam.subjectCount} 题")
                }.joinToString(" · ")
                if (meta.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(meta, style = MaterialTheme.typography.bodySmall, color = p.ink3)
                }
            }
            LiteIconView(LiteIcon.ChevronRight, tint = p.ink3, size = 16.dp)
        }
    }
}

@Composable
private fun ForumCategoryCard(category: ForumCategoryItem, onClick: () -> Unit) {
    val p = LocalLiteColors.current
    GlassCard(onClick = onClick) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(p.accentSoft),
                contentAlignment = Alignment.Center,
            ) {
                LiteIconView(LiteIcon.Forum, tint = p.accent, size = 18.dp)
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassBadge("${category.topicCount} 主题", p.accent, p.accentSoft)
                    if (category.replyCount > 0) {
                        GlassBadge("${category.replyCount} 回复", p.ink2, p.cardAlt)
                    }
                    if (category.isClosed) {
                        GlassBadge("已结束", p.ink3, p.cardAlt)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(category.title, style = MaterialTheme.typography.titleMedium, color = p.ink)
                val desc = Fmt.stripHtmlExcerpt(category.description)
                if (desc.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = desc,
                        style = MaterialTheme.typography.bodySmall,
                        color = p.ink3,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            LiteIconView(LiteIcon.ChevronRight, tint = p.ink3, size = 16.dp)
        }
    }
}

@Composable
private fun QuestionnaireRowCard(questionnaire: QuestionnaireItem, onClick: () -> Unit) {
    val p = LocalLiteColors.current
    GlassCard(onClick = onClick) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(p.accentSoft),
                contentAlignment = Alignment.Center,
            ) {
                LiteIconView(LiteIcon.Poll, tint = p.accent, size = 18.dp)
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassBadge("问卷", p.accent, p.accentSoft)
                    if (questionnaire.anonymous) {
                        GlassBadge("匿名", p.ink2, p.cardAlt)
                    }
                    when {
                        questionnaire.submitted -> GlassBadge("已填写", p.ok, p.okSoft)
                        questionnaire.isClosed -> GlassBadge("已截止", p.ink3, p.cardAlt)
                        else -> GlassBadge("待填写", p.primary, p.primarySoft)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(questionnaire.title, style = MaterialTheme.typography.titleMedium, color = p.ink)
                questionnaire.endTime?.let {
                    Spacer(Modifier.height(4.dp))
                    Text("截止：${Fmt.fullDateTime(it)}", style = MaterialTheme.typography.bodySmall, color = p.ink3)
                }
            }
            LiteIconView(LiteIcon.ChevronRight, tint = p.ink3, size = 16.dp)
        }
    }
}

@Composable
private fun InteractionRowCard(interaction: InteractionItem, onClick: () -> Unit) {
    val p = LocalLiteColors.current
    val s = interaction.status.lowercase()
    val live = s == "start" || s == "in_progress" || s == "ongoing"
    val fg = if (live) p.accent else p.ink2
    val bg = if (live) p.accentSoft else p.cardAlt
    GlassCard(onClick = onClick) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(bg),
                contentAlignment = Alignment.Center,
            ) {
                LiteIconView(LiteIcon.Poll, tint = fg, size = 18.dp)
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassBadge(Fmt.interactionTypeLabel(interaction.type), p.ink2, p.cardAlt)
                    GlassBadge(
                        text = Fmt.interactionStatusLabel(interaction.status),
                        fg = if (live) p.accent else p.ink3,
                        bg = if (live) p.accentSoft else p.cardAlt,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(interaction.title, style = MaterialTheme.typography.titleMedium, color = p.ink)
                interaction.createdAt?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(Fmt.fullDateTime(it), style = MaterialTheme.typography.bodySmall, color = p.ink3)
                }
            }
            LiteIconView(LiteIcon.ChevronRight, tint = p.ink3, size = 16.dp)
        }
    }
}

@Composable
private fun AttendanceStatsCard(
    total: Int,
    onCall: Int,
    late: Int,
    leave: Int,
    absent: Int,
    attendancePct: Int,
) {
    val p = LocalLiteColors.current
    GlassCard {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("出勤统计", style = MaterialTheme.typography.titleSmall, color = p.ink)
                Text(
                    text = if (attendancePct >= 0) "出勤率 $attendancePct%（共 $total 次）" else "共 $total 次记录",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (attendancePct >= 80 || attendancePct < 0) p.ok else p.amber,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { if (attendancePct >= 0) (attendancePct / 100f).coerceIn(0f, 1f) else 0f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(999.dp)),
                color = if (attendancePct >= 80 || attendancePct < 0) p.ok else p.amber,
                trackColor = p.cardAlt,
            )
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatChip("已签到", onCall, p.ok, p.okSoft, Modifier.weight(1f))
                StatChip("迟到", late, p.amber, p.amberSoft, Modifier.weight(1f))
                StatChip("请假", leave, p.accent, p.accentSoft, Modifier.weight(1f))
                StatChip("缺勤", absent, p.amber, p.amberSoft, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun StatChip(
    label: String,
    count: Int,
    fg: Color,
    bg: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("$count", color = fg, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text(label, color = fg.copy(alpha = 0.85f), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun RollcallHistoryCard(r: RollcallItem) {
    val p = LocalLiteColors.current
    val bucket = Fmt.attendanceBucket(r)
    val fg = when (bucket) {
        Fmt.AttendanceBucket.ON_CALL -> p.ok
        Fmt.AttendanceBucket.LATE -> p.amber
        Fmt.AttendanceBucket.LEAVE -> p.accent
        Fmt.AttendanceBucket.ABSENT -> p.amber
        Fmt.AttendanceBucket.IN_PROGRESS -> p.primary
        Fmt.AttendanceBucket.OTHER -> p.ink3
    }
    val bg = when (bucket) {
        Fmt.AttendanceBucket.ON_CALL -> p.okSoft
        Fmt.AttendanceBucket.LATE -> p.amberSoft
        Fmt.AttendanceBucket.LEAVE -> p.accentSoft
        Fmt.AttendanceBucket.ABSENT -> p.amberSoft
        Fmt.AttendanceBucket.IN_PROGRESS -> p.primarySoft
        Fmt.AttendanceBucket.OTHER -> p.cardAlt
    }
    GlassCard {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(bg),
                contentAlignment = Alignment.Center,
            ) {
                LiteIconView(LiteIcon.Attendance, tint = fg, size = 17.dp)
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = r.title.ifBlank { Fmt.rollcallKindLabel(r.kind) },
                    style = MaterialTheme.typography.titleSmall,
                    color = p.ink,
                )
                val sub = listOfNotNull(
                    Fmt.rollcallKindLabel(r.kind).takeIf { r.title.isNotBlank() },
                    r.startAt?.let { Fmt.fullDateTime(it) },
                ).joinToString(" · ")
                if (sub.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(sub, style = MaterialTheme.typography.bodySmall, color = p.ink3)
                }
            }
            GlassBadge(
                text = Fmt.rollcallStatusLabel(r.status, r.statusDetail),
                fg = fg,
                bg = bg,
            )
        }
    }
}

@Composable
private fun ActivityRowCard(act: ActivityItem, onClick: () -> Unit) {
    val p = LocalLiteColors.current
    val (fg, bg) = when (act.type) {
        "homework" -> p.primary to p.primarySoft
        "material", "online_video" -> p.accent to p.accentSoft
        else -> p.ink2 to p.cardAlt
    }
    val rem = remember(act.deadline, minuteClock()) { Fmt.remaining(act.deadline) }
    GlassCard(onClick = onClick) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(36.dp).background(bg, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                val icon = when (act.type) {
                    "homework" -> LiteIcon.Task
                    "material" -> LiteIcon.Folder
                    "online_video" -> LiteIcon.Preview
                    "exam" -> LiteIcon.Exam
                    "forum" -> LiteIcon.Forum
                    "questionnaire" -> LiteIcon.Poll
                    "web_link" -> LiteIcon.External
                    else -> LiteIcon.Book
                }
                LiteIconView(icon, fg, size = 18.dp)
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(Fmt.activityTypeLabel(act.type), style = MaterialTheme.typography.labelMedium, color = p.ink2)
                    if (act.uploads.isNotEmpty()) {
                        LiteIconView(LiteIcon.Clip, p.ink3, size = 14.dp)
                        Text(act.uploads.size.toString(), style = MaterialTheme.typography.bodySmall, color = p.ink3)
                    }
                    if (act.isClosed) {
                        GlassBadge("已截止", p.ink3, p.cardAlt)
                    } else if (rem != null) {
                        DeadlineBadge(rem)
                    }
                }
                Spacer(Modifier.height(7.dp))
                Text(act.title, style = MaterialTheme.typography.titleMedium, color = p.ink)
                act.deadline?.let { dl ->
                    Spacer(Modifier.height(4.dp))
                    Text("截止：${Fmt.fullDateTime(dl)}", style = MaterialTheme.typography.bodySmall, color = p.ink3)
                }
            }
            LiteIconView(LiteIcon.ChevronRight, tint = p.ink3, size = 16.dp)
        }
    }
}
