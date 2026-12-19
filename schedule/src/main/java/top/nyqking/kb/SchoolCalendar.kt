package top.nyqking.kb

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import org.json.JSONObject

/**
 * 校历：放假和调休。两份来源合并：
 * - 学校：kb.nyqking.top/calendar.json（仓库 web/calendar.json），App 内置一份兜底（assets/calendar.json），
 *   打开 App 时每 12 小时最多联网更新一次；
 * - 我设的：用户在 App 里手动加的，只存在本机（calendar_local.json），同一天以“我设的”为准，
 *   还可以把学校的某一条“不按这条”（normal）。
 *
 * 格式：{ "days": { "2026-10-01": { "off": true, "name": "国庆节" },
 *                   "2026-10-10": { "as": "2026-10-07", "name": "国庆调休" },
 *                   "2026-10-02": { "normal": true } } }     ← normal 只出现在本机那份
 * - off：这天停课；
 * - as：这天按另一天的课表上课（调休补课），周次和「不得翘课」标记都跟着那一天走；
 * - normal：这天照常上课，忽略学校那份校历里的安排。
 */
class SchoolCalendar(private val days: Map<LocalDate, Day>) {
    data class Day(val off: Boolean, val asDate: LocalDate?, val name: String, val local: Boolean = false)

    operator fun get(date: LocalDate): Day? = days[date]

    val isEmpty: Boolean get() = days.isEmpty()

    /** 补课的实际日期可能不在原来的排课周内，供课表枚举候选日。 */
    internal val makeupDates: List<LocalDate> = days.mapNotNull { (date, day) ->
        date.takeIf { day.asDate != null && !day.off }
    }

    /** 设置页用：一天在两份来源里各是什么 */
    data class Entry(val date: LocalDate, val school: Day?, val mine: Day?, val ignoresSchool: Boolean) {
        /** 实际生效的安排；null 表示照常上课 */
        val effective: Day? get() = if (ignoresSchool) null else mine ?: school
    }

    companion object {
        val EMPTY = SchoolCalendar(emptyMap())

        private const val FILE = "calendar.json"
        private const val LOCAL_FILE = "calendar_local.json"
        private const val ASSET = "calendar.json"
        private const val PREFS = "school_calendar"
        private const val KEY_CHECKED = "checked_at"
        private const val REFRESH_MS = 12 * 3600_000L

        @Volatile
        private var cached: Pair<String, SchoolCalendar>? = null

        private fun file(ctx: Context) = AtomicFile(File(ctx.filesDir, FILE))
        private fun localFile(ctx: Context) = AtomicFile(File(ctx.filesDir, LOCAL_FILE))

        /** 一份校历文件 → 日期到安排；normal 的日期对应 null */
        private fun parseRaw(text: String, local: Boolean): Map<LocalDate, Day?> {
            val days = JSONObject(text).optJSONObject("days") ?: return emptyMap()
            val map = mutableMapOf<LocalDate, Day?>()
            for (k in days.keys()) {
                val date = runCatching { LocalDate.parse(k) }.getOrNull() ?: continue
                val o = days.optJSONObject(k) ?: continue
                if (local && o.optBoolean("normal", false)) {
                    map[date] = null
                    continue
                }
                val asDate = o.optString("as").takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                    ?.takeIf { it != date }
                val off = o.optBoolean("off", false)
                if (!off && asDate == null) continue
                map[date] = Day(off = off && asDate == null, asDate = asDate, name = o.optString("name"), local = local)
            }
            return map
        }

        fun parse(text: String): SchoolCalendar = SchoolCalendar(parseRaw(text, local = false).filterValues { it != null }.mapValues { it.value!! })

        /** 学校那份合并本机那份：本机的同一天覆盖学校的，normal 删掉学校那天的安排 */
        fun merge(schoolText: String?, localText: String?): SchoolCalendar {
            val school = schoolText?.let { runCatching { parseRaw(it, local = false) }.getOrNull() }.orEmpty()
            val mine = localText?.let { runCatching { parseRaw(it, local = true) }.getOrNull() }.orEmpty()
            val merged = mutableMapOf<LocalDate, Day>()
            school.forEach { (d, day) -> if (day != null) merged[d] = day }
            mine.forEach { (d, day) -> if (day == null) merged.remove(d) else merged[d] = day }
            // 调休补课的“源日期”本身不能也是调休日，否则会越绕越远：这种情况把补课那天当作停课
            for ((d, day) in merged.toMap()) {
                val src = day.asDate ?: continue
                if (merged[src]?.asDate != null) merged[d] = day.copy(off = true, asDate = null)
            }
            return SchoolCalendar(merged)
        }

        private fun schoolText(ctx: Context): String? =
            runCatching { file(ctx).readFully().toString(Charsets.UTF_8) }.getOrNull()
                ?: runCatching { ctx.assets.open(ASSET).use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()

        private fun localText(ctx: Context): String? =
            runCatching { localFile(ctx).readFully().toString(Charsets.UTF_8) }.getOrNull()

        /** 读当前生效的校历（内存缓存，任一份文件内容变了才重新解析） */
        fun get(ctx: Context): SchoolCalendar {
            val school = schoolText(ctx)
            val local = localText(ctx)
            val key = "${school.orEmpty()}\u0000${local.orEmpty()}"
            cached?.let { (k, cal) -> if (k == key) return cal }
            val cal = runCatching { merge(school, local) }.getOrElse {
                Log.w("SchoolCalendar", "Bad calendar", it)
                EMPTY
            }
            cached = key to cal
            return cal
        }

        /** 设置页列表：两份来源里出现过的每一天 */
        @Synchronized
        fun entries(ctx: Context): List<Entry> {
            val school = schoolText(ctx)?.let { runCatching { parseRaw(it, local = false) }.getOrNull() }.orEmpty()
            val mine = localText(ctx)?.let { runCatching { parseRaw(it, local = true) }.getOrNull() }.orEmpty()
            return (school.keys + mine.keys).sorted().map { d ->
                Entry(
                    date = d,
                    school = school[d],
                    mine = mine[d],
                    ignoresSchool = mine.containsKey(d) && mine[d] == null,
                )
            }
        }

        @Synchronized
        internal fun clearLocal(ctx: Context) {
            localFile(ctx).delete()
            cached = null
        }

        private fun editLocal(ctx: Context, edit: (JSONObject) -> Unit) {
            val f = localFile(ctx)
            val root = localText(ctx)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
            val days = root.optJSONObject("days") ?: JSONObject()
            edit(days)
            root.put("days", days)
            val out = f.startWrite()
            try {
                out.write(root.toString(2).toByteArray(Charsets.UTF_8))
                f.finishWrite(out)
            } catch (e: Exception) {
                f.failWrite(out)
                throw e
            }
        }

        /** 本机设一天：停课，或按 [asDate] 那天的课上课 */
        @Synchronized
        fun setMine(ctx: Context, date: LocalDate, asDate: LocalDate?, name: String) {
            require(asDate != date) { "补课日期不能和这天相同" }
            editLocal(ctx) { days ->
                val o = JSONObject().put("name", name.trim())
                if (asDate != null) o.put("as", asDate.toString()) else o.put("off", true)
                days.put(date.toString(), o)
            }
        }

        /** 这天照常上课，忽略学校那份里的安排 */
        @Synchronized
        fun ignoreSchool(ctx: Context, date: LocalDate) = editLocal(ctx) { days ->
            days.put(date.toString(), JSONObject().put("normal", true))
        }

        /** 删掉本机对这天的设置（恢复成学校那份） */
        @Synchronized
        fun removeMine(ctx: Context, date: LocalDate) = editLocal(ctx) { days -> days.remove(date.toString()) }

        /**
         * 联网更新学校那份校历，阻塞调用（放 IO 线程）。内容有变化返回 true。
         * force=false 时 12 小时内只查一次。
         */
        fun refresh(ctx: Context, force: Boolean = false): Boolean {
            val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            if (!force && now - prefs.getLong(KEY_CHECKED, 0L) < REFRESH_MS) return false
            val text = runCatching {
                val c = (URL(BuildConfig.SITE_ORIGIN + "/calendar.json").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8_000
                    readTimeout = 8_000
                    useCaches = false
                    instanceFollowRedirects = false
                    setRequestProperty("Accept", "application/json")
                }
                try {
                    if (c.responseCode != HttpURLConnection.HTTP_OK) return false
                    c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                } finally {
                    c.disconnect()
                }
            }.getOrNull() ?: return false
            if (runCatching { parse(text) }.isFailure) return false
            prefs.edit().putLong(KEY_CHECKED, now).apply()
            if (text == schoolText(ctx)) return false
            val f = file(ctx)
            val out = f.startWrite()
            try {
                out.write(text.toByteArray(Charsets.UTF_8))
                f.finishWrite(out)
            } catch (e: Exception) {
                f.failWrite(out)
                return false
            }
            return true
        }
    }
}
