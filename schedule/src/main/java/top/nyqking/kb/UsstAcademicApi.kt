package top.nyqking.kb

import java.time.LocalDate
import java.util.concurrent.CancellationException
import org.json.JSONArray
import org.json.JSONObject

/** 上理版教务调用约定来自 course-schedule b96fd934 的 src/usst.mjs。 */
internal class UsstAcademicApi(
    private val portal: UsstPortal,
    private val today: LocalDate = LocalDate.now(SCHOOL_ZONE),
) {
    class Bundle(val student: String, val data: JSONObject, val grades: JSONObject?, val studentName: String?)
    private val term = UsstData.term(today)

    private fun rawSchedule(): JSONObject {
        val response = portal.read(
            "/jwglxt/kbcx/xskbcx_cxXsgrkb.html?gnmkdm=N2151",
            term.fields + mapOf("kzlx" to "ck", "xsdm" to ""),
        )
        if (response.trimStart().startsWith("<")) throw UsstPortal.SignInRequired()
        val raw = JSONObject(response)
        if (raw.optJSONArray("kbList") == null) throw ScheduleApi.Rejected("教务未返回有效课表")
        return raw
    }

    private fun rows(path: String, fields: Map<String, String>, count: Int, sort: String = ""): JSONArray {
        val result = JSONArray()
        for (page in 1..10) {
            val form = fields + mapOf(
                "_search" to "false", "nd" to System.currentTimeMillis().toString(),
                "queryModel.showCount" to count.toString(), "queryModel.currentPage" to page.toString(),
                "queryModel.sortName" to sort, "queryModel.sortOrder" to "asc", "time" to "0",
            )
            val body = portal.read(path, form)
            if (body.trimStart().startsWith("<")) throw UsstPortal.SignInRequired()
            val json = JSONObject(body)
            val items = json.optJSONArray("items") ?: throw ScheduleApi.Rejected("教务数据不完整")
            for (i in 0 until items.length()) result.put(items.getJSONObject(i))
            if (items.length() < count || page >= json.optInt("totalPage", 1)) return result
        }
        throw ScheduleApi.Rejected("教务返回的页数异常")
    }

    private fun gradeRows() = rows(
        "/jwglxt/cjcx/cjcx_cxDgXscj.html?doType=query&gnmkdm=N305005",
        mapOf("xnm" to "", "xqm" to ""), 200,
    )

    private fun verify(student: String?, expected: String?) {
        if (student.isNullOrBlank()) throw ScheduleApi.Rejected("教务未返回学号，已保留本机课表")
        if (expected != null && student != expected) {
            throw ScheduleApi.Rejected("学校登录与本机课表学号不同。请先备份并退出原课表账号。")
        }
    }

    /** 辅助接口失败时仍可得到本学期课程。取消和账号切换必须终止整个请求。 */
    private inline fun <T> optional(read: () -> T): T? = try {
        read()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        null
    }

    fun bundle(expected: String?): Bundle {
        val raw = rawSchedule()
        val owner = UsstData.account(raw)
        if (owner != null) verify(owner, expected)
        val grades = optional { gradeRows() }
        val gradeOwner = grades?.let(UsstData::accountInRows)
        val student = owner ?: gradeOwner
        verify(student, expected)
        if (gradeOwner != null) verify(gradeOwner, student)
        val campus = UsstData.campus(raw)
        val periods = optional {
            UsstData.periods(JSONArray(portal.read(
                "/jwglxt/kbcx/xskbcx_cxRjc.html?gnmkdm=N2151", term.fields + ("xqh_id" to campus),
            )))
        }
        val calendar = optional {
            UsstData.calendar(portal.read(
                "/jwglxt/xtgl/index_cxAreaFive.html?localeKey=zh_CN&gnmkdm=index", null,
            ), term)
        }
        val examRows = optional {
            rows(
                "/jwglxt/kwgl/kscx_cxXsksxxIndex.html?doType=query&gnmkdm=N358105",
                term.fields + mapOf("ksmcdmb_id" to "", "kch" to "", "kc" to "", "ksrq" to "", "kkbm_id" to ""),
                100,
            )
        }
        val examOwner = examRows?.let(UsstData::accountInRows)
        if (examOwner != null) verify(examOwner, student)
        val exams = examRows?.let { optional { UsstData.exams(it) } }
        val data = UsstData.schedule(raw, term, periods, calendar, exams)
        return Bundle(checkNotNull(student), data, grades?.let { optional { UsstData.grades(it) } },
            UsstData.studentName(raw, student))
    }

    fun studentName(expected: String): String? {
        val raw = rawSchedule()
        verify(UsstData.account(raw), expected)
        return UsstData.studentName(raw, expected)
    }

    fun grades(expected: String): JSONObject {
        val rows = gradeRows()
        verify(UsstData.accountInRows(rows) ?: UsstData.account(rawSchedule()), expected)
        return UsstData.grades(rows)
    }

    fun rooms(expected: String, week: Int, day: Int, sections: List<Int>): List<FreeRoom> {
        require(week in 1..25 && day in 1..7 && sections.isNotEmpty() && sections.all { it in 1..16 })
        val raw = rawSchedule()
        verify(UsstData.account(raw) ?: UsstData.accountInRows(gradeRows()), expected)
        val mask = sections.fold(0) { value, n -> value or (1 shl (n - 1)) }
        val fields = term.fields + mapOf(
            "fwzt" to "cx", "xqh_id" to UsstData.campus(raw), "cdlb_id" to "", "cdejlb_id" to "",
            "qszws" to "", "jszws" to "", "cdmc" to "", "lh" to "", "jyfs" to "0", "cdjylx" to "",
            "zcd" to (1 shl (week - 1)).toString(), "xqj" to day.toString(), "jcd" to mask.toString(),
        )
        return UsstData.rooms(rows(
            "/jwglxt/cdjy/cdjy_cxKxcdlb.html?doType=query&gnmkdm=N2155", fields, 120, "cdbh",
        ))
    }
}
