package top.nyqking.tronclasslite.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import top.nyqking.tronclasslite.data.Course
import top.nyqking.tronclasslite.data.CourseHubData
import top.nyqking.tronclasslite.data.SessionEpoch
import top.nyqking.tronclasslite.data.SessionExpiredException

/** 仅由已登录的根组合持有，不把搜索词、位置写入磁盘或跨会话恢复。 */
internal class HomeBrowseState(initialGrid: Boolean, private val saveGrid: (Boolean) -> Unit) {
    val attendance = LazyListState()
    val tasks = LazyListState()
    val courseList = LazyGridState()
    val courseGrid = LazyGridState()
    var grid by mutableStateOf(initialGrid)
        private set
    var hiddenExpanded by mutableStateOf(false)
    var courseQuery by mutableStateOf("")
    var taskQuery by mutableStateOf("")

    fun courses(tiles: Boolean) = if (tiles) courseGrid else courseList

    fun selectLayout(tiles: Boolean) {
        grid = tiles
        saveGrid(tiles)
    }
}

internal enum class CourseSection(val id: String, val label: String, val icon: LiteIcon) {
    Chapters("chapters", "章节课件", LiteIcon.Folder),
    Exams("exams", "测试", LiteIcon.Exam),
    Forum("forum", "讨论", LiteIcon.Forum),
    Interact("interact", "问卷互动", LiteIcon.Poll),
    Bulletins("bulletins", "公告", LiteIcon.Bell),
    Rollcalls("rollcalls", "点名记录", LiteIcon.Attendance);

    companion object {
        fun restoreOrder(ids: List<String>): List<CourseSection> {
            val byId = entries.associateBy { it.id }
            return (ids.mapNotNull(byId::get) + entries).distinct()
        }
    }
}

internal fun List<CourseSection>.moveSection(from: Int, to: Int): List<CourseSection> {
    if (from !in indices || to !in indices) return this
    return toMutableList().apply { add(to, removeAt(from)) }
}

internal class CoursePageState(val course: Course) {
    val list = LazyListState()
    var section by mutableStateOf(CourseSection.Chapters)
    var chapterFilter by mutableIntStateOf(0)
    var interactFilter by mutableIntStateOf(0)
    val collapsedModules = mutableStateMapOf<Long, Boolean>()

    // null 表示尚未成功加载，真正的空课也是有效缓存。
    var hub by mutableStateOf<CourseHubData?>(null)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var request: Job? = null
}

/** 主线程使用。页面转场不取消加载，退出账号或淘汰课程时才释放对应任务。 */
internal class CourseBrowsing(
    private val scope: CoroutineScope,
    private val epoch: SessionEpoch,
    private val loadHub: suspend (Long, String) -> CourseHubData,
    private val onExpired: () -> Unit,
    private val onError: (String) -> Unit,
) {
    private val pages = LinkedHashMap<Long, CoursePageState>(8, .75f, true)
    var session by mutableLongStateOf(epoch.capture())
        private set

    init {
        scope.launch { epoch.changes.collect { syncSession() } }
    }

    private fun syncSession() {
        val current = epoch.capture()
        if (session == current) return
        session = current
        pages.values.forEach { it.request?.cancel() }
        pages.clear()
    }

    fun page(course: Course): CoursePageState {
        syncSession()
        return pages.getOrPut(course.id) {
            // 即使已从课程页返回首页，也可直接重进最近六门课程。
            if (pages.size >= 6) pages.remove(pages.keys.first())?.request?.cancel()
            CoursePageState(course)
        }
    }

    fun enter(page: CoursePageState) {
        if (page.hub == null && page.request?.isActive != true) refresh(page)
    }

    /** 仅在明确写入成功时同步已缓存的课程，普通浏览返回不发请求。 */
    fun changed(courseId: Long) {
        syncSession()
        pages[courseId]?.let { refresh(it, silent = true) }
    }

    fun refresh(page: CoursePageState, silent: Boolean = false) {
        syncSession()
        if (pages[page.course.id] !== page) return
        val ticket = session
        page.request?.cancel()
        page.loading = !silent || page.hub == null
        page.error = null
        page.request = scope.launch {
            try {
                val next = loadHub(page.course.id, page.course.name)
                if (isActive && ticket == epoch.capture()) {
                    page.hub = next
                    page.collapsedModules.keys.retainAll(next.modules.map { it.id }.toSet())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: SessionExpiredException) {
                if (isActive && ticket == epoch.capture()) onExpired()
            } catch (e: Exception) {
                if (isActive && ticket == epoch.capture()) {
                    if (page.hub == null) page.error = e.message ?: "加载课程失败"
                    else if (!silent) onError("课程刷新失败，已保留原内容")
                }
            } finally {
                if (isActive && ticket == epoch.capture()) page.loading = false
            }
        }
    }
}
