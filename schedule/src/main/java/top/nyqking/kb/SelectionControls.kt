package top.nyqking.kb

import com.google.gson.JsonObject

/** 只允许已经核实的第一轮、通识综合素养、普通单班路径。无规则默认值。 */
internal object SelectionControls {
    val submitKeys = listOf("rwlx", "rlkz", "cdrlkz", "rlzlkz", "xkkz_id", "njdm_id", "zyh_id",
        "kklxdm", "xklc", "xxkbj", "cxbj")
    private val fields = submitKeys + listOf("jxbzls", "sfyxsksjct", "qz", "jcxx_id", "kklxmc", "kclbmc", "kcxzmc")
    private val pageKeys = (fields + listOf("iskxk", "xkxnm", "xkxqm", "csrftoken", "xh")).toSet()
    private val id = Regex("""[A-Za-z0-9_./+=:-]{1,256}""")
    private val protectedValue = Regex("""[A-Za-z0-9_./+=:-]{1,4096}""")
    private val input = Regex("""(?is)<input\b[^>]{0,8192}>""")
    private val attr = Regex("""(?is)\s(id|name|value|type)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>]+))""")
    private val nonMarkup = Regex("""(?is)<!--.*?-->|<(script|style|template)\b[^>]*>.*?</\1\s*>""")
    private val prompts = Regex("(?i)confirm|captcha|verify|volunteer|weight|textbook|challenge|提示|验证码|选择教材|志愿|权重|重修|二次确认")
    private val promptNames = setOf("sfzy","sfxkzy","sfxkjc","sfqz","sfyzm","sfcx","sfqr","msg","message","tsxx")
    private fun interactive(key: String) = prompts.containsMatchIn(key) || key.lowercase() in promptNames

    fun capture(row: JsonObject): Map<String, String> = fields.filter { row.has(it) && !row[it].isJsonNull &&
        row[it].isJsonPrimitive && !row[it].asJsonPrimitive.isBoolean }
        .associateWith { row.text(it) }

    /** 只读固定教务页的 input。排除脚本、注释和重复字段，不执行校方 JavaScript。 */
    fun page(html: String): Map<String, String> {
        require(html.length in 1..2_000_000)
        val markup = html.replace(nonMarkup, "")
        val result = mutableMapOf<String, String>()
        for (tag in input.findAll(markup)) {
            val attributes = mutableMapOf<String, String>()
            for (m in attr.findAll(tag.value)) {
                val key = m.groupValues[1].lowercase()
                require(attributes.put(key, m.groupValues.drop(2).joinToString("")) == null)
            }
            val type = attributes["type"].orEmpty()
            if (type.equals("password", true)) throw WatchFailure(WatchBlock.SESSION)
            val names = listOfNotNull(attributes["id"], attributes["name"]).distinct()
            if (names.any(::interactive) && attributes["value"] !in setOf("", "0", "false"))
                throw WatchFailure(WatchBlock.PRECHECK)
            val keys = names.filter { it in pageKeys }
            if (keys.isEmpty()) continue
            val key = keys.single()
            val value = attributes["value"] ?: continue
            require(result.put(key, value) == null)
        }
        return result
    }

    /** 仅供只读查询使用。遇到重复或无关字段时取第一个，不据此判断能否提交。 */
    fun hidden(html: String): Map<String, String> {
        val result = mutableMapOf<String, String>()
        for (tag in input.findAll(html.replace(nonMarkup, ""))) {
            val values = attr.findAll(tag.value).associate { it.groupValues[1].lowercase() to it.groupValues.drop(2).joinToString("") }
            val key = values["id"] ?: values["name"] ?: continue
            val value = values["value"] ?: continue
            if (!values["type"].equals("password", true) && value.length <= 1024) result.putIfAbsent(key, value)
        }
        return result
    }

    fun token(html: String) = page(html).getValue("csrftoken").also { require(protectedValue.matches(it)) }

    fun verifiedPage(raw: UsstPortal.Response, grade: SelectionRound.Grade, student: String): Map<String, String> {
        val values = page(raw.body)
        require(values["xkxnm"] == "2026" && values["xkxqm"] == "12" && values["iskxk"] == "1")
        require(values["xklc"] in setOf("1", "01") && values["njdm_id"] == grade.name.drop(1))
        require(values["xh"].let { it.isNullOrBlank() || it == student })
        require(protectedValue.matches(values.getValue("csrftoken")))
        require(id.matches(values.getValue("zyh_id")))
        return values
    }

    fun ordinary(course: OfficialCourse, item: OfficialSection): Boolean {
        val known = listOf(course.controls, item.controls)
        val groups = known.mapNotNull { it["jxbzls"] }
        return item.target.category == "10" && course.request?.category == "10" && item.request?.category == "10" &&
            groups.isNotEmpty() && groups.all { it == "1" } &&
            known.any { values -> listOf("kklxmc","kclbmc","kcxzmc").any { "综合素养" in values[it].orEmpty() } } &&
            known.all { values -> values["cxbj"].let { it == null || it == "0" } &&
                values["qz"].let { it == null || it == "0" } && values["jcxx_id"].isNullOrEmpty() } &&
            course.name != course.code && course.credits != null && course.credits == item.target.course.credits &&
            course.credits in 1..SelectionCredits.LIMIT && item.time.isNotBlank() &&
            item.target.kchId == course.id && id.matches(item.target.kchId) && id.matches(item.target.jxbId)
    }

    fun controls(
        page: Map<String, String>, course: OfficialCourse, section: OfficialSection, original: SelectionSnapshot,
    ): Map<String, String> {
        require(ordinary(course, section))
        val sources = listOf(page, course.controls, section.controls)
        require(sources.all { it["jxbzls"] == null || it["jxbzls"] == "1" })
        val answer = mutableMapOf<String, String>()
        for (name in submitKeys + "sfyxsksjct") {
            // 不把旧页面或查询表单当作当前控制项。动态值只能来自本轮页面、课程或教学班。
            val current = sources.mapNotNull { it[name] }.distinct().single()
            require(id.matches(current))
            val previous = listOf(original.controls[name], section.request?.field(name), course.request?.field(name),
                original.chosenRequest?.field(name))
            require(previous.filterNotNull().filter(String::isNotBlank).all { it == current })
            answer[name] = current
        }
        require(answer["kklxdm"] == "10" && answer["cxbj"] == "0" && answer["sfyxsksjct"] == "0")
        require(listOf("rlkz", "cdrlkz", "rlzlkz", "xxkbj").all { answer[it] in setOf("0", "1") })
        require(sources.all { it["qz"].let { q -> q == null || q == "0" } && it["jcxx_id"].isNullOrEmpty() })
        return answer
    }

    /** 无额外交互的预检才可继续。未知附带内容或需确认提示绝不模拟点击。 */
    fun precheck(body: String) {
        val obj = SelectionReads.json(body).asJsonObject
        if (obj.text("flag") != "1" || obj.entrySet().any { (key, value) ->
                key != "flag" && !(key in setOf("msg","message") &&
                    (value.isJsonNull || (value.isJsonPrimitive && value.asJsonPrimitive.isString && value.asString.isEmpty())))
            }) throw WatchFailure(WatchBlock.PRECHECK)
    }

    fun noInteraction(row: JsonObject) {
        for ((key, value) in row.entrySet()) {
            if (value.isJsonNull) continue
            if (interactive(key)) {
                if (!value.isJsonPrimitive || value.asString !in setOf("", "0", "false")) throw WatchFailure(WatchBlock.PRECHECK)
            }
        }
    }
}
