package top.nyqking.tronclasslite.data

import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.math.BigInteger

/**
 * 点名二维码解析，对齐原版 2.16.2：
 * - chunk `1384` 的 `ue()`：`http(s)` 链接且路径为 `/j` 或 `/scanner-jumper` 时，先读 `_p`（JSON），
 *   否则读 `p` 做紧凑解码；不带协议但包含 `/j?p=` 的内容按站内相对路径处理；
 * - vendor 模块 `84272` 的紧凑解码器（见 [decodeCompact]）；
 * - 其余内容按裸 JSON 解析。
 *
 * 任何异常输入都返回 null，绝不抛出。
 */
object QrRollcallParser {
    private const val SEP_FIELD = '!'
    private const val SEP_KV = '~'
    private val ESC_BANG = 30.toChar() // \u001e → '!'
    private val ESC_TILDE = 31.toChar() // \u001f → '~'
    private val MARK_SPECIAL = 26.toChar() // \u001a
    private val MARK_NUMBER = 16.toChar() // \u0010

    private val KEYS = listOf(
        "courseId", "activityId", "activityType", "data", "rollcallId", "groupSetId",
        "accessCode", "action", "enableGroupRollcall", "createUser", "joinCourse",
    )
    private val KEY_BY_CODE: Map<String, String> =
        KEYS.mapIndexed { idx, name -> idx.toString(36) to name }.toMap()
    private val SPECIAL_VALUES: Map<String, String> =
        listOf("classroom-exam", "feedback", "vote")
            .mapIndexed { idx, name -> "$MARK_SPECIAL${(idx + 2).toString(36)}" to name }
            .toMap()

    fun parse(raw: String?): QrRollcallPayload? = runCatching { parseInternal(raw) }.getOrNull()

    private fun parseInternal(raw: String?): QrRollcallPayload? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val obj = normalizeToObject(text) ?: return null
        val rid = readId(obj.get("rollcallId")) ?: return null
        if (rid <= 0L) return null
        // 字段缺失 → null（提交时省略）；显式 "data": null → 保留 JsonNull，提交时原样写回 "data":null
        val data = if (obj.has("data")) obj.get("data") else null
        val cid = readId(obj.get("courseId"))?.takeIf { it > 0L } ?: 0L
        return QrRollcallPayload(rollcallId = rid, data = data, courseId = cid)
    }

    /** 把扫码内容统一转成 JSON 对象（对齐原版 `ue()` 的输出）。 */
    internal fun normalizeToObject(text: String): JsonObject? {
        // 顶层裸 JSON 优先：避免 data 中恰好含有 "/j?p=" 时被误当作相对链接截断
        if (text.startsWith("{")) {
            return runCatching { JsonParser.parseString(text) }.getOrNull()
                ?.takeIf { it.isJsonObject }?.asJsonObject
        }
        var url = text
        if (url.contains("/j?p=") && !url.startsWith("http")) {
            url = "http://localhost" + url.substring(url.indexOf("/j?p="))
        }
        if (url.startsWith("http://") || url.startsWith("https://")) {
            val (path, query) = splitUrl(url) ?: return null
            if (path != "/j" && path != "/scanner-jumper") return null
            val params = parseQuery(query)
            val fromJson = params["_p"]?.takeIf { it.isNotEmpty() }?.let { p ->
                runCatching { JsonParser.parseString(p) }.getOrNull()
                    ?.takeIf { it.isJsonObject }?.asJsonObject
            }
            val obj = fromJson ?: decodeCompact(params["p"].orEmpty())
            return obj.takeIf { it.size() > 0 }
        }
        return runCatching { JsonParser.parseString(text) }.getOrNull()
            ?.takeIf { it.isJsonObject }?.asJsonObject
    }

    /** 返回 (pathname, query)；query 不含 `?`，已去掉 `#` 片段。 */
    private fun splitUrl(url: String): Pair<String, String>? {
        val schemeEnd = url.indexOf("://")
        if (schemeEnd < 0) return null
        val noFragment = url.substringBefore('#')
        val afterScheme = noFragment.substring(schemeEnd + 3)
        val authorityEnd = afterScheme.indexOfFirst { it == '/' || it == '?' }
        if (authorityEnd < 0) return "/" to ""
        val rest = afterScheme.substring(authorityEnd)
        val q = rest.indexOf('?')
        val path = (if (q >= 0) rest.substring(0, q) else rest).ifEmpty { "/" }
        val query = if (q >= 0) rest.substring(q + 1) else ""
        return path to query
    }

    /** 解析 query：同名参数取第一个；只做百分号解码，保留字面量 `+`。 */
    internal fun parseQuery(query: String): Map<String, String> {
        val out = linkedMapOf<String, String>()
        if (query.isEmpty()) return out
        for (part in query.split('&')) {
            if (part.isEmpty()) continue
            val eq = part.indexOf('=')
            val name = percentDecode(if (eq >= 0) part.substring(0, eq) else part)
            val value = if (eq >= 0) percentDecode(part.substring(eq + 1)) else ""
            out.putIfAbsent(name, value)
        }
        return out
    }

    /** UTF-8 百分号解码；非法的 `%` 序列原样保留，`+` 不转为空格。 */
    internal fun percentDecode(s: String): String {
        if (s.indexOf('%') < 0) return s
        val bytes = ByteArrayOutputStream(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 < s.length) {
                val hi = Character.digit(s[i + 1], 16)
                val lo = Character.digit(s[i + 2], 16)
                if (hi >= 0 && lo >= 0) {
                    bytes.write((hi shl 4) or lo)
                    i += 3
                    continue
                }
            }
            // 非百分号转义的字符按 UTF-8 写入（含代理对）
            val cp = s.codePointAt(i)
            val chars = Character.toChars(cp)
            bytes.write(String(chars).toByteArray(Charsets.UTF_8))
            i += chars.size
        }
        return bytes.toString(Charsets.UTF_8.name())
    }

    /**
     * 原版 vendor 模块 `84272` 的紧凑解码器：
     * - 按 `!` 切段（忽略空段），每段按 `~` 切成键值，只取前两段；
     * - 键为 base36 序号 `0..a`，依次对应 [KEYS]，未知键原样保留；
     * - 值以 `\u001a` 开头：`\u001a1` → true，`\u001a0` → false，`\u001a2..4` → classroom-exam / feedback / vote，其余原样；
     * - 值以 `\u0010` 开头：按 `.` 切分后逐段 `parseInt(x, 36)`，有小数部分时按 `整数.小数` 拼接后 `parseFloat`；
     * - 其余值把 `\u001f` 还原为 `~`、`\u001e` 还原为 `!`。
     */
    fun decodeCompact(encoded: String): JsonObject {
        val out = JsonObject()
        if (encoded.isEmpty()) return out
        encoded.split(SEP_FIELD).filter { it.isNotEmpty() }.forEach { seg ->
            val parts = seg.split(SEP_KV)
            val key = parts[0]
            if (key.isEmpty() || parts.size < 2) return@forEach
            out.add(KEY_BY_CODE[key] ?: key, decodeValue(parts[1]))
        }
        return out
    }

    private fun decodeValue(v: String): JsonElement {
        if (v.startsWith(MARK_SPECIAL)) {
            return when (v) {
                "${MARK_SPECIAL}1" -> JsonPrimitive(true)
                "${MARK_SPECIAL}0" -> JsonPrimitive(false)
                else -> JsonPrimitive(SPECIAL_VALUES[v] ?: v)
            }
        }
        if (v.startsWith(MARK_NUMBER)) {
            val nums = v.substring(1).split('.').map { jsParseInt36(it) }
            val value = if (nums.size > 1) {
                jsParseFloat(jsNumberToString(nums[0]) + "." + jsNumberToString(nums[1]))
            } else {
                nums[0]
            }
            return numberElement(value)
        }
        return JsonPrimitive(v.replace(ESC_TILDE, SEP_KV).replace(ESC_BANG, SEP_FIELD))
    }

    /** JS 的 NaN 经 JSON 序列化为 null；整数值保持为整数。 */
    private fun numberElement(d: Double): JsonElement {
        if (d.isNaN() || d.isInfinite()) return JsonNull.INSTANCE
        if (d == Math.rint(d) && kotlin.math.abs(d) < 9.0E15) {
            return JsonPrimitive(if (d == 0.0) 0L else d.toLong())
        }
        return JsonPrimitive(d)
    }

    /** JS `parseInt(s, 36)`：跳过前导空白，可选正负号，读取尽可能多的 base36 数字；一个都没有则 NaN。 */
    internal fun jsParseInt36(s: String): Double {
        var i = 0
        while (i < s.length && s[i].isWhitespace()) i++
        var negative = false
        if (i < s.length && (s[i] == '+' || s[i] == '-')) {
            negative = s[i] == '-'
            i++
        }
        val start = i
        while (i < s.length && Character.digit(s[i], 36) >= 0 && s[i].code < 128) i++
        if (i == start) return Double.NaN
        val mag = BigInteger(s.substring(start, i).lowercase(), 36).toDouble()
        return if (negative) -mag else mag
    }

    /** JS `String(number)`（仅需覆盖 parseInt 的整数结果）：-0 → "0"，NaN → "NaN"。 */
    internal fun jsNumberToString(d: Double): String = when {
        d.isNaN() -> "NaN"
        d.isInfinite() -> if (d > 0) "Infinity" else "-Infinity"
        d == 0.0 -> "0"
        kotlin.math.abs(d) < 1e21 -> BigDecimal(d).toPlainString()
        else -> d.toString()
    }

    private val FLOAT_PREFIX = Regex("""^[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?""")

    /** JS `parseFloat`：读取最长合法的十进制前缀，否则 NaN。 */
    internal fun jsParseFloat(s: String): Double {
        val t = s.trimStart()
        if (t.startsWith("Infinity") || t.startsWith("+Infinity")) return Double.POSITIVE_INFINITY
        if (t.startsWith("-Infinity")) return Double.NEGATIVE_INFINITY
        val m = FLOAT_PREFIX.find(t) ?: return Double.NaN
        return m.value.toDoubleOrNull() ?: Double.NaN
    }

    private val LONG_MIN = BigDecimal(Long.MIN_VALUE)
    private val LONG_MAX = BigDecimal(Long.MAX_VALUE)

    /** rollcallId / courseId 兼容数字和数字字符串。 */
    private fun readId(el: JsonElement?): Long? {
        if (el == null || el.isJsonNull || !el.isJsonPrimitive) return null
        val p = el.asJsonPrimitive
        return when {
            p.isNumber -> {
                // 先做 O(1) 范围检查，避免 1e10000000 之类的指数在 toBigInteger / stripTrailingZeros 时展开成超大整数；
                // Gson 对超大指数可能直接拒绝解析，同样视为无效 ID 而不是让整个二维码解析失败
                val bd = runCatching { p.asBigDecimal }.getOrNull()
                if (bd != null && bd >= LONG_MIN && bd <= LONG_MAX) runCatching { bd.longValueExact() }.getOrNull() else null
            }
            p.isString -> p.asString.trim().toLongOrNull()
            else -> null
        }
    }
}
