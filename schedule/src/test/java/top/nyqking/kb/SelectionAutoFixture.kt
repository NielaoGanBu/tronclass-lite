package top.nyqking.kb

import java.net.URLDecoder
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/** 合成教务站。所有请求止于内存，绝不调用系统网络或学生会话。 */
internal class SelectionAutoFixture : UsstPortal.Transport, AdditionLedger {
    val scope = ReadFixture.scope
    val grade = SelectionRound.Grade.G2024
    val student = ReadFixture.student
    var now = ReadFixture.opening
    var elapsed = 0L
    var active = true
    var cookies = "fixture-cookie"
    val clicked = mutableListOf<String>()
    val posts = mutableListOf<Map<String, String>>()
    val reads = mutableListOf<Pair<String, Map<String, String>>>()
    var pending = false
    var reserved = mutableSetOf<String>()
    var beforeWrite: () -> Unit = {}
    var afterWrite: () -> Unit = {}
    var afterReserve: () -> Unit = {}
    var onRead: (String) -> Unit = {}
    var change: (String) -> String = { it }
    var receipt = """{"flag":"1"}"""
    var status = 200
    var contentType = "application/json"
    var after: String? = null
    var title = """{"flag":1}"""
    var conflict = """{"flag":"1","msg":""}"""
    var seats = 1
    var roster = """[{"kch_id":"OTHER","jxb_id":"original","jxbmc":"03 班","kcmc":"大学物理","kch":"PHY","sksj":"周五第5-6节{1-16周}","xf":3}]"""
    var displayHtml: String? = null
    val original = roster
    fun course(n: Int = 1) = """{"kch_id":"C$n","kch":"GE$n","kcmc":"${if (n == 1) "建筑与艺术" else "科学史"}","xf":"2.0","kklxdm":"10","jxbzls":1,"kclbmc":"通识-综合素养"}"""
    fun detail(n: Int = 1) = """{"kch_id":"C$n","jxb_id":"J$n","jxbmc":"0$n 班","jxbrl":"40","yxzrs":${40 - seats},"kklxdm":"10","sksj":"周${if (n == 1) "一" else "三"}第3-4节{1-16周}","jsxx":"郑老师","jxdd":"一教","xf":2,"do_jxb_id":"fresh+$n/="}"""
    fun enrolled(n: Int = 1) = """{"kch_id":"C$n","jxb_id":"J$n","jxbmc":"0$n 班","kch":"GE$n","kcmc":"${if (n == 1) "建筑与艺术" else "科学史"}","xf":"2","sksj":"周${if (n == 1) "一" else "三"}第3-4节{1-16周}"}"""
    fun catalog() = """{"flag":"1","tmpList":[${course()},${course(2)}]}"""

    private fun input(key: String, value: String) = """<input type="hidden" value="$value" id="$key" name="$key">"""
    val controls = linkedMapOf(
        "csrftoken" to "fresh-csrf", "xh" to student, "xkxnm" to "2026", "xkxqm" to "12", "iskxk" to "1",
        "njdm_id" to "2024", "zyh_id" to "MAJOR", "xklc" to "1", "kklxdm" to "10", "rwlx" to "2",
        "rlkz" to "0", "cdrlkz" to "1", "rlzlkz" to "0", "xkkz_id" to "BATCH", "sfyxsksjct" to "0",
        "cxbj" to "0", "xxkbj" to "0", "qz" to "0", "jcxx_id" to "",
    )
    fun page() = "<html>" + controls.map { input(it.key, it.value) }.joinToString("") + "</html>"
    fun document(): String {
        fun record(kind: SelectionRead, form: String, data: String) = """{"path":"${kind.path}","method":"POST","csrf":"1",
            "query":{"gnmkdm":"N253512"},"form":{"xkxnm":"2026","xkxqm":"12"$form},"data":$data}"""
        val query = ""","kklxdm":"10"""".trim()
        val records = listOfNotNull(displayHtml?.let { record(SelectionRead.DISPLAY, query, "{}") },
            record(SelectionRead.COURSES, query, catalog()),
            record(SelectionRead.CLASSES, query + ""","kch_id":"C1"""", "[${detail()}]"),
            record(SelectionRead.CLASSES, query + ""","kch_id":"C2"""", "[${detail(2)}]"),
            record(SelectionRead.CHOSEN, "", roster))
        return """{"xkxnm":"2026","xkxqm":"12","iskxk":"1","xh":"$student","njdm_id":"2024","xklc":"1",
            "zyh_id":"MAJOR","xkkz_id":"BATCH","records":[${records.joinToString()}]}"""
    }

    fun snapshot(raw: String = document()) = SelectionReads.snapshot(raw, scope, student)
    fun task(count: Int = 1, data: SelectionSnapshot = snapshot()) = VacancyGrant(data, grade, data.sections.take(count), 60)
    fun grant(count: Int = 1) = AdditionGrant.authorize(task(count), (1..count).map { "J$it" }.toSet())
    fun watch(count: Int = 1, ledger: AdditionLedger = this): AutomaticWatch {
        val permission = grant(count)
        val action = OfficialAddition(permission, ledger) { now }
        val session = AdditionSession { item, valid, locked ->
            action.inspect(UsstPortal(this) { if (!valid()) throw java.util.concurrent.CancellationException() },
                student, item, valid, locked)
        }
        return AutomaticWatch(permission, session, { now }, { elapsed })
    }
    suspend fun tick(watch: AutomaticWatch, ms: Long = 60_000L) {
        elapsed += ms
        now = now.plusMillis(ms)
        watch.advance { active }
    }

    override fun getCookies(url: String): String = cookies
    override fun setCookie(url: String, value: String) = error("unexpected cookie")
    private fun decode(form: String?): Map<String, String> = form?.split('&')?.associate {
        it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8")
    }.orEmpty()

    override fun send(url: String, body: String?, cookies: String): UsstPortal.Response {
        val path = url.removePrefix(UsstPortal.JWGL)
        val params = decode(body)
        if (body != null) assertEquals("fresh-csrf", params["csrftoken"])
        reads += path to params
        onRead(path)
        val result = when (path) {
            SelectionRound.ENTRY.removePrefix(UsstPortal.JWGL) -> page()
            SelectionRead.DISPLAY.path + SelectionPost.MODULE -> checkNotNull(displayHtml)
            SelectionRead.COURSES.path + SelectionPost.MODULE -> catalog()
            SelectionRead.CLASSES.path + SelectionPost.MODULE -> "[${detail(params.getValue("kch_id").last().digitToInt())}]"
            SelectionRead.CHOSEN.path + SelectionPost.MODULE -> roster
            SelectionPost.TITLE -> title
            SelectionPost.CONFLICT -> conflict
            else -> error("Unexpected read $path")
        }
        return UsstPortal.Response(200, null, change(result), serverMillis = now.toEpochMilli())
    }

    override fun sendAddition(url: String, body: String, cookies: String, guard: () -> Unit): UsstPortal.Response {
        assertEquals(UsstPortal.JWGL + SelectionPost.ADD, url)
        assertEquals("fixture-cookie", cookies)
        beforeWrite()
        guard()
        val args = decode(body)
        posts += args
        clicked += args.getValue("kch_id")
        val n = clicked.last().last().digitToInt()
        roster = after ?: roster.dropLast(1) + "," + enrolled(n) + "]"
        afterWrite()
        return UsstPortal.Response(status, null, receipt, contentType = contentType)
    }

    override fun problem(scope: SelectionScope, target: WatchTarget) = when {
        pending -> WatchBlock.PENDING
        target.kchId in reserved -> WatchBlock.DUPLICATE
        else -> null
    }
    override fun reserve(scope: SelectionScope, target: WatchTarget) {
        assertTrue(reserved.add(target.kchId))
        pending = true
        afterReserve()
    }
    override fun verified(scope: SelectionScope, target: WatchTarget) {
        check(pending)
        pending = false
    }
}
