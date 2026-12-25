package top.nyqking.tronclasslite.data

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** 上次同步的首页内容，只为下次打开时立即显示。是否仍在登录由随后的后台请求确认。 */
internal data class CachedHome(val name: String, val home: HomeSnapshot)

/** 手写字段名，不依赖混淆后的类成员。任何一处不符合格式就整份作废，不拼凑。 */
internal object HomeCache {
    private const val VERSION = 1

    fun encode(value: CachedHome): String = JsonObject().apply {
        addProperty("v", VERSION)
        addProperty("name", value.name)
        value.home.selectedSemesterId?.let { addProperty("semester", it) }
        add("semesters", rows(value.home.semesters) {
            addProperty("id", it.id)
            addProperty("name", it.name)
            addProperty("active", it.isActive)
        })
        add("courses", rows(value.home.courses) { course ->
            addProperty("id", course.id)
            addProperty("name", course.name)
            addProperty("full", course.fullName)
            addProperty("code", course.code)
            addProperty("dept", course.department)
            add("teachers", JsonArray().apply { course.instructors.forEach(::add) })
            course.semesterId?.let { addProperty("semester", it) }
        })
        add("todos", rows(value.home.todos) { todo ->
            addProperty("id", todo.id)
            addProperty("title", todo.title)
            addProperty("type", todo.type)
            addProperty("course", todo.courseId)
            addProperty("courseName", todo.courseName)
            addProperty("courseCode", todo.courseCode)
            todo.endTime?.let { addProperty("end", it) }
            addProperty("locked", todo.isLocked)
        })
    }.toString()

    fun decode(text: String): CachedHome? = runCatching {
        val root = JsonParser.parseString(text).asJsonObject
        check(root.get("v").asInt == VERSION)
        fun JsonObject.text(key: String) = get(key).asString
        fun <T> list(key: String, read: (JsonObject) -> T) = root.getAsJsonArray(key).map { read(it.asJsonObject) }
        CachedHome(
            root.text("name"),
            HomeSnapshot(
                semesters = list("semesters") { Semester(it.get("id").asLong, it.text("name"), it.get("active").asBoolean) },
                selectedSemesterId = root.get("semester")?.asLong,
                courses = list("courses") {
                    Course(
                        id = it.get("id").asLong, name = it.text("name"), fullName = it.text("full"), code = it.text("code"),
                        department = it.text("dept"), instructors = it.getAsJsonArray("teachers").map { name -> name.asString },
                        semesterId = it.get("semester")?.asLong,
                    )
                },
                todos = list("todos") {
                    TodoItem(
                        id = it.get("id").asLong, title = it.text("title"), type = it.text("type"), courseId = it.get("course").asLong,
                        courseName = it.text("courseName"), courseCode = it.text("courseCode"), endTime = it.get("end")?.asString,
                        isLocked = it.get("locked").asBoolean,
                    )
                },
            ),
        )
    }.getOrNull()

    private fun <T> rows(items: List<T>, write: JsonObject.(T) -> Unit) =
        JsonArray().apply { items.forEach { item -> add(JsonObject().apply { write(item) }) } }
}
