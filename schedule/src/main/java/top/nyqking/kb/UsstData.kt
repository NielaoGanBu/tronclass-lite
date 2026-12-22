package top.nyqking.kb

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import org.json.JSONArray
import org.json.JSONObject

/**
 * 按 NielaoGanBu/course-schedule 的 src/{usst,normalize}.mjs 转换上理正方教务数据。
 * 仅以白名单字段生成现有离线模型。原始响应、身份认证信息和学号不进入课程、成绩或分享内容。
 */
internal object UsstData {
    data class Term(val year: String, val code: String) {
        val fields get() = mapOf("xnm" to year, "xqm" to code)
    }

    private val range = Regex("""(\d+)\s*(?:[-–—~至]\s*(\d+))?""")
    private val calendarPattern = Regex("""(\d{4})-\d{4}学年(\d)学期[(（](\d{4}-\d{2}-\d{2})至(\d{4}-\d{2}-\d{2})[)）]""")
    private val examDate = Regex("""(\d{4}-\d{2}-\d{2})\s*[(（]?\s*(\d{1,2}:\d{2})\s*[-~至]\s*(\d{1,2}:\d{2})""")
    private val termNumbers = mapOf("3" to "1", "12" to "2", "16" to "3")
    private val passing = setOf("优秀", "良好", "中等", "及格", "合格", "通过", "优", "良", "中")
    private val buildings = listOf("一教", "二教", "三教", "四教", "五教", "综合楼", "公共实验楼")
    private val buildingName = Regex("""^[^\dA-Za-z]+(?:[A-Za-z]区)?""")

    fun term(date: LocalDate): Term = when (date.monthValue) {
        in 8..12 -> Term(date.year.toString(), "3")
        1 -> Term((date.year - 1).toString(), "3")
        else -> Term((date.year - 1).toString(), "12")
    }

    private fun JSONObject.text(vararg names: String): String =
        names.firstNotNullOfOrNull { key ->
            if (isNull(key)) null else optString(key).trim().takeIf { it.isNotEmpty() && it != "null" }
        }.orEmpty()

    private fun JSONArray.rows(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
    private fun JSONObject.studentNumber() = text("XH", "xh", "xh_id", "XH_ID")
    private fun Collection<String>.verifiedAccount(): String? {
        val ids = filter { it.isNotBlank() }.distinct()
        if (ids.size > 1) throw ScheduleApi.Rejected("教务返回了不同学号，已停止同步")
        return ids.firstOrNull()?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,40}")) }
    }

    fun account(raw: JSONObject): String? = buildList {
        add(raw.studentNumber())
        for (key in listOf("xsxx", "xsxxList", "studentInfo")) {
            raw.optJSONObject(key)?.let { add(it.studentNumber()) }
            raw.optJSONArray(key)?.rows()?.forEach { add(it.studentNumber()) }
        }
        raw.optJSONArray("kbList")?.rows()?.forEach { add(it.studentNumber()) }
    }.verifiedAccount()

    /** Only a student record carrying the verified number can supply the name. kbList.xm is a teacher. */
    fun studentName(raw: JSONObject, student: String): String? = buildList {
        for (key in listOf("xsxx", "xsxxList", "studentInfo")) {
            raw.optJSONObject(key)?.let { add(it) }
            raw.optJSONArray(key)?.rows()?.let { addAll(it) }
        }
    }.filter { it.studentNumber() == student }
        .mapNotNull { it.text("XM", "xm", "xsxm", "XSXM").takeIf { name -> name.isNotBlank() } }
        .distinct().singleOrNull()

    fun accountInRows(items: JSONArray) = items.rows().map { it.studentNumber() }.verifiedAccount()

    private fun span(text: String, max: Int): IntRange? {
        val m = range.find(text) ?: return null
        val start = m.groupValues[1].toIntOrNull() ?: return null
        val end = m.groupValues[2].ifEmpty { m.groupValues[1] }.toIntOrNull() ?: return null
        return (start..end).takeIf { start in 1..max && end in start..max }
    }

    fun weeks(text: String): List<Int> = text.split(',', '，', '、').flatMap { part ->
        (span(part, 64) ?: IntRange.EMPTY).filter { n ->
            ('单' !in part || n % 2 == 1) && ('双' !in part || n % 2 == 0)
        }
    }.distinct().sorted()

    fun campus(raw: JSONObject): String = raw.optJSONArray("kbList")?.rows().orEmpty()
        .map { it.text("xqh_id") }.filter { it.matches(Regex("[A-Za-z0-9_-]{1,12}")) }
        .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: "1"

    fun calendar(html: String, term: Term): JSONObject? {
        val m = calendarPattern.find(html)?.groupValues ?: return null
        if (term.year != m[1] || termNumbers[term.code] != m[2]) return null
        val start = LocalDate.parse(m[3])
        val end = LocalDate.parse(m[4])
        return if (end > start) JSONObject().put("start", m[3]).put("end", m[4]) else null
    }

    fun periods(rows: JSONArray): JSONArray? {
        val list = rows.rows().mapNotNull { row ->
            val n = row.optInt("jcmc")
            val start = row.text("qssj").padStart(5, '0')
            val end = row.text("jssj").padStart(5, '0')
            if (n !in 1..48 || !runCatching { LocalTime.parse(start) < LocalTime.parse(end) }.getOrDefault(false)) null
            else JSONObject().put("n", n).put("start", start).put("end", end).put("part", row.text("rsdmc"))
        }.sortedBy { it.getInt("n") }
        return list.takeIf { it.isNotEmpty() }?.let(::JSONArray)
    }

    fun exams(rows: JSONArray): JSONArray {
        val list = rows.rows().mapNotNull { row ->
            val name = row.text("kcmc").ifEmpty { return@mapNotNull null }
            val m = examDate.find(row.text("kssj"))?.groupValues
            fun shown(key: String) = row.text(key).takeUnless { "未放开" in it || "不可查" in it }.orEmpty()
            JSONObject().put("name", name).put("exam", row.text("ksmc"))
                .put("date", m?.get(1)).put("start", m?.get(2)?.padStart(5, '0'))
                .put("end", m?.get(3)?.padStart(5, '0')).put("room", shown("cdmc")).put("seat", shown("zwh"))
                .put("campus", shown("cdxqmc").ifEmpty { shown("xqmc") }).put("published", m != null)
        }.sortedWith(compareBy({ it.optString("date", "9999") }, { it.optString("start") }))
        if (rows.length() > 0 && list.isEmpty()) throw ScheduleApi.Rejected("考试信息格式异常")
        return JSONArray(list)
    }

    fun schedule(
        raw: JSONObject, term: Term, periods: JSONArray?, calendar: JSONObject?, exams: JSONArray?,
    ): JSONObject {
        val rows = raw.optJSONArray("kbList") ?: throw ScheduleApi.Rejected("教务没有返回课表，已保留原数据")
        val list = rows.rows().mapNotNull { row ->
            val day = row.optInt("xqj")
            val sections = span(row.text("jcs", "jc"), 48) ?: return@mapNotNull null
            if (day !in 1..7 || row.text("kcmc").isEmpty()) return@mapNotNull null
            val zcd = row.text("zcd")
            JSONObject().put("name", row.text("kcmc")).put("code", row.text("kch_id", "kch"))
                .put("teacher", row.text("xm", "jsxm")).put("room", row.text("cdmc"))
                .put("campus", row.text("xqmc")).put("day", day)
                .put("startSection", sections.first).put("endSection", sections.last)
                .put("weeks", JSONArray(weeks(zcd))).put("weeksText", zcd)
                .put("credit", row.text("xf")).put("assessment", row.text("khfsmc"))
                .put("classGroup", row.text("jxbmc"))
        }.sortedWith(compareBy({ it.getInt("day") }, { it.getInt("startSection") }, { it.getString("name") }))
        if (rows.length() > 0 && list.isEmpty()) throw ScheduleApi.Rejected("课程格式异常，已保留原课表")
        val extra = raw.optJSONArray("sjkList")?.rows().orEmpty()
            .map { it.text("sjkcgs", "qtkcgs", "kcmc") }.filter { it.isNotBlank() }
        return JSONObject().put("school", "usst").put("term", JSONObject(term.fields))
            .put("courses", JSONArray(list)).put("extra", JSONArray(extra)).put("periods", periods)
            .put("calendar", calendar).put("exams", exams).put("fetchedAt", Instant.now().toString())
    }

    fun grades(rows: JSONArray): JSONObject {
        val grades = rows.rows().mapNotNull { row ->
            val name = row.text("kcmc").ifEmpty { return@mapNotNull null }
            val year = row.text("xnm").toIntOrNull()
            val code = row.text("xqm")
            val number = row.text("xqmmc").ifEmpty { termNumbers[code] ?: code }
            val text = row.text("cj")
            val score = text.toDoubleOrNull()?.takeIf { it.isFinite() }
            val gpa = row.text("jd").toDoubleOrNull()?.takeIf { it.isFinite() }
                ?: score?.let(GradesMath::usstGpa) ?: if (text in setOf("不及格", "不合格", "缺考")) 0.0 else null
            JSONObject().put("name", name).put("courseId", row.text("kch_id", "kch").ifBlank { name })
                .put("termKey", if (year != null && number.isNotBlank()) "$year-$number" else "other")
                .put("termLabel", if (year == null) "其他学期" else "$year-${year + 1} 第${number.ifBlank { "?" }}学期")
                .put("credit", row.text("xf").toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0)
                .put("scoreText", text).put("scoreNum", score).put("gpa", gpa)
                .put("nature", row.text("kcxzmc", "kclbmc")).put("examType", row.text("ksxz"))
                .put("passed", if (score != null) score >= 60 else text in passing)
        }.sortedWith(compareByDescending<JSONObject> { it.getString("termKey") }
            .thenByDescending { it.getDouble("credit") }.thenBy { it.getString("name") })
        if (rows.length() > 0 && grades.isEmpty()) throw ScheduleApi.Rejected("成绩格式异常，已保留上次记录")
        return JSONObject().put("items", JSONArray(grades)).put("fetchedAt", Instant.now().toString())
    }

    fun rooms(rows: JSONArray): List<FreeRoom> = rows.rows().mapNotNull { row ->
        val name = row.text("cdmc").ifEmpty { return@mapNotNull null }
        val building = row.text("lhmc", "lh").ifEmpty { buildingName.find(name)?.value ?: "其他" }
        FreeRoom(name, building, row.text("xqmc"), row.optInt("zws"), row.text("cdlbmc"))
    }.distinctBy { it.name }.sortedWith(compareBy(
        { room -> buildings.indexOfFirst { room.building.startsWith(it) }.takeIf { it >= 0 } ?: 99 },
        { it.building }, { it.name },
    ))
}
