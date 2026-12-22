package top.nyqking.kb

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject

/** 宿主已生成的帐号散列是唯一身份输入；无学号、证书、Cookie 或账号名称。 */
internal data class SelectionScope(val profile: String, val term: String = SelectionRound.TERM) {
    init {
        require(profile.matches(Regex("[0-9a-f]{64}")))
        require(term.matches(Regex("""\d{4}-\d{4}-[12]""")))
    }
    val key get() = "$profile/$term"

    companion object {
        fun fromProfile(profile: String?) = profile?.let { runCatching { SelectionScope(it) }.getOrNull() }
    }
}

internal object SelectionCodec {
    fun encode(plan: SelectionPlan) = JSONObject().apply {
        put("version", 1)
        put("grade", plan.grade?.name)
        put("items", JSONArray().apply {
            for (item in plan.candidates) put(JSONObject().apply {
                put("id", item.id)
                put("favorite", item.favorite)
                put("planned", item.planned)
                val course = item.course
                put("name", course.name)
                put("code", course.code)
                put("section", course.section)
                put("teacher", course.teacher)
                put("category", course.category.name)
                put("credits", course.credits)
                put("part", course.part.name)
                put("meetings", JSONArray().apply {
                    for (m in course.meetings) put(JSONObject().apply {
                        put("day", m.slot.day)
                        put("start", m.slot.start)
                        put("end", m.slot.end)
                        put("room", m.room)
                        put("weeks", JSONArray(m.weeks.sorted()))
                    })
                })
            })
        })
    }.toString()

    fun decode(value: String): SelectionPlan {
        val root = JSONObject(value)
        require(root.getInt("version") == 1)
        val items = root.getJSONArray("items")
        return SelectionPlan(
            grade = if (root.has("grade")) SelectionRound.Grade.valueOf(root.getString("grade")) else null,
            candidates = List(items.length()) { i ->
                val row = items.getJSONObject(i)
                val times = row.getJSONArray("meetings")
                Candidate(
                    id = row.getString("id"), favorite = row.getBoolean("favorite"), planned = row.getBoolean("planned"),
                    course = TeachingClass(
                        name = row.getString("name"), code = row.getString("code"), section = row.getString("section"),
                        teacher = row.getString("teacher"), category = SelectionCategory.valueOf(row.getString("category")),
                        credits = if (row.has("credits")) row.getInt("credits") else null,
                        part = CoursePart.valueOf(row.getString("part")),
                        meetings = List(times.length()) { j ->
                            val m = times.getJSONObject(j)
                            val weeks = m.getJSONArray("weeks")
                            Meeting(
                                CourseSlot(m.getInt("day"), m.getInt("start"), m.getInt("end")),
                                List(weeks.length(), weeks::getInt).toSet(), m.getString("room"),
                            )
                        },
                    ),
                )
            },
        )
    }
}

/** 切号、退出、系统广播和界面写操作共用一个锁。旧界面和迟到的权限回调都不能复活已退出账号。 */
internal object SelectionStore {
    private const val ACTIVE = "active"
    private const val TARGET = "target"
    private const val WHEN = "opening"
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("usst_selection", Context.MODE_PRIVATE)
    private fun SharedPreferences.matches(scope: SelectionScope) = getString(ACTIVE, null) == scope.profile

    @Synchronized
    fun activate(ctx: Context, profile: String) {
        val scope = SelectionScope(profile)
        val p = prefs(ctx)
        if (p.matches(scope)) return
        WatchJobs.clear(ctx)
        selectionWatchDemo?.clear(ctx)
        cancel(ctx)
        p.edit { putString(ACTIVE, profile) }
    }

    @Synchronized
    fun detach(ctx: Context, clear: Boolean) {
        WatchJobs.clear(ctx)
        selectionWatchDemo?.clear(ctx)
        cancel(ctx)
        prefs(ctx).edit { if (clear) clear() else remove(ACTIVE) }
    }

    /** null 代表当前账号无权打开或格式损坏。永不以空清单覆盖损坏的记录。 */
    @Synchronized
    fun read(ctx: Context, scope: SelectionScope): SelectionPlan? {
        val p = prefs(ctx)
        if (!p.matches(scope)) return null
        val raw = p.getString(scope.key, null) ?: return SelectionPlan()
        return runCatching { SelectionCodec.decode(raw) }.getOrNull()
    }

    @Synchronized
    fun save(ctx: Context, scope: SelectionScope, plan: SelectionPlan): Boolean {
        val p = prefs(ctx)
        if (!p.matches(scope)) return false
        if (read(ctx, scope)?.grade != plan.grade) {
            if (p.getString(TARGET, null) == scope.key) cancel(ctx)
            if (WatchJobs.display.value?.owner == scope) WatchJobs.clear(ctx)
        }
        p.edit { putString(scope.key, SelectionCodec.encode(plan)) }
        return true
    }

    @Synchronized
    fun reminder(ctx: Context, scope: SelectionScope): Instant? {
        val p = prefs(ctx)
        if (!p.matches(scope) || p.getString(TARGET, null) != scope.key) return null
        return p.getLong(WHEN, 0).takeIf { it > 0 }?.let(Instant::ofEpochMilli)
    }

    @Synchronized
    fun enable(ctx: Context, scope: SelectionScope, opening: Instant, now: Instant = Instant.now()): Boolean {
        if (scope.term != SelectionRound.TERM || !SelectionAlarms.allowed(ctx)) return false
        val plan = read(ctx, scope) ?: return false
        if (SelectionRound.status(now, plan.grade).next != opening) return false
        cancel(ctx)
        prefs(ctx).edit {
            putString(TARGET, scope.key)
            putLong(WHEN, opening.toEpochMilli())
        }
        if (SelectionAlarms.schedule(ctx, opening)) return true
        cancel(ctx)
        return false
    }

    @Synchronized
    fun disable(ctx: Context, scope: SelectionScope) {
        if (prefs(ctx).matches(scope) && scope.term == SelectionRound.TERM) cancel(ctx)
    }

    private fun cancel(ctx: Context) {
        prefs(ctx).edit { remove(TARGET).remove(WHEN) }
        SelectionAlarms.cancel(ctx)
    }

    /** 开机、系统时间变化、进程恢复和闹钟触发均校验原目标。一次授权只对应一个具体开选时刻。 */
    @Synchronized
    fun reconcile(ctx: Context, now: Instant = Instant.now(), firedAt: Long? = null) {
        val p = prefs(ctx)
        if (!p.contains(TARGET)) return
        if (firedAt != null && p.getLong(WHEN, 0) != firedAt) return
        val active = p.getString(ACTIVE, null)
        val scope = SelectionScope.fromProfile(active) ?: return cancel(ctx)
        val opening = reminder(ctx, scope) ?: return cancel(ctx)
        val plan = read(ctx, scope) ?: return cancel(ctx)
        if (!SelectionRound.isOpening(opening, plan.grade) || !SelectionAlarms.allowed(ctx)) return cancel(ctx)
        if (now < opening) {
            if (!SelectionAlarms.schedule(ctx, opening)) cancel(ctx)
            return
        }
        cancel(ctx)
        // 系统可能延后送达；不要在档期已结束或长时间关机后弹过时的通知。
        if (now < opening.plusSeconds(15 * 60L) &&
            SelectionRound.status(now, plan.grade).phase == SelectionRound.Phase.OPEN
        ) SelectionAlarms.notifyOpening(ctx)
    }
}
