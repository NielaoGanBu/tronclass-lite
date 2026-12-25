package top.nyqking.kb

import java.net.URI
import java.time.LocalDate
import java.util.concurrent.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** 虚构响应，完整走同一套服务跳转、表单字段、解析和账号核对逻辑。 */
class UsstPortalTest {
    private val date = LocalDate.of(2026, 12, 18)
    private val jwgl = "https://jwgl.usst.edu.cn"
    private val cas = "https://ids6.usst.edu.cn"
    private val adapter = "https://ehall.usst.edu.cn"
    private val tc = "https://1906.usst.edu.cn"
    private val student = "example-01"

    private class FakeSchool(
        val answer: (url: String, form: String?) -> UsstPortal.Response,
    ) : UsstPortal.Transport {
        val trace = mutableListOf<Triple<String, String?, String>>()
        val shared = mutableMapOf("ids6.usst.edu.cn" to "test-sso")
        override fun getCookies(url: String) = shared[URI(url).host].orEmpty()
        override fun setCookie(url: String, value: String) { shared[URI(url).host] = value }
        override fun send(url: String, body: String?, cookies: String): UsstPortal.Response {
            trace += Triple(url, body, cookies)
            return answer(url, body)
        }
    }

    @Test fun coldRestoreLooksUpOnlyTheVerifiedStudentWithoutAnInteractiveLogin() {
        val school = FakeSchool(::response)
        val api = UsstAcademicApi(UsstPortal(school), date)
        assertEquals("不保留的学生姓名", api.studentName(student))
        assertThrows(ScheduleApi.Rejected::class.java) { api.studentName("other") }
        assertTrue(school.trace.all { "cxXsgrkb" in it.first })
    }

    private fun ok(body: String) = UsstPortal.Response(200, null, body)
    private fun redirect(to: String, cookie: String? = null) =
        UsstPortal.Response(302, to, "", listOfNotNull(cookie))

    private fun response(url: String, body: String?): UsstPortal.Response = when {
        "/sso/jziotlogin" in url -> redirect("http://ehall.usst.edu.cn/amp-auth-adapter/login?service=kb")
        "/amp-auth-adapter/login" in url -> redirect("$cas/authserver/login?service=kb")
        "/authserver/login" in url -> redirect("$adapter/return?ticket=example")
        "/return?" in url -> redirect("$jwgl/jwglxt/return")
        "/jwglxt/return" in url -> redirect("/jwglxt/index", "test-academic")
        "/jwglxt/index" in url -> ok("<html>教务</html>")
        "cxXsgrkb" in url -> ok("""{
            "xsxx":{"XH":"example-01","XM":"不保留的学生姓名"},
            "kbList":[
              {"kcmc":"光学","xm":"示例教师","xqj":"3","jcs":"3-4","zcd":"1-6周(单)、8周","xqh_id":"2"},
              {"kcmc":"工程制图","cdmc":"综合楼 201","xqj":"1","jc":"1-2节","zcd":"2-8周(双)","xqh_id":"2"}
            ],
            "sjkList":[{"sjkcgs":"工程实践"}]
        }""")
        "cxDgXscj" in url -> ok("""{"items":[
            {"kcmc":"工程制图","kch":"DEMO","xh":"example-01","xm":"不保留的学生姓名",
             "xnm":"2026","xqm":"3","xf":"4","cj":"89","jd":"3.75"},
            {"kcmc":"光学","xh":"example-01","xnm":"2026","xqm":"3","xf":"2","cj":"80"},
            {"kcmc":"实习","xh":"example-01","xnm":"2026","xqm":"3","xf":"1","cj":"合格"}
        ]}""")
        "cxRjc" in url -> {
            assertTrue(body.orEmpty().contains("xqh_id=2"))
            ok("""[{"jcmc":"1","qssj":"08:00","jssj":"08:40"}]""")
        }
        "index_cxAreaFive" in url -> ok("2026-2027学年1学期(2026-09-07至2027-02-19)")
        "cxXsksxx" in url -> ok("""{"items":[
             {"kcmc":"光学","kssj":"2027-01-08(9:00-11:00)","cdmc":"报告厅","zwh":"12"},
             {"kcmc":"工程实践","kssj":"未放开不可查","cdmc":"未放开不可查"}
        ]}""")
        "cxKxcdlb" in url -> ok("""{"items":[
            {"cdmc":"二教206","lhmc":"二教","zws":"100"},
            {"cdmc":"二教206","lhmc":"二教","zws":"100"},
            {"cdmc":"一教102","lhmc":"一教","zws":"80"}
        ]}""")
        else -> error("收到意外请求")
    }

    @Test fun oneSchoolSessionYieldsScheduleExamsGradesAndRooms() {
        val mock = FakeSchool(::response)
        val portal = UsstPortal(mock)
        portal.resume(UsstPortal.Service.ACADEMIC)
        val client = UsstAcademicApi(portal, date)
        val result = client.bundle(null)
        assertEquals(student, result.student)
        assertTrue(mock.trace.all { it.first.startsWith("https://") })
        assertEquals(1, mock.trace.count { it.first.startsWith(cas) })
        assertTrue(mock.trace.filter { !it.first.startsWith(cas) }.none { it.third == "test-sso" })
        assertTrue(mock.trace.filter { it.second != null }.all { it.third == "test-academic" })
        assertTrue(mock.trace.all { "password" !in it.second.orEmpty() && "username" !in it.second.orEmpty() })
        val normalized = result.data
        assertFalse(normalized.toString().contains(student))
        assertFalse(normalized.toString().contains("不保留的学生姓名"))
        val model = Schedule.parse(JSONObject().put("data", normalized))
        assertEquals(listOf("工程制图", "光学"), model.courses.map { it.name })
        assertEquals(setOf(2, 4, 6, 8), model.courses[0].weeks)
        assertEquals(setOf(1, 3, 5, 8), model.courses[1].weeks)
        assertEquals(LocalDate.parse("2026-09-07"), model.dateOf(1, 1))
        assertEquals("09:00", model.exams[0].start.toString())
        assertEquals("12", model.exams[0].seat)
        assertNull(model.exams[1].start)
        assertTrue(model.exams[1].room.isEmpty())
        assertEquals(listOf("工程实践"), model.extra)
        val gradeData = checkNotNull(result.grades)
        assertFalse(gradeData.toString().contains(student))
        val gradeList = GradesMath.parse(gradeData)
        assertEquals(3.75, gradeList[0].gpa!!, 0.01)
        assertEquals(3.0, gradeList[1].gpa!!, 0.01)
        assertNull(gradeList[2].gpa)
        assertTrue(gradeList[2].passed)
        assertEquals(3.5, GradesMath.summarize(gradeList).weightedGpa, 0.001)
        val rooms = client.rooms(student, 3, 5, listOf(1, 2, 4))
        assertEquals(listOf("一教102", "二教206"), rooms.map { it.name })
        val fields = mock.trace.last().second.orEmpty().split("&")
        assertTrue(fields.containsAll(listOf("zcd=4", "xqj=5", "jcd=11", "xqh_id=2")))
    }

    @Test fun academicFirstAlsoResumesClassroomUsingDifferentServiceCookies() {
        val mock = FakeSchool { url, body ->
            assertNull(body)
            when {
                url == "$tc/login" -> redirect("$tc:8600/auth/realms/usst/protocol/cas/login")
                "/protocol/cas/login" in url -> redirect("$tc:8600/auth/realms/usst/broker/cas-client/login")
                "/auth/realms" in url -> redirect("http://ehall.usst.edu.cn/amp-auth-adapter/login")
                "amp-auth-adapter" in url -> redirect("$cas/authserver/login")
                url.startsWith(cas) -> redirect("$tc/cas/return")
                "cas/return" in url -> redirect("/user/index", "test-classroom")
                else -> ok("<html>课堂</html>")
            }
        }
        mock.shared["jwgl.usst.edu.cn"] = "test-academic"
        UsstPortal(mock).resume(UsstPortal.Service.CLASSROOM)
        assertEquals("test-classroom", mock.trace.last().third)
        assertTrue(mock.trace.none { it.third == "test-academic" })
        assertTrue(mock.trace.all { it.first.startsWith("https://") })
    }

    @Test fun classroomTicketMayReturnToItsOwnLoginEntryOnce() {
        var signedIn = false
        val mock = FakeSchool { url, _ ->
            when {
                url == "$tc/login" -> if (signedIn) redirect("/user/index") else redirect("$cas/authserver/login")
                url.startsWith(cas) -> redirect("$tc/login?ticket=ST")
                "ticket=ST" in url -> { signedIn = true; redirect("/login", "test-classroom") }
                else -> ok("<html>课堂</html>")
            }
        }
        UsstPortal(mock).resume(UsstPortal.Service.CLASSROOM)
        assertEquals("$tc/user/index", mock.trace.last().first)
        val loop = FakeSchool { _, _ -> redirect("$tc/login") }
        assertThrows(UsstPortal.SignInRequired::class.java) { UsstPortal(loop).resume(UsstPortal.Service.CLASSROOM) }
    }

    @Test fun restrictsSchoolRedirectsAndUpgradesAdvertisedHttpWithoutSendingPlaintext() {
        val suffix = "/amp-auth-adapter/login?service=https%3A%2F%2F1906.usst.edu.cn%2Flogin%3Fa%3D1%26b%3D2"
        assertEquals(adapter + suffix, CampusSession.loginDestination("http://ehall.usst.edu.cn" + suffix))
        assertEquals(adapter + suffix, CampusSession.loginDestination("http://ehall.usst.edu.cn:80" + suffix))
        val broker = "$tc:8600/auth/realms/usst/broker/cas-client/endpoint?service=x%26y"
        assertEquals(broker, CampusSession.loginDestination(broker))
        assertNull(CampusSession.loginDestination("$tc:8600/api/my-semesters"))
        assertNull(CampusSession.loginDestination("$cas:8600/auth/realms/usst/"))
        assertNull(CampusSession.loginDestination(broker.replace("https:", "http:")))
        assertNull(CampusSession.loginDestination(broker.replace(":8600", ":8601")))
        assertTrue(CampusSession.isUsst("$tc/"))
        assertFalse(CampusSession.isUsst("$tc.example.org"))
        assertFalse(CampusSession.isUsst("https://another-campus.example"))
        for (target in listOf("https://jwgl.usst.edu.cn.bad.invalid/","https://unrelated.invalid/",
            "https://ids6.usst.edu.cn:444/authserver","https://test@ids6.usst.edu.cn/",
            "file:///test","javascript:alert(1)", "http://ehall.usst.edu.cn:9000/")) {
            assertNull(CampusSession.loginDestination(target))
            val transport = FakeSchool { _, _ -> redirect(target) }
            assertThrows(UsstPortal.SignInRequired::class.java) { UsstPortal(transport).resume(UsstPortal.Service.ACADEMIC) }
            assertEquals(1, transport.trace.size)
        }
    }

    @Test fun academic901RequiresReauthenticationWithoutMisclassifyingServiceFailure() {
        val expired = FakeSchool { _, _ -> UsstPortal.Response(901, null, "") }
        assertThrows(UsstPortal.SignInRequired::class.java) {
            UsstAcademicApi(UsstPortal(expired), date).bundle(student)
        }
        assertEquals(1, expired.trace.size)
        val unavailable = FakeSchool { _, _ -> UsstPortal.Response(503, null, "") }
        assertEquals(503, assertThrows(UsstPortal.HttpFailure::class.java) {
            UsstAcademicApi(UsstPortal(unavailable), date).bundle(student)
        }.status)
        assertThrows(UsstPortal.HttpFailure::class.java) { UsstPortal(expired).dormFees() }
    }

    @Test fun captchaAndExpiredSessionsReturnToSchoolPageWithoutPostingCredentials() {
        val mock = FakeSchool { _, _ -> ok("""<form id="casLoginForm"><input type="password"></form>""") }
        assertThrows(UsstPortal.SignInRequired::class.java) { UsstPortal(mock).resume(UsstPortal.Service.ACADEMIC) }
        assertEquals(1, mock.trace.size)
        assertNull(mock.trace.single().second)
        val expired = FakeSchool { _, _ -> redirect("$cas/authserver/login") }
        assertThrows(UsstPortal.SignInRequired::class.java) { UsstAcademicApi(UsstPortal(expired), date).bundle(student) }
        assertEquals(1, expired.trace.size)
    }

    @Test fun rejectsIncorrectOrMissingStudentWithoutMergingProfiles() {
        val api = UsstAcademicApi(UsstPortal(FakeSchool(::response)), date)
        assertThrows(ScheduleApi.Rejected::class.java) { api.bundle("other") }
        assertThrows(ScheduleApi.Rejected::class.java) { api.grades("other") }
        assertThrows(ScheduleApi.Rejected::class.java) { api.rooms("other", 1, 1, listOf(1)) }
        val mixed = FakeSchool { url, body ->
            if ("cxDgXscj" in url) ok("""{"items":[{"xh":"other","kcmc":"光学"}]}""") else response(url, body)
        }
        assertThrows(ScheduleApi.Rejected::class.java) { UsstAcademicApi(UsstPortal(mixed), date).bundle(null) }
        val anonymous = FakeSchool { url, _ ->
            if ("cxXsgrkb" in url) ok("""{"kbList":[]}""") else ok("""{"items":[]}""")
        }
        assertThrows(ScheduleApi.Rejected::class.java) { UsstAcademicApi(UsstPortal(anonymous), date).bundle(null) }
    }

    @Test fun optionalFailuresCannotWipePreviousExamAndCalendarOrCancelTheClassroom() {
        val mock = FakeSchool { url, body ->
            if ("cxXsgrkb" in url) response(url, body) else UsstPortal.Response(503, null, "")
        }
        val result = UsstAcademicApi(UsstPortal(mock), date).bundle(student)
        assertNull(result.grades)
        assertTrue(result.data.isNull("exams"))
        val first = UsstAcademicApi(UsstPortal(FakeSchool(::response)), date).bundle(student)
        val old = ScheduleStore.merge(null, first.data, student)
        val merged = ScheduleStore.merge(old, result.data, student)
        assertTrue(merged.getJSONObject("data").getBoolean("examsStale"))
        assertEquals(2, Schedule.parse(merged).exams.size)
        assertEquals("2026-09-07", Schedule.parse(merged).dateOf(1, 1).toString())
    }

    @Test fun switchingSessionDuringNetworkIoDropsLateCookies() {
        var active = true
        val mock = FakeSchool { _, _ ->
            active = false
            redirect("$adapter/return", "stale")
        }
        val portal = UsstPortal(mock) { if (!active) throw CancellationException() }
        assertThrows(CancellationException::class.java) { portal.resume(UsstPortal.Service.CLASSROOM) }
        assertTrue(mock.shared.values.none { it == "stale" })
    }

    @Test fun termBoundariesAndMalformedRows() {
        assertEquals(UsstData.Term("2026", "3"), UsstData.term(LocalDate.of(2027, 1, 15)))
        assertEquals(UsstData.Term("2026", "12"), UsstData.term(LocalDate.of(2027, 2, 1)))
        assertEquals(UsstData.Term("2027", "3"), UsstData.term(LocalDate.of(2027, 8, 1)))
        assertEquals(emptyList<Int>(), UsstData.weeks("1-9999999周"))
        assertEquals(listOf(1, 2, 3, 5, 7), UsstData.weeks("1-3周,3–7周(单)"))
        assertNull(UsstData.calendar("2025-2026学年1学期(2025-09-07至2026-02-19)", UsstData.term(date)))
        assertThrows(ScheduleApi.Rejected::class.java) { UsstData.grades(JSONArray("[{}]")) }
        val malformed = UsstAcademicApi(UsstPortal(FakeSchool { _, _ -> ok("{}") }), date)
        assertThrows(ScheduleApi.Rejected::class.java) { malformed.bundle(student) }
    }
}
