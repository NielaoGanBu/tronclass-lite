package top.nyqking.tronclasslite.ui

import android.content.Context
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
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
fun CoursesScreen(app: AppState) {
    val p = LocalLiteColors.current
    var showSemMenu by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("course_view", Context.MODE_PRIVATE) }
    var grid by remember(prefs) { mutableStateOf(prefs.getBoolean("grid", false)) }
    // 数量、键与内容取同一份快照，避免切换学期时读到新列表。
    val courses = app.courses
    val currentSem = app.semesters.firstOrNull { it.id == app.selectedSemesterId }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.weight(1f)) {
                if (app.semesters.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = p.card,
                        border = BorderStroke(0.75.dp, p.line),
                        modifier = Modifier.springClickable { showSemMenu = true },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 16.dp),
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
                            LiteIconView(LiteIcon.ChevronDown, tint = p.ink2, size = 13.dp)
                        }
                    }
                    DropdownMenu(
                        expanded = showSemMenu,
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
                                onClick = {
                                    showSemMenu = false
                                    app.switchSemester(sem.id)
                                },
                            )
                        }
                    }
                }
            }
            CourseViewSwitch(grid) { next ->
                grid = next
                prefs.edit { putBoolean("grid", next) }
            }
        }

        when {
            app.loadingCourses && courses.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = p.primary)
                }
            }

            courses.isEmpty() -> {
                EmptyPlaceholder(
                    icon = LiteIcon.Book,
                    title = app.courseError ?: "当前学期暂无课程",
                    subtitle = "可以切换学期或点击刷新",
                    actionLabel = "刷新",
                    onAction = { app.refreshAll(userInitiated = true) },
                )
            }

            else -> {
                LiteElasticOverscrollBox(modifier = Modifier.fillMaxSize()) {
                    // 320dp 可放下两本 139dp 的封面。大字体下增加最小宽度，窄屏自然退到一列。
                    val minCoverWidth = maxOf(136.dp, with(LocalDensity.current) { 112.sp.toDp() })
                    LazyVerticalGrid(
                        columns = if (grid) GridCells.Adaptive(minCoverWidth) else GridCells.Fixed(1),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 104.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(courses.size, key = { idx -> courses[idx].id }) { idx ->
                            val course = courses[idx]
                            if (grid) {
                                CourseCover(course) { app.openCourse(course) }
                            } else LiteElasticCard(index = idx, totalCount = courses.size) {
                                val tint = courseColorOf(course.id)
                                GlassCard(onClick = { app.openCourse(course) }) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 15.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(26.dp)
                                                .clip(CircleShape)
                                                .background(tint.copy(alpha = 0.14f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(10.dp)
                                                    .clip(CircleShape)
                                                    .background(tint),
                                            )
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = course.name,
                                                style = MaterialTheme.typography.titleMedium,
                                                color = p.ink,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            val meta = buildList {
                                                if (course.instructors.isNotEmpty()) add(course.instructors.joinToString("、"))
                                                if (course.code.isNotBlank()) add(course.code)
                                            }.joinToString(" · ")
                                            if (meta.isNotBlank()) {
                                                Spacer(Modifier.height(4.dp))
                                                Text(
                                                    text = meta,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = p.ink3,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        LiteIconView(LiteIcon.ChevronRight, tint = p.ink3, size = 16.dp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private enum class CourseSection(val label: String) {
    Chapters("章节课件"),
    Exams("测试"),
    Forum("讨论"),
    Interact("问卷互动"),
    Bulletins("公告"),
    Rollcalls("点名记录"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CourseDetailScreen(
    app: AppState,
    course: Course,
    onBack: () -> Unit,
) {
    val p = LocalLiteColors.current
    val scope = rememberCoroutineScope()
    val accent = courseColorOf(course.id)

    var section by remember { mutableStateOf(CourseSection.Chapters) }
    var chapterFilter by remember { mutableIntStateOf(0) } // 0 全部, 1 作业, 2 课件, 3 其他
    var interactFilter by remember { mutableIntStateOf(0) } // 0 全部, 1 问卷, 2 课堂互动
    val collapsedModules = remember { mutableStateMapOf<Long, Boolean>() }

    var hub by remember { mutableStateOf(CourseHubData()) }
    var loading by remember { mutableStateOf(true) }
    var errMsg by remember { mutableStateOf<String?>(null) }

    var activeExamSheet by remember { mutableStateOf<ExamItem?>(null) }
    var activeQuestSheet by remember { mutableStateOf<QuestionnaireItem?>(null) }

    fun load() {
        loading = true
        errMsg = null
        scope.launch {
            runCatching {
                app.api.loadCourseHub(course.id, course.name)
            }.onSuccess {
                hub = it
            }.onFailure {
                errMsg = it.message ?: "加载课程失败"
            }
            loading = false
        }
    }

    LaunchedEffect(course.id) { load() }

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
            title = course.name,
            subtitle = course.instructors.joinToString("、").ifBlank { course.code },
            onBack = onBack,
            actions = {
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
                    onClick = { load() },
                )
            },
        )

        if (loading && hub.activities.isEmpty() && hub.bulletins.isEmpty() && hub.exams.isEmpty() && hub.rollcalls.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = p.primary)
            }
        } else if (errMsg != null && hub.activities.isEmpty()) {
            EmptyPlaceholder(
                icon = LiteIcon.Book,
                title = "加载失败",
                subtitle = errMsg ?: "",
                actionLabel = "重试",
                onAction = { load() },
            )
        } else {
            LiteElasticOverscrollBox(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 36.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // 1. 课程案头概览卡（圆点身份 + 学习进度环 + 细线三分栏指标）
                    item(key = "course_hero") {
                        GlassCard {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    StudyProgressRing(
                                        progress = hub.stats.completeness,
                                        color = accent,
                                        trackColor = p.cardAlt,
                                    )
                                    Spacer(Modifier.width(14.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Box(
                                                modifier = Modifier
                                                    .size(8.dp)
                                                    .clip(CircleShape)
                                                    .background(accent),
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = course.department.ifBlank { "课程空间" },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = p.ink3,
                                            )
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = course.fullName.ifBlank { course.name },
                                            style = MaterialTheme.typography.titleMedium,
                                            color = p.ink,
                                        )
                                        val sub = listOfNotNull(
                                            course.instructors.joinToString("、").takeIf { it.isNotBlank() }?.let { "主讲：$it" },
                                            course.code.takeIf { it.isNotBlank() },
                                        ).joinToString(" · ")
                                        if (sub.isNotBlank()) {
                                            Spacer(Modifier.height(3.dp))
                                            Text(sub, style = MaterialTheme.typography.bodySmall, color = p.ink3)
                                        }
                                    }
                                }

                                Spacer(Modifier.height(14.dp))
                                Box(Modifier.fillMaxWidth().height(0.6.dp).background(p.line))
                                Spacer(Modifier.height(12.dp))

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
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                    modifier = Modifier.padding(vertical = 2.dp),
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
                                                LiteIconView(
                                                    icon = LiteIcon.ChevronDown,
                                                    tint = p.ink3,
                                                    size = 15.dp,
                                                    modifier = Modifier.graphicsLayer {
                                                        rotationZ = if (collapsed) -90f else 0f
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
                                    modifier = Modifier.padding(vertical = 2.dp),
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
                                                LiteIconView(LiteIcon.Poll, tint = Color.White, size = 18.dp)
                                            }
                                            Spacer(Modifier.width(12.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "课堂互动正在进行 (${liveInteractions.size})",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = p.signal,
                                                )
                                                Text(
                                                    text = liveInteractions.first().title + " · 点击立即参与",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = p.ink2,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            LiteIconView(LiteIcon.ChevronRight, tint = p.signal, size = 16.dp)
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
                                items(hub.bulletins, key = { "b_${it.id}" }) { b ->
                                    BulletinCard(b) { app.openBulletin(b) }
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
                                                LiteIconView(LiteIcon.Radar, tint = Color.White, size = 18.dp)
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
            }
        }
    }

    activeExamSheet?.let { exam ->
        ModalBottomSheet(
            onDismissRequest = { activeExamSheet = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = p.card,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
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
                    border = BorderStroke(0.75.dp, p.line),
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
            containerColor = p.card,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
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
                        border = BorderStroke(0.75.dp, p.line),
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
private fun StudyProgressRing(
    progress: Int,
    color: Color,
    trackColor: Color,
) {
    val p = LocalLiteColors.current
    val pct = progress.coerceIn(0, 100)
    Box(
        modifier = Modifier.size(56.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeW = 4.5.dp.toPx()
            drawArc(
                color = trackColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                style = Stroke(width = strokeW, cap = StrokeCap.Round),
            )
            if (pct > 0) {
                drawArc(
                    color = color,
                    startAngle = -90f,
                    sweepAngle = 360f * (pct / 100f),
                    useCenter = false,
                    style = Stroke(width = strokeW, cap = StrokeCap.Round),
                )
            }
        }
        Text(
            text = "$pct%",
            color = p.ink,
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
            fontSize = 15.sp,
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
    hasLiveDot: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val p = LocalLiteColors.current
    val shape = RoundedCornerShape(16.dp)
    Surface(
        modifier = modifier.springClickable(onClick = onClick),
        shape = shape,
        color = if (selected) p.primarySoft else p.card,
        border = BorderStroke(
            width = if (selected) 1.25.dp else 0.75.dp,
            color = if (selected) p.primary.copy(alpha = 0.7f) else p.line,
        ),
    ) {
        Column(modifier = Modifier.padding(horizontal = 11.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (selected) p.primary else p.cardAlt),
                    contentAlignment = Alignment.Center,
                ) {
                    LiteIconView(
                        icon = icon,
                        tint = if (selected) p.onPrimary else p.ink2,
                        size = 15.dp,
                    )
                }
                if (hasLiveDot) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(p.signal),
                    )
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
                border = BorderStroke(0.75.dp, p.line),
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
    val fg = if (live) p.signal else p.ink2
    val bg = if (live) p.signalSoft else p.cardAlt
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
                        fg = if (live) p.signal else p.ink3,
                        bg = if (live) p.signalSoft else p.cardAlt,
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
                StatChip("缺勤", absent, p.signal, p.signalSoft, Modifier.weight(1f))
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
        Fmt.AttendanceBucket.ABSENT -> p.signal
        Fmt.AttendanceBucket.IN_PROGRESS -> p.primary
        Fmt.AttendanceBucket.OTHER -> p.ink3
    }
    val bg = when (bucket) {
        Fmt.AttendanceBucket.ON_CALL -> p.okSoft
        Fmt.AttendanceBucket.LATE -> p.amberSoft
        Fmt.AttendanceBucket.LEAVE -> p.accentSoft
        Fmt.AttendanceBucket.ABSENT -> p.signalSoft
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
        "material" -> p.accent to p.accentSoft
        else -> p.ink2 to p.cardAlt
    }
    val rem = remember(act.deadline) { Fmt.remaining(act.deadline) }
    GlassCard(onClick = onClick) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassBadge(
                        text = Fmt.activityTypeLabel(act.type),
                        fg = fg,
                        bg = bg,
                    )
                    if (act.uploads.isNotEmpty()) {
                        GlassBadge("${act.uploads.size} 附件", p.ink2, p.cardAlt)
                    }
                    if (act.isClosed) {
                        GlassBadge("已截止", p.ink3, p.cardAlt)
                    } else if (rem != null && !rem.overdue) {
                        GlassBadge(
                            text = rem.text,
                            fg = if (rem.urgent) p.signal else p.ink2,
                            bg = if (rem.urgent) p.signalSoft else p.cardAlt,
                        )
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
