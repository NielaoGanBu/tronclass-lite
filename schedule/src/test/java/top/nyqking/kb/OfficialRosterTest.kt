package top.nyqking.kb

import java.net.SocketTimeoutException
import java.net.URLDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OfficialRosterTest {
    private class School(var page: String, var list: () -> UsstPortal.Response) : UsstPortal.Transport {
        val forms = mutableListOf<Map<String, String>>()
        override fun getCookies(url: String) = "synthetic"
        override fun setCookie(url: String, value: String) = Unit
        override fun send(url: String, body: String?, cookies: String): UsstPortal.Response {
            if (url == SelectionRound.ENTRY) {
                assertNull(body)
                return UsstPortal.Response(200, null, page)
            }
            assertEquals(UsstPortal.JWGL + OfficialRoster.PATH, url)
            forms += checkNotNull(body).split('&').associate {
                it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8")
            }
            return list()
        }
    }

    private fun inputs(vararg values: Pair<String, String>) =
        "<html>" + values.joinToString("") { (k, v) -> """<input type="hidden" id="$k" name="$k" value="$v"/>""" } + "</html>"
    private val page = inputs("xkxnm" to "2026", "xkxqm" to "12", "iskxk" to "1", "jg_id_1" to "07", "zyh_id" to "",
        "firstZyhId" to "0702", "firstNjdmId" to "2024", "njdm_id" to "2024", "bh_id" to "24070201", "xkly" to "0",
        // 与提交有关的提示字段不影响查看。
        "sfyzm" to "1", "xkxnm" to "2026")
    private val rows = """[
        {"kch_id":"A","t_kch_id":"A","kch":"22000123","jxb_id":"J1","jxbmc":"工程光学-01","kcmc":"工程光学","xf":"3.5",
         "jsxx":"04321/林老师/教授;04322/杨老师/讲师","sksj":"星期一第3-4节{1-16周}<br/>星期三第1-2节{1-8周}","jxdd":"一教101<br/>二教202","sxbj":"1","extra":{"x":[1]}},
        {"kch_id":"A","kch":"22000123","jxb_id":"J2","jxbmc":"工程光学-02","kcmc":"工程光学","xf":3.5,"jsxx":null,"sksj":null,"jxdd":null},
        {"kch_id":"B","kch":"GE1","jxb_id":"J3","jxbmc":"科学史-01","kcmc":"科学史","xf":"2.0"}]"""
    private fun ok(body: String) = UsstPortal.Response(200, null, body)
    private fun read(school: School) = OfficialRoster.read(UsstPortal(school))

    @Test fun readsChosenClassesWithTheSameFieldsAsTheSchoolPage() {
        val school = School(page) { ok(rows) }
        val roster = read(school)
        assertEquals(mapOf("jg_id" to "07", "zyh_id" to "0702", "njdm_id" to "2024", "bh_id" to "24070201", "xkly" to "0",
            "xkxnm" to "2026", "xkxqm" to "12"), school.forms.single())
        assertTrue(roster.open)
        assertEquals(listOf("J1", "J2", "J3"), roster.chosen.map { it.section })
        val first = roster.chosen.first()
        assertEquals("工程光学", first.name)
        assertEquals("工程光学-01", first.className)
        assertEquals("林老师、杨老师", first.teacher)
        assertEquals("星期一第3-4节{1-16周} 星期三第1-2节{1-8周}", first.time)
        assertEquals("一教101 二教202", first.room)
        assertEquals("同一门课只计一次学分", 550, roster.credits)
    }

    @Test fun closedOrOtherTermPageStillQueriesTheTargetTermOnly() {
        for (html in listOf("<html>当前不属于选课阶段</html>",
            page.replace("2026", "2025"), inputs("xkxnm" to "2026", "xkxqm" to "3", "iskxk" to "1", "zyh_id" to "X"))) {
            val school = School(html) { ok("null") }
            val roster = read(school)
            assertEquals(mapOf("xkxnm" to "2026", "xkxqm" to "12"), school.forms.single())
            assertTrue(roster.chosen.isEmpty())
            assertFalse(roster.open)
        }
    }

    @Test fun failuresAreNeverShownAsAnEmptyList() {
        fun failure(reply: () -> UsstPortal.Response) =
            assertThrows(OfficialRoster.Failure::class.java) { read(School(page, reply)) }
        assertEquals("XK-LIST-LOGIN", failure { UsstPortal.Response(901, null, "") }.code)
        assertTrue(failure { UsstPortal.Response(302, "/jwglxt/xtgl/login_slogin.html", "") }.needsLogin)
        assertEquals("XK-LIST-HTTP500", failure { UsstPortal.Response(500, null, "") }.code)
        assertEquals("XK-LIST-NET", failure { throw SocketTimeoutException() }.code)
        assertEquals("XK-LIST-PERMISSION", failure { ok("0") }.code)
        assertEquals("XK-LIST-CHALLENGE", failure { ok("<html>出错了</html>") }.code)
        assertEquals("XK-LIST-DATA", failure { ok("""{"flag":"0"}""") }.code)
        val login = School("""<form id="casLoginForm"><input type="password"></form>""") { ok(rows) }
        val error = assertThrows(OfficialRoster.Failure::class.java) { read(login) }
        assertEquals("XK-PAGE-LOGIN", error.code)
        assertTrue(login.forms.isEmpty())
    }
}
