package top.nyqking.kb

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * 自己加的日程和作业截止（DDL），只存在本机 agenda.json。
 * - 日程：某天几点到几点，可每周重复到某天为止（实验、社团、家教…）；
 * - 作业：某个时间截止，可以挂在某门课下面，完成后打勾。
 */
data class AgendaItem(
    val id: String = UUID.randomUUID().toString(),
    val kind: Kind,
    val title: String,
    val note: String = "",
    /** 关联的课程名（可空） */
    val course: String = "",
    val place: String = "",
    /** 日程：开始那天；作业：截止那天 */
    val date: LocalDate,
    /** 日程：开始时间；作业：截止时间 */
    val start: LocalTime,
    /** 日程的结束时间 */
    val end: LocalTime? = null,
    /** 日程每周重复 */
    val weekly: Boolean = false,
    /** 每周重复到这天为止（含），null 表示到学期结束 */
    val until: LocalDate? = null,
    val done: Boolean = false,
    /** 提前多少分钟提醒，-1 不提醒 */
    val remind: Int = 15,
) {
    enum class Kind { EVENT, TASK }

    val dueAt: LocalDateTime get() = date.atTime(start)

    /** 日程在这天是否发生 */
    fun occursOn(d: LocalDate): Boolean = when {
        kind != Kind.EVENT -> false
        !weekly -> d == date
        d.isBefore(date) -> false
        until != null && d.isAfter(until) -> false
        else -> d.dayOfWeek == date.dayOfWeek
    }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("kind", kind.name)
        .put("title", title)
        .put("note", note)
        .put("course", course)
        .put("place", place)
        .put("date", date.toString())
        .put("start", start.toString())
        .put("end", end?.toString() ?: JSONObject.NULL)
        .put("weekly", weekly)
        .put("until", until?.toString() ?: JSONObject.NULL)
        .put("done", done)
        .put("remind", remind)

    companion object {
        fun fromJson(o: JSONObject): AgendaItem? = runCatching {
            AgendaItem(
                id = o.getString("id"),
                kind = Kind.valueOf(o.getString("kind")),
                title = o.getString("title"),
                note = o.optString("note"),
                course = o.optString("course"),
                place = o.optString("place"),
                date = LocalDate.parse(o.getString("date")),
                start = LocalTime.parse(o.getString("start")),
                end = o.optString("end").takeIf { it.isNotEmpty() && it != "null" }?.let(LocalTime::parse),
                weekly = o.optBoolean("weekly"),
                until = o.optString("until").takeIf { it.isNotEmpty() && it != "null" }?.let(LocalDate::parse),
                done = o.optBoolean("done"),
                remind = o.optInt("remind", 15),
            )
        }.getOrNull()
    }
}

/** 某天发生的一次日程 */
data class AgendaOccurrence(val item: AgendaItem, val date: LocalDate) {
    val startAt: LocalDateTime get() = date.atTime(item.start)
    val endAt: LocalDateTime get() = date.atTime(item.end ?: item.start)
}

object Agenda {
    private const val FILE = "agenda.json"

    private fun file(ctx: Context) = AtomicFile(File(ctx.filesDir, FILE))

    @Synchronized
    fun load(ctx: Context): List<AgendaItem> = runCatching {
        val arr = JSONArray(file(ctx).readFully().toString(Charsets.UTF_8))
        (0 until arr.length()).mapNotNull { AgendaItem.fromJson(arr.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    @Synchronized
    private fun save(ctx: Context, items: List<AgendaItem>) {
        val f = file(ctx)
        val out = f.startWrite()
        try {
            out.write(JSONArray(items.map { it.toJson() }).toString().toByteArray(Charsets.UTF_8))
            f.finishWrite(out)
        } catch (e: Exception) {
            f.failWrite(out)
            throw e
        }
    }

    @Synchronized
    fun upsert(ctx: Context, item: AgendaItem) {
        val list = load(ctx).filterNot { it.id == item.id } + item
        save(ctx, list)
    }

    @Synchronized
    fun delete(ctx: Context, id: String) = save(ctx, load(ctx).filterNot { it.id == id })

    @Synchronized
    fun setDone(ctx: Context, id: String, done: Boolean) =
        save(ctx, load(ctx).map { if (it.id == id) it.copy(done = done) else it })

    @Synchronized
    fun clear(ctx: Context) {
        file(ctx).delete()
    }

    fun eventsOn(items: List<AgendaItem>, date: LocalDate): List<AgendaOccurrence> =
        items.filter { it.occursOn(date) }.map { AgendaOccurrence(it, date) }.sortedBy { it.item.start }

    /** 没做完、在 [until] 之前截止的作业（包括已经过期的） */
    fun openTasks(items: List<AgendaItem>, until: LocalDateTime): List<AgendaItem> =
        items.filter { it.kind == AgendaItem.Kind.TASK && !it.done && !it.dueAt.isAfter(until) }.sortedBy { it.dueAt }

    /** 某周（周一起）里发生的日程和截止的作业 */
    fun inRange(items: List<AgendaItem>, from: LocalDate, to: LocalDate): List<Pair<LocalDate, AgendaItem>> {
        val out = mutableListOf<Pair<LocalDate, AgendaItem>>()
        var d = from
        while (!d.isAfter(to)) {
            for (it in items) {
                if (it.kind == AgendaItem.Kind.EVENT && it.occursOn(d)) out += d to it
                if (it.kind == AgendaItem.Kind.TASK && it.date == d) out += d to it
            }
            d = d.plusDays(1)
        }
        return out.sortedWith(compareBy({ it.first }, { it.second.start }))
    }
}
