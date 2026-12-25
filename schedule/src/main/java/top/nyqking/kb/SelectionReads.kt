package top.nyqking.kb

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.StringReader
import java.net.URI
import java.net.URLEncoder

/** 只承认本次官网页面实际发出过的查询。不存在任意 URL、提交或退换课入口。 */
internal enum class SelectionRead(name: String) {
    // 教学班明细在官网脚本里用的是 zzxkyzbjk_ 前缀，与其余查询不同。
    COURSES("zzxkyzb_cxZzxkYzbPartDisplay"), CLASSES("zzxkyzbjk_cxJxbWithKchZzxkYzb"),
    CHOSEN("zzxkyzb_cxZzxkYzbChoosedDisplay"), DISPLAY("zzxkyzb_cxZzxkYzbDisplay");

    val path = "/jwglxt/xsxk/$name.html"

    companion object {
        fun allowedResource(url: String, method: String): Boolean = runCatching {
            val u = URI(url)
            val path = u.rawPath
            if (u.scheme != "https" || u.rawAuthority != "jwgl.usst.edu.cn" || u.normalize() != u ||
                '%' in path || '\\' in path || method !in listOf("GET", "POST")) return false
            if (u.query.orEmpty().split('&').any { it.startsWith("gnmkdm=") && it != "gnmkdm=N253512" }) return false
            if (entries.any { path == it.path }) return true
            if (path == "/jwglxt/xsxk/zzxkyzb_cxZzxkYzbChoosed.html") return true
            method == "GET" && (url == SelectionRound.ENTRY || path.substringAfterLast('.').lowercase() in
                setOf("css", "js", "png", "jpg", "gif", "svg", "woff", "woff2", "ttf", "ico", "eot", "webp"))
        }.getOrDefault(false)
    }
}

internal class SelectionRequest private constructor(
    val kind: SelectionRead, private val path: String, private val form: Map<String, String>?,
    val course: String?, val category: String?, val explicitTerm: Boolean,
    private val csrf: Boolean,
) {
    val isPost get() = form != null
    val fullRosterQuery get() = kind == SelectionRead.CHOSEN && isPost && explicitTerm &&
        form!!.all { (key, value) -> value.isBlank() || key in setOf("xkxnm", "xkxqm", "gnmkdm", "xh", "su",
            "xh_id", "xkkz_id", "xklc", "zyh_id", "njdm_id", "_") }
    fun field(key: String) = form?.get(key)
    fun display(portal: UsstPortal, token: String): Map<String, String> {
        require(kind == SelectionRead.DISPLAY && category == "10")
        return SelectionControls.page(portal.read(path, checkNotNull(form) + ("csrftoken" to token)))
    }
    fun read(portal: UsstPortal, currentToken: String? = null): JsonElement {
        val send = if (csrf || currentToken != null) {
            val fresh = currentToken ?: SelectionControls.token(portal.selectionPage().body)
            checkNotNull(form) + ("csrftoken" to fresh)
        } else form
        return SelectionReads.json(portal.read(path, send))
    }

    companion object {
        // 未识别的筛选条件可以展示本次网页结果，但不得擅自丢弃参数后继续后台请求。
        private val keyPattern = Regex("[a-zA-Z][a-zA-Z0-9_]{0,39}|_")
        private val forbidden = Regex("(?i)token|cookie|secret|password|passwd|session|ticket|auth|captcha|csrf|sign|nonce|yzm|action|save|delete|redirect|callback|method|operation|dotype")
        private fun fields(source: JsonObject, student: String): Map<String, String> {
            require(source.size() <= 120)
            return source.entrySet().associate { (key, value) ->
                require(keyPattern.matches(key) && !forbidden.containsMatchIn(key))
                require(value.isJsonPrimitive && value.asJsonPrimitive.isString)
                val raw = value.asString
                require(raw.length <= 1024 && raw.none(Char::isISOControl))
                when (key.lowercase()) {
                    "xh", "su", "xh_id" -> require(raw.isBlank() || raw == student)
                    "xkxnm" -> require(raw == "2026")
                    "xkxqm" -> require(raw == "12")
                    "gnmkdm" -> require(raw == "N253512")
                }
                key to raw
            }
        }

        fun parse(kind: SelectionRead, record: JsonObject, student: String): SelectionRequest? {
            if (!record.has("query") || !record.has("form")) return null
            val query = fields(record.getAsJsonObject("query"), student)
            val form = fields(record.getAsJsonObject("form"), student)
            require(form.keys.intersect(query.keys).all { form[it] == query[it] })
            val args = query + form
            val method = record.text("method")
            require(method == "POST" || (method == "GET" && form.isEmpty()))
            if (args["gnmkdm"] != "N253512") return null
            if (kind == SelectionRead.CHOSEN && query.keys.any { it !in setOf("gnmkdm", "su", "_", "xkxnm", "xkxqm") })
                return null
            val suffix = query.entries.joinToString("&") { (key, value) ->
                "$key=${URLEncoder.encode(value, "UTF-8")}"
            }
            return SelectionRequest(kind, kind.path + if (suffix.isEmpty()) "" else "?$suffix",
                form.takeIf { method == "POST" }, args["kch_id"], args["kklxdm"],
                args["xkxnm"] == "2026" && args["xkxqm"] == "12", record.text("csrf") == "1")
        }
    }
}

internal data class OfficialCourse(
    val id: String, val name: String, val code: String, val credits: Int? = null,
    val request: SelectionRequest? = null, val controls: Map<String, String> = emptyMap(),
)
internal data class OfficialSection(
    val target: WatchTarget, val seats: SeatCount?, val time: String, val room: String, val request: SelectionRequest?,
    val controls: Map<String, String> = emptyMap(),
)
internal data class ChosenSection(val course: String, val section: String, val label: String, val time: String,
    val credits: Int? = null, val code: String = "", val name: String = label, val className: String = "",
    val teacher: String = "", val room: String = "")
internal class SelectionSnapshot(
    val scope: SelectionScope, val grade: String, val open: Boolean,
    val courses: List<OfficialCourse>, val sections: List<OfficialSection>,
    val chosen: List<ChosenSection>?, val chosenRequest: SelectionRequest?,
    val controls: Map<String, String> = emptyMap(),
    val display: SelectionRequest? = null,
)

internal fun JsonObject.text(key: String): String {
    val v = get(key) ?: return ""
    if (v.isJsonNull) return ""
    require(v.isJsonPrimitive && !v.asJsonPrimitive.isBoolean)
    return v.asString.trim().also { require(it.length <= 2048) }
}

private fun String.display() = replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim()

/** 教师字段为「工号/姓名/职称」，多人以分号分隔。只显示姓名。 */
private fun teachers(raw: String) = raw.display().split(';').map { item ->
    if ('/' in item) item.split('/')[1].trim() else item.trim()
}.filter(String::isNotEmpty).distinct().joinToString("、").take(80)

internal object SelectionReads {
    fun json(body: String): JsonElement {
        require(body.length in 1..2_000_000)
        val head = body.trimStart()
        if (head.startsWith('<') || head.firstOrNull() !in listOf('[', '{')) throw WatchFailure(WatchBlock.CHALLENGE)
        // JsonObject 会覆盖重名字段，尤其不能把矛盾的 flag、余量或班号当作有效值。
        JsonReader(StringReader(body)).use {
            it.strictness = Strictness.STRICT
            unique(it, 0)
            require(it.peek() == JsonToken.END_DOCUMENT)
        }
        return JsonReader(StringReader(body)).use {
            it.strictness = Strictness.STRICT
            JsonParser.parseReader(it).also { _ -> require(it.peek() == JsonToken.END_DOCUMENT) }
        }
    }

    private fun unique(reader: JsonReader, depth: Int) {
        require(depth <= 32)
        when (reader.peek()) {
            JsonToken.BEGIN_OBJECT -> {
                val names = mutableSetOf<String>()
                reader.beginObject()
                while (reader.hasNext()) {
                    require(names.add(reader.nextName()))
                    unique(reader, depth + 1)
                }
                reader.endObject()
            }
            JsonToken.BEGIN_ARRAY -> {
                reader.beginArray()
                while (reader.hasNext()) unique(reader, depth + 1)
                reader.endArray()
            }
            else -> reader.skipValue()
        }
    }

    private fun rows(value: JsonElement): List<JsonObject> {
        require(value.isJsonArray && value.asJsonArray.size() <= 1500)
        return value.asJsonArray.map { it.asJsonObject }
    }

    internal fun course(o: JsonObject, request: SelectionRequest? = null): OfficialCourse {
        val id = o.text("kch_id").also { require(it.isNotBlank()) }
        val code = o.text("kch").ifBlank { id }
        return OfficialCourse(id, o.text("kcmc").display().ifBlank { code }, code,
            SelectionCredits.parse(o.text("xf")), request, SelectionControls.capture(o))
    }

    fun chosen(value: JsonElement): List<ChosenSection> = rows(value).map { row ->
        val id = row.text("jxb_id")
        val course = row.text("kch_id")
        val label = listOf(row.text("kcmc").display().ifBlank { row.text("kch").ifBlank { course } },
            row.text("jxbmc").display().ifBlank { id }).filter(String::isNotBlank).joinToString(" · ")
        require(label.isNotBlank())
        val name = row.text("kcmc").display()
        ChosenSection(course, id, label, row.text("sksj").display(), SelectionCredits.parse(row.text("xf")), row.text("kch"),
            name.ifBlank { label }, if (name.isBlank()) "" else row.text("jxbmc").display(),
            teachers(row.text("jsxx")), row.text("jxdd").display())
    }

    fun classes(value: JsonElement, request: SelectionRequest?, courses: Map<String, OfficialCourse>,
                category: String): List<OfficialSection> {
        val found = rows(value).map { row ->
            val id = row.text("kch_id").ifBlank { request?.course.orEmpty() }
            require(id.isNotBlank() && (request?.course.isNullOrBlank() || request?.course == id))
            val info = courses[id] ?: course(row)
            val section = row.text("jxb_id").also { require(it.isNotBlank()) }
            val name = row.text("jxbmc").display().ifBlank { section }
            val type = row.text("kklxdm").ifBlank { request?.category.orEmpty() }.ifBlank { category }
            require(request?.category.isNullOrBlank() || type == request?.category)
            val target = WatchTarget(type, id, section, TeachingClass(info.name, info.code, name,
                teachers(row.text("jsxx")), credits = SelectionCredits.parse(row.text("xf")) ?: info.credits))
            val seats = SeatCount.fromDetail(row.text("jxbrl"), row.text("yxzrs"))
            OfficialSection(target, seats, row.text("sksj").display(), row.text("jxdd").display(),
                request?.takeIf { it.explicitTerm }, SelectionControls.capture(row))
        }
        require(found.distinctBy { it.target.jxbId }.size == found.size)
        return found
    }

    fun checkResponse(root: JsonObject) {
        when (root.text("error")) {
            "limit" -> throw WatchFailure(WatchBlock.LIMIT)
            "login" -> throw WatchFailure(WatchBlock.SESSION)
            "challenge" -> throw WatchFailure(WatchBlock.CHALLENGE)
            "" -> Unit
            else -> throw WatchFailure(WatchBlock.DATA)
        }
    }

    /** 从同源只读窗口导入用户实际查看过的页，未展开的页绝不声称已覆盖。 */
    fun snapshot(raw: String, scope: SelectionScope, student: String): SelectionSnapshot {
        val root = json(raw).asJsonObject
        checkResponse(root)
        require(scope.term == SelectionRound.TERM && root.text("xkxnm") == "2026" && root.text("xkxqm") == "12")
        require(root.text("xh").let { it.isBlank() || it == student })
        val records = rows(root.get("records"))
        require(records.size in 1..50)
        val courses = linkedMapOf<String, OfficialCourse>()
        val sections = linkedMapOf<String, OfficialSection>()
        val categories = mutableMapOf<String, String>()
        var chosen: List<ChosenSection>? = null
        var chosenRequest: SelectionRequest? = null
        var display: SelectionRequest? = null
        for (record in records) {
            val kind = SelectionRead.entries.single { it.path == record.text("path") }
            val request = SelectionRequest.parse(kind, record, student)
            val data = record.get("data")
            when (kind) {
                SelectionRead.DISPLAY -> if (request?.category == "10" && request.isPost) display = request
                SelectionRead.COURSES -> {
                    val page = data.asJsonObject
                    // 官网脚本只把 flag 为 0 当作失败，成功时不一定带 flag。只展示确实返回的行。
                    if (page.has("flag")) require(page.text("flag") != "0")
                    for (row in rows(page.get("tmpList"))) {
                        val item = course(row, request)
                        courses[item.id] = item
                        categories[item.id] = row.text("kklxdm").ifBlank { request?.category.orEmpty() }
                    }
                }
                SelectionRead.CLASSES -> {
                    val category = record.text("category").ifBlank { categories[request?.course].orEmpty() }
                    val batch = classes(data, request, courses, category)
                    // 同一课程展开多次，只保留最近一次回答中仍存在的教学班。
                    request?.course?.let { id -> sections.entries.removeAll { it.value.target.kchId == id } }
                    for (item in batch) {
                        val previous = sections.put(item.target.jxbId, item)
                        require(previous == null || previous.target.kchId == item.target.kchId)
                    }
                }
                SelectionRead.CHOSEN -> {
                    chosen = chosen(data)
                    chosenRequest = request?.takeIf { it.explicitTerm }
                }
            }
        }
        return SelectionSnapshot(scope, root.text("njdm_id"), root.text("iskxk") == "1",
            courses.values.toList(), sections.values.toList(), chosen, chosenRequest, SelectionControls.capture(root), display)
    }
}
