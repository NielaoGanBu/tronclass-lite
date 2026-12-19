package top.nyqking.kb

import android.content.Context
import java.io.IOException
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject

data class FreeRoom(
    val name: String,
    val building: String,
    val campus: String,
    val seats: Int,
    val type: String,
)

object ScheduleApi {
    class Rejected(message: String) : IOException(message)

    // 演示数据只存在于 debug 的 assets。生产服务没有 /api/demo，不向其发送演示请求。
    private fun demoData(context: Context): JSONObject {
        check(BuildConfig.DEBUG)
        return context.assets.open("kb_demo.json").bufferedReader().use { JSONObject(it.readText()) }
    }

    fun demo(context: Context): JSONObject {
        val data = demoData(context)
        val today = LocalDate.now(SCHOOL_ZONE)
        val start = today.minusDays(today.dayOfWeek.value - 1L).minusWeeks(5)
        val courses = data.getJSONArray("courses")
        for (i in 0 until courses.length()) {
            courses.getJSONObject(i).put("weeks", JSONArray((1..16).toList())).put("weeksText", "1-16周")
        }
        val exams = data.getJSONArray("exams")
        for (i in 0 until exams.length()) {
            exams.getJSONObject(i).put("date", today.plusDays(7L + i * 3L).toString())
        }
        return JSONObject().put("school", "usst")
            .put("term", JSONObject().put("xnm", start.year.toString()).put("xqm", "3"))
            .put("calendar", JSONObject().put("start", start.toString()))
            .put("courses", courses).put("exams", exams)
    }

    fun demoGrades(context: Context): JSONObject = demoData(context).getJSONObject("grades")

    fun demoFreeRooms(context: Context): List<FreeRoom> = parseFreeRooms(demoData(context))

    fun parseFreeRooms(json: JSONObject): List<FreeRoom> {
        val arr = json.optJSONArray("rooms") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val name = o.optString("name").trim()
            if (name.isEmpty()) return@mapNotNull null
            FreeRoom(
                name = name,
                building = o.optString("building", "其他"),
                campus = o.optString("campus"),
                seats = o.optInt("seats", 0),
                type = o.optString("type"),
            )
        }
    }
}
