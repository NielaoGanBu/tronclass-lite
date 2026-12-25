package top.nyqking.tronclasslite.data

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.SocketTimeoutException

/** 只有显式空数组才表示没有记录。错误页、缺字段或损坏的记录不能清空上次结果。 */
internal fun JsonElement.requireRows(key: String): List<JsonObject> {
    fun invalid(): Nothing = throw ApiException("列表格式异常，请稍后重试")
    val rows = takeIf { it.isJsonObject }?.asJsonObject?.get(key)
        ?.takeIf { it.isJsonArray }?.asJsonArray ?: invalid()
    val objects = rows.mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
    if (objects.isEmpty() && rows.size() != 0) invalid()
    return objects
}

/** 只为首页三个使用 id 的数据集验证键。课程跨页共用 seen，保留每个有效 ID 的第一条。 */
internal fun JsonElement.homeRows(
    key: String,
    seen: MutableSet<Long> = mutableSetOf(),
): List<Pair<Long, JsonObject>> {
    val rows = requireRows(key)
    val valid = rows.mapNotNull { row ->
        val id = row.get("id")?.takeIf { it.isJsonPrimitive }?.asString?.toLongOrNull()
        if (id != null && id > 0L) id to row else null
    }
    if (rows.isNotEmpty() && valid.isEmpty()) throw ApiException("缺少有效记录编号")
    return valid.filter { (id, _) -> seen.add(id) }
}

internal fun refreshError(label: String, error: Throwable): String = when (error) {
    is SocketTimeoutException -> "${label}同步超时，请稍后重试"
    else -> "${label}同步失败，请稍后重试"
}

internal data class HomeSnapshot(
    val semesters: List<Semester> = emptyList(),
    val selectedSemesterId: Long? = null,
    val courses: List<Course> = emptyList(),
    val todos: List<TodoItem> = emptyList(),
    val loadingCourses: Boolean = false,
    val loadingTodos: Boolean = false,
    val courseError: String? = null,
    val todoError: String? = null,
)

/**
 * 主线程调用。课程和待办各自启动、处理错误，待办失败或阻塞都不影响课程就绪回调。
 * 先使旧任务失效再取消：即使底层 I/O 迟到，结果、报错和 finally 也不能跨学期/账号回写。
 */
internal class HomeRefresh(
    private val scope: CoroutineScope,
    private val semesters: suspend () -> List<Semester>,
    private val courses: suspend (Long?) -> List<Course>,
    private val todos: suspend () -> List<TodoItem>,
    private val onState: (HomeSnapshot) -> Unit,
    private val onCoursesReady: (semesterChanged: Boolean, userInitiated: Boolean) -> Unit,
    private val onExpired: () -> Unit,
    private val onError: (String) -> Unit,
) {
    private var state = HomeSnapshot()
        set(value) {
            field = value
            onState(value)
        }
    private var courseJob: Job? = null
    private var todoJob: Job? = null
    private var pendingSemesterId: Long? = null
    private var courseGeneration = 0L
    private var todoGeneration = 0L
    // 缓存里的学期只用来先显示。首次同步仍按学校当前学期选，否则换学期后会一直停在旧学期。
    private var restored = false

    /** 显示上次的内容，不触发请求和就绪回调。 */
    fun restore(saved: HomeSnapshot) {
        restored = true
        state = HomeSnapshot(saved.semesters, saved.selectedSemesterId, saved.courses, saved.todos)
    }

    fun clear() {
        restored = false
        courseGeneration++
        todoGeneration++
        courseJob?.cancel()
        todoJob?.cancel()
        pendingSemesterId = null
        state = HomeSnapshot()
    }

    fun refresh(userInitiated: Boolean) {
        val gen = ++todoGeneration
        todoJob?.cancel()
        loadCourses(pendingSemesterId ?: state.selectedSemesterId.takeUnless { restored }, reloadSemesters = true, userInitiated)
        // Main.immediate 下课程请求也可能同步过期并触发 clear()。
        if (gen != todoGeneration) return
        state = state.copy(loadingTodos = true)
        todoJob = scope.launch {
            try {
                val items = todos()
                if (isActive && gen == todoGeneration) state = state.copy(todos = items, todoError = null)
            } catch (e: CancellationException) {
                throw e
            } catch (_: SessionExpiredException) {
                if (isActive && gen == todoGeneration) onExpired()
            } catch (e: Exception) {
                if (isActive && gen == todoGeneration) {
                    val message = refreshError("待办", e)
                    state = state.copy(todoError = message)
                    onError(message)
                }
            } finally {
                if (gen == todoGeneration) state = state.copy(loadingTodos = false)
            }
        }
    }

    fun switchSemester(id: Long) {
        if (id == (pendingSemesterId ?: state.selectedSemesterId)) return
        restored = false
        loadCourses(id, reloadSemesters = false, userInitiated = false)
    }

    private fun loadCourses(id: Long?, reloadSemesters: Boolean, userInitiated: Boolean) {
        val gen = ++courseGeneration
        courseJob?.cancel()
        pendingSemesterId = id
        state = state.copy(loadingCourses = true)
        courseJob = scope.launch {
            try {
                val terms = if (reloadSemesters) semesters() else state.semesters
                ensureActive()
                val selected = id?.takeIf { target -> terms.any { it.id == target } }
                    ?: terms.firstOrNull { it.isActive }?.id ?: terms.firstOrNull()?.id
                val items = courses(selected)
                if (!isActive || gen != courseGeneration) return@launch
                val changed = state.selectedSemesterId != selected
                restored = false
                // 标签和列表一次提交；切换失败时保留原学期，允许重试同一目标。
                state = state.copy(
                    semesters = terms, selectedSemesterId = selected, courses = items, courseError = null,
                )
                onCoursesReady(changed, userInitiated)
            } catch (e: CancellationException) {
                throw e
            } catch (_: SessionExpiredException) {
                if (isActive && gen == courseGeneration) onExpired()
            } catch (e: Exception) {
                if (isActive && gen == courseGeneration) {
                    val message = refreshError(if (reloadSemesters) "课程" else "所选学期课程", e)
                    state = state.copy(courseError = message)
                    onError(message)
                }
            } finally {
                if (gen == courseGeneration) {
                    pendingSemesterId = null
                    state = state.copy(loadingCourses = false)
                }
            }
        }
    }
}
