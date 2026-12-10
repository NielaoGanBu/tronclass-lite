package top.nyqking.tronclasslite.data

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLEncoder

class QrRollcallParserTest {
    private val n = "\u0010" // base36 数值前缀
    private val sp = "\u001a" // 特殊值前缀
    private val escTilde = "\u001f"
    private val escBang = "\u001e"

    private fun b36(v: Long) = v.toString(36)

    /** 把紧凑编码里的控制字符、`!`、`~` 之外的保留字符做百分号编码，模拟真实二维码 URL。 */
    private fun pct(s: String): String = buildString {
        for (ch in s) {
            when {
                ch.code < 0x20 -> append("%%%02X".format(ch.code))
                ch == '%' || ch == '&' || ch == '#' || ch == ' ' -> append("%%%02X".format(ch.code))
                else -> append(ch)
            }
        }
    }

    // ---------- 裸 JSON ----------

    @Test
    fun bareJsonWithStringData() {
        val qr = QrRollcallParser.parse("""{"rollcallId":123,"data":"abc==","courseId":45}""")!!
        assertEquals(123L, qr.rollcallId)
        assertEquals(45L, qr.courseId)
        assertTrue(qr.data!!.isJsonPrimitive)
        assertEquals("abc==", qr.data!!.asString)
    }

    @Test
    fun bareJsonWithObjectDataDoesNotCrashAndIsPreserved() {
        val qr = QrRollcallParser.parse("""  {"rollcallId":"777","data":{"k":"v","n":[1,2]}}  """)!!
        assertEquals(777L, qr.rollcallId)
        assertEquals(0L, qr.courseId)
        assertTrue(qr.data!!.isJsonObject)
        val body = RollcallProtocol.qrBody(qr.data, "dev-1")
        assertEquals(JsonParser.parseString("""{"k":"v","n":[1,2]}"""), body.get("data"))
        assertEquals("dev-1", body.get("deviceId").asString)
    }

    @Test
    fun bareJsonRollcallIdAsStringOrNumber() {
        assertEquals(9L, QrRollcallParser.parse("""{"rollcallId":"9","data":"x"}""")!!.rollcallId)
        assertEquals(9L, QrRollcallParser.parse("""{"rollcallId":9.0,"data":"x"}""")!!.rollcallId)
        assertNull(QrRollcallParser.parse("""{"rollcallId":9.5,"data":"x"}"""))
        assertNull(QrRollcallParser.parse("""{"rollcallId":"abc","data":"x"}"""))
        assertNull(QrRollcallParser.parse("""{"rollcallId":0,"data":"x"}"""))
        assertNull(QrRollcallParser.parse("""{"rollcallId":-3,"data":"x"}"""))
    }

    @Test
    fun missingDataStillParsesWithNullData() {
        val qr = QrRollcallParser.parse("""{"rollcallId":5}""")!!
        assertNull(qr.data)
        val body = RollcallProtocol.qrBody(qr.data, "dev")
        assertFalse(body.has("data"))
        assertEquals("dev", body.get("deviceId").asString)
    }

    // ---------- URL：/j?_p= ----------

    @Test
    fun urlWithUnderscorePJson() {
        val json = """{"rollcallId":321,"data":"a+b/c=","courseId":8}"""
        val url = "https://lms.example.edu/j?_p=" + URLEncoder.encode(json, "UTF-8")
        val qr = QrRollcallParser.parse(url)!!
        assertEquals(321L, qr.rollcallId)
        assertEquals(8L, qr.courseId)
        // URLEncoder 把 '+' 编码成 %2B，解码后必须还原为 '+'
        assertEquals("a+b/c=", qr.data!!.asString)
    }

    @Test
    fun urlUnderscorePWithObjectData() {
        val json = """{"rollcallId":11,"data":{"sig":"x"}}"""
        val qr = QrRollcallParser.parse("http://host:8080/j?x=1&_p=" + URLEncoder.encode(json, "UTF-8"))!!
        assertTrue(qr.data!!.isJsonObject)
        assertEquals("x", qr.data!!.asJsonObject.get("sig").asString)
    }

    @Test
    fun invalidUnderscorePFallsBackToCompactP() {
        val p = "4~$n${b36(42)}!3~hello"
        val qr = QrRollcallParser.parse("https://h/j?_p=%7Bbroken&p=" + pct(p))!!
        assertEquals(42L, qr.rollcallId)
        assertEquals("hello", qr.data!!.asString)
    }

    // ---------- URL：/j?p= 紧凑编码 ----------

    @Test
    fun urlWithCompactP() {
        val p = "0~$n${b36(1234)}!3~abc${escTilde}def${escBang}ghi!4~$n${b36(98765)}"
        val qr = QrRollcallParser.parse("https://lms.example.edu/j?p=" + pct(p))!!
        assertEquals(98765L, qr.rollcallId)
        assertEquals(1234L, qr.courseId)
        assertEquals("abc~def!ghi", qr.data!!.asString)
    }

    @Test
    fun compactPKeepsLiteralPlusAndDecodesPercentPlus() {
        val p = "4~${n}z!3~a+b%2Bc"
        val qr = QrRollcallParser.parse("https://h/j?p=$p")!!
        assertEquals(35L, qr.rollcallId)
        assertEquals("a+b+c", qr.data!!.asString)
    }

    @Test
    fun compactPWithUtf8PercentBytes() {
        val p = "4~${n}1!3~" + URLEncoder.encode("中文", "UTF-8")
        val qr = QrRollcallParser.parse("https://h/j?p=$p")!!
        assertEquals("中文", qr.data!!.asString)
    }

    @Test
    fun scannerJumperPath() {
        val p = "4~$n${b36(500)}!3~tok"
        val qr = QrRollcallParser.parse("https://h/scanner-jumper?p=" + pct(p))!!
        assertEquals(500L, qr.rollcallId)
        assertEquals("tok", qr.data!!.asString)
    }

    @Test
    fun relativeJPathWithoutScheme() {
        val p = "4~$n${b36(77)}!3~tok"
        val qr = QrRollcallParser.parse("/j?p=" + pct(p))!!
        assertEquals(77L, qr.rollcallId)
    }

    @Test
    fun urlFragmentIsIgnored() {
        val p = "4~$n${b36(77)}!3~tok"
        val qr = QrRollcallParser.parse("https://h/j?p=" + pct(p) + "#frag")!!
        assertEquals("tok", qr.data!!.asString)
    }

    @Test
    fun otherUrlPathsAreRejected() {
        val p = "4~$n${b36(77)}!3~tok"
        assertNull(QrRollcallParser.parse("https://h/other?p=" + pct(p)))
        assertNull(QrRollcallParser.parse("https://h/j/extra?p=" + pct(p)))
        assertNull(QrRollcallParser.parse("https://h/j"))
        assertNull(QrRollcallParser.parse("https://h/j?p="))
    }

    // ---------- 紧凑解码器细节 ----------

    @Test
    fun compactDecoderKeysValuesAndSpecials() {
        val o = QrRollcallParser.decodeCompact(
            "0~${n}a!1~${n}-a!2~${sp}2!8~${sp}1!a~${sp}0!7~${sp}9!zz~raw!!5~${n}a.5!6~x~ignored!noval!~y",
        )
        assertEquals(10L, o.get("courseId").asLong)
        assertEquals(-10L, o.get("activityId").asLong)
        assertEquals("classroom-exam", o.get("activityType").asString)
        assertEquals(true, o.get("enableGroupRollcall").asBoolean)
        assertEquals(false, o.get("joinCourse").asBoolean)
        assertEquals("${sp}9", o.get("action").asString)
        assertEquals("raw", o.get("zz").asString)
        assertEquals(10.5, o.get("groupSetId").asDouble, 0.0)
        assertEquals("x", o.get("accessCode").asString)
        assertFalse(o.has("noval"))
        assertFalse(o.has(""))
    }

    @Test
    fun compactDecoderSpecialActivityTypes() {
        assertEquals("feedback", QrRollcallParser.decodeCompact("2~${sp}3").get("activityType").asString)
        assertEquals("vote", QrRollcallParser.decodeCompact("2~${sp}4").get("activityType").asString)
    }

    @Test
    fun compactDecoderNumbersMatchJsSemantics() {
        // 小数部分同样按 base36 解析后拼接："1.z" → parseFloat("1.35")
        assertEquals(1.35, QrRollcallParser.decodeCompact("5~${n}1.z").get("groupSetId").asDouble, 1e-9)
        // 负小数
        assertEquals(-2.5, QrRollcallParser.decodeCompact("5~${n}-2.5").get("groupSetId").asDouble, 1e-9)
        // -0 的字符串形式是 "0"
        assertEquals(0.5, QrRollcallParser.decodeCompact("5~${n}-0.5").get("groupSetId").asDouble, 1e-9)
        // 非法数字 → NaN → JSON null
        assertTrue(QrRollcallParser.decodeCompact("5~$n!").let { !it.has("groupSetId") || it.get("groupSetId").isJsonNull })
        assertTrue(QrRollcallParser.decodeCompact("5~$n#").get("groupSetId").isJsonNull)
        // parseInt 读取最长合法前缀
        assertEquals(35L, QrRollcallParser.decodeCompact("5~${n}z#").get("groupSetId").asLong)
        // 大写字母同样有效
        assertEquals(35L, QrRollcallParser.decodeCompact("5~${n}Z").get("groupSetId").asLong)
    }

    @Test
    fun compactDecoderEscapesRestoredAfterSplitting() {
        val o = QrRollcallParser.decodeCompact("3~a${escBang}b${escTilde}c${escBang}${escTilde}")
        assertEquals("a!b~c!~", o.get("data").asString)
    }

    @Test
    fun compactDecoderEmptyInput() {
        assertEquals(0, QrRollcallParser.decodeCompact("").size())
        assertEquals(0, QrRollcallParser.decodeCompact("!!!").size())
    }

    @Test
    fun percentDecodeKeepsMalformedSequences() {
        assertEquals("a%zzb%", QrRollcallParser.percentDecode("a%zzb%"))
        assertEquals("a%2", QrRollcallParser.percentDecode("a%2"))
        assertEquals("a+b c", QrRollcallParser.percentDecode("a+b%20c"))
    }

    // ---------- 异常输入不崩溃 ----------

    @Test
    fun garbageInputReturnsNull() {
        val inputs = listOf(
            null, "", "   ", "hello", "{", "[1,2]", "123", "\"str\"", """{"data":"x"}""",
            "https://", "https://h", "http://h/j?p=%", "http://h/j?_p=%E4%B8", "\u0000\u0010",
            "https://h/j?p=4~${n}", "https://h/j?p=4~${sp}1", "{\"rollcallId\":{\"a\":1}}",
            "{\"rollcallId\":[1]}", "x".repeat(10_000),
        )
        for (s in inputs) {
            assertNull("input=$s", QrRollcallParser.parse(s))
        }
    }

    @Test
    fun compactRollcallIdAsPlainString() {
        val qr = QrRollcallParser.parse("https://h/j?p=4~88!3~d")
        assertNotNull(qr)
        assertEquals(88L, qr!!.rollcallId)
    }

    @Test
    fun bareJsonWhoseDataContainsJPathIsNotTruncated() {
        val raw = """{"rollcallId":66,"data":"https://x/j?p=foo","courseId":3}"""
        val qr = QrRollcallParser.parse(raw)!!
        assertEquals(66L, qr.rollcallId)
        assertEquals(3L, qr.courseId)
        assertEquals("https://x/j?p=foo", qr.data!!.asString)
        val rel = QrRollcallParser.parse("""{"rollcallId":67,"data":"/j?p=foo"}""")!!
        assertEquals(67L, rel.rollcallId)
        assertEquals("/j?p=foo", rel.data!!.asString)
    }

    @Test(timeout = 2_000)
    fun hugeScientificNumberIdFailsFast() {
        assertNull(QrRollcallParser.parse("""{"rollcallId": 1e10000000, "data": "abc"}"""))
        assertNull(QrRollcallParser.parse("""{"rollcallId": 1e30, "data": "abc"}"""))
        assertNull(QrRollcallParser.parse("""{"rollcallId": -1e10000000, "data": "abc"}"""))
        assertNull(QrRollcallParser.parse("""{"rollcallId": 1e-10000000, "data": "abc"}"""))
        val big = QrRollcallParser.parse("""{"rollcallId": 1e3, "data": "abc", "courseId": 1e10000000}""")!!
        assertEquals(1000L, big.rollcallId)
        assertEquals(0L, big.courseId)
    }

    @Test
    fun explicitNullDataIsPreservedButMissingDataIsOmitted() {
        val explicitNull = QrRollcallParser.parse("""{"rollcallId":5,"data":null}""")!!
        assertNotNull(explicitNull.data)
        assertTrue(explicitNull.data!!.isJsonNull)
        val body = RollcallProtocol.qrBody(explicitNull.data, "dev")
        assertTrue(body.has("data"))
        assertEquals("""{"data":null,"deviceId":"dev"}""", body.toString())

        val missing = QrRollcallParser.parse("""{"rollcallId":5}""")!!
        assertNull(missing.data)
        val body2 = RollcallProtocol.qrBody(missing.data, "dev")
        assertFalse(body2.has("data"))
        assertEquals("""{"deviceId":"dev"}""", body2.toString())
    }
}
