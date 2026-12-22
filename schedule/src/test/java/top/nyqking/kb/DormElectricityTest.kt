package top.nyqking.kb

import java.net.SocketTimeoutException
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DormElectricityTest {
    private val dorm = UsstPortal.Service.DORM
    private val api = "https://ssgl.usst.edu.cn/api/Voucher/GetDormElectricityFees"
    private val cas = "https://ids6.usst.edu.cn/authserver/login"
    private val student = "008888"
    private val now = 1_798_000_000_000L
    private val fields = """
        "SurplusZMMoney":"36.50 元","SurplusZM":"57.40度",
        "SurplusKTMoney":"0.00 元","SurplusKT":0,
        "Name":"不要留存的名字","Building":"不要留存的寝室","Extra":{"secret":"不要留存的内容"}
    """.trimIndent()

    private fun document(
        values: String = fields,
        id: String = "\"$student\"",
        success: String = "true",
        status: String = "200",
    ) = """{"Success":$success,"Status":$status,"Data":{"StudentId":$id,$values}}"""

    private fun json(text: String, type: String = "application/json; charset=utf-8") =
        UsstPortal.Response(200, null, text, contentType = type)

    private fun parse(text: String, expected: String = student) = DormElectricity.parse(json(text), expected) { now }
    private fun failed(problem: DormProblem) = DormResult.Failed(problem)

    @Test fun readsExactlyTheFourValuesPreservingZeroesAndDecimalPrecision() {
        val result = DormResult.Updated(DormSnapshot(DormReadings("36.50", "57.40", "0.00", "0"), now))
        assertEquals(result, parse(document()))
        assertEquals(result, parse(document(status = "\"200\"")))
        assertEquals(result, parse(document(status = "200.0")))
        assertEquals(result, parse(document(id = "8888"), "8888"))
        val saved = DormElectricity.encode(result.snapshot)
        assertEquals(result.snapshot, DormElectricity.decode(saved))
        assertFalse(saved.contains("不要留存"))
        assertFalse(saved.contains(student))
        assertFalse(result.toString().contains("不要留存"))
        assertFalse(json(document()).toString().contains("不要留存"))
    }

    @Test fun doesNotCoerceMissingReadingsOrUnknownUnitsIntoZero() {
        val partial = parse(document(""""SurplusZM":null,"SurplusKTMoney":"  ","SurplusKT":"0 度""""))
        val snapshot = (partial as DormResult.Updated).snapshot
        assertEquals(DormReadings(null, null, null, "0"), snapshot.values)
        assertEquals(snapshot, DormElectricity.decode(DormElectricity.encode(snapshot)))
        assertEquals(failed(DormProblem.NO_READINGS), parse(document(""""SurplusKTMoney":null""")))
        assertEquals(failed(DormProblem.NO_READINGS), parse(document(
            """"SurplusKTMoney":"12度","SurplusZM":"地址 123","SurplusZMMoney":false,"SurplusKT":"1e8"""",
        )))
        val negative = parse(document(""""SurplusZMMoney":"-1.50元"""")) as DormResult.Updated
        assertEquals("-1.50", negative.snapshot.values.lightMoney)
    }

    @Test fun detectsAnonymousHttpSuccessAndRejectsWrongBusinessTypes() {
        for (code in listOf("999", "\"999\"")) {
            assertEquals(failed(DormProblem.SIGN_IN), parse("""{"Success":true,"Status":$code,"Data":null}"""))
            assertEquals(failed(DormProblem.SIGN_IN), parse("""{"Success":true,"Status":$code,"Data":""}"""))
        }
        for (value in listOf("false", "1", "\"true\"", "null", "[]")) {
            assertEquals(failed(DormProblem.INVALID_RESPONSE), parse(document(success = value)))
        }
        for (code in listOf("201", "0", "null", "\" 200\"", "\"0200\"", "false")) {
            assertEquals(failed(DormProblem.INVALID_RESPONSE), parse(document(status = code)))
        }
    }

    @Test fun rejectsHtmlTrailingJunkLenientJsonDuplicatesAndWrongContentType() {
        for (value in listOf(
            "", "<html>验证</html>", "[]", "null", document() + "{}", document() + " /* bad */",
            document().replace("\"Status\"", "Status"), document().replace("\"Success\"", "'Success'"),
            document().replace("\"Status\":", "\"Status\":999,\"Status\":"),
            document().replace("\"StudentId\":", "\"StudentId\":\"other\",\"StudentId\":"),
            document().dropLast(1), """{"Success":true,"Status":200,"Data":{}}""",
        )) assertEquals(failed(DormProblem.INVALID_RESPONSE), parse(value))
        assertEquals(failed(DormProblem.INVALID_RESPONSE), DormElectricity.parse(json(document(), "text/html"), student) { now })
        assertEquals(failed(DormProblem.INVALID_RESPONSE), DormElectricity.parse(
            UsstPortal.Response(204, null, document(), contentType = "application/json"), student,
        ) { now })
    }

    @Test fun identityIsAnExactVerifiedStudentNumberAndNeverAClassroomUid() {
        for (id in listOf("\"other\"", "8888", "\"8888\"", "\"008888 \"")) {
            assertEquals(failed(DormProblem.ACCOUNT_MISMATCH), parse(document(id = id)))
        }
        for (id in listOf("null", "\"\"", "[]", "false")) {
            assertEquals(failed(DormProblem.INVALID_RESPONSE), parse(document(id = id)))
        }
        for (expected in listOf("", "@course", " 008888 ", "x/../y")) {
            assertEquals(failed(DormProblem.VERIFY_STUDENT), parse(document(), expected))
            assertNull(DormElectricity.owner("session", expected))
        }
        assertNotEquals(DormElectricity.owner("one", student), DormElectricity.owner("two", student))
        assertNotEquals(DormElectricity.owner("one", student), DormElectricity.owner("one", "8888"))
        assertNull(DormElectricity.owner(null, student))
        for (invalid in listOf(null, "0|1|2|3|4", "$now||||", "$now|name|||", "$now|1|2|3|4|5")) {
            assertNull(DormElectricity.decode(invalid))
        }
    }

    private class Fake(
        val answer: (String) -> UsstPortal.Response,
    ) : UsstPortal.Transport {
        var flushes = 0
        override fun flushCookies() { flushes++ }
        val requests = mutableListOf<Pair<String, String>>()
        val jar = mutableMapOf(
            "ids6.usst.edu.cn" to "simulated-cas",
            "1906.usst.edu.cn" to "simulated-classroom",
            "jwgl.usst.edu.cn" to "simulated-academic",
        )
        override fun getCookies(url: String) = jar[URI(url).host].orEmpty()
        override fun setCookie(url: String, value: String) { jar[URI(url).host] = value }
        override fun send(url: String, body: String?, cookies: String): UsstPortal.Response {
            assertNull(body)
            requests += url to cookies
            return answer(url)
        }
    }

    private val anonymous get() = json("""{"Success":true,"Status":999,"Data":null}""")

    @Test fun ticketCanReturnToTheCleanHomeWithoutExpandingCookieScope() = runBlocking {
        var homes = 0
        var calls = 0
        val web = Fake { url ->
            when (url) {
                api -> if (calls++ == 0) anonymous else json(document())
                dorm.entry -> if (homes++ == 0) UsstPortal.Response(302, cas, "")
                    else UsstPortal.Response(200, null, "<html></html>")
                cas -> UsstPortal.Response(302, dorm.entry + "?ticket=test", "")
                dorm.entry + "?ticket=test" -> UsstPortal.Response(302, "/", "", listOf(
                    "local=1; Domain=.ssgl.usst.edu.cn; Secure",
                    "broad=1; Domain=.usst.edu.cn; Secure",
                    "sibling=1; domain=jwgl.usst.edu.cn",
                ))
                else -> error("unexpected destination")
            }
        }
        assertEquals(parse(document()), DormElectricity.query(UsstPortal(web), student, false) { now })
        assertEquals(2, homes)
        assertEquals("local=1; Domain=.ssgl.usst.edu.cn; Secure", web.requests.last().second)
        assertNull(dorm.navigation(dorm.entry + "a/../api/other"))
    }

    @Test fun resumesOnceUsingOnlyCookiesOfEachDestinationAndParameterlessGets() = runBlocking {
        var calls = 0
        val web = Fake { url ->
            when (url) {
                api -> if (calls++ == 0) anonymous else json(document())
                dorm.entry -> UsstPortal.Response(302, cas, "")
                cas -> UsstPortal.Response(302, dorm.entry + "?ticket=example", "")
                dorm.entry + "?ticket=example" -> UsstPortal.Response(200, null, "<html></html>", listOf("simulated-dorm"))
                else -> error("unexpected host")
            }
        }
        val reply = DormElectricity.query(UsstPortal(web), student, false) { now }
        assertEquals(parse(document()), reply)
        assertEquals(listOf(
            api to "", dorm.entry to "", cas to "simulated-cas",
            dorm.entry + "?ticket=example" to "", api to "simulated-dorm",
        ), web.requests)
        assertEquals("simulated-classroom", web.jar["1906.usst.edu.cn"])
        assertEquals("simulated-academic", web.jar["jwgl.usst.edu.cn"])
    }

    @Test fun staleHomeCanReachExistingCasOnceAndThenReuseTheRotatedCookie() = runBlocking {
        val callback = dorm.entry + "default.aspx?ticket=fixture"
        var live = false
        val web = Fake { url ->
            when (url) {
                api -> if (live) json(document()) else anonymous
                dorm.entry -> UsstPortal.Response(200, null, "<html>home</html>")
                UsstPortal.DORM_LOGIN -> UsstPortal.Response(302, callback, "")
                callback -> {
                    live = true
                    UsstPortal.Response(200, null, "", listOf("fresh=fixture; Secure; HttpOnly"))
                }
                else -> error("unexpected hop")
            }
        }
        repeat(2) { assertEquals(parse(document()), DormElectricity.query(UsstPortal(web), student, false) { now }) }
        assertEquals(listOf(api, dorm.entry, api, UsstPortal.DORM_LOGIN, callback, api, api), web.requests.map { it.first })
        assertEquals("simulated-cas", web.requests[3].second)
        assertTrue(web.requests.last().second.startsWith("fresh="))
        assertEquals(2, web.flushes)
    }

    @Test fun noCasCookieAndNetworkErrorsNeverReplayAServiceTicket() = runBlocking {
        val web = Fake { url -> if (url == api) anonymous else UsstPortal.Response(200, null, "<html>home</html>") }
        web.jar.clear()
        assertEquals(failed(DormProblem.SIGN_IN), DormElectricity.query(UsstPortal(web), student, false))
        assertEquals(listOf(api, dorm.entry, api), web.requests.map { it.first })
        val errors = listOf(
            DormProblem.SCHOOL_TLS to Fake { throw javax.net.ssl.SSLException("fixture") },
            DormProblem.RATE_LIMITED to Fake { UsstPortal.Response(429, null, "") },
            DormProblem.INVALID_RESPONSE to Fake { UsstPortal.Response(503, null, "") },
            DormProblem.RELAY_TIMEOUT to Fake { throw DormAccessFailure(DormProblem.RELAY_TIMEOUT) },
        )
        for ((expected, client) in errors) {
            assertEquals(failed(expected), DormElectricity.query(UsstPortal(client), student, false))
            assertEquals(1, client.requests.size)
            assertEquals(0, client.flushes)
        }
    }

    @Test fun stopsAtSchoolLoginAndNeverFollowsTheApiRedirect() = runBlocking {
        for (first in listOf(anonymous, UsstPortal.Response(401, null, ""), UsstPortal.Response(403, null, ""),
            UsstPortal.Response(302, "https://outside.invalid/", ""))) {
            val web = Fake { url -> if (url == api) first else UsstPortal.Response(200, null, """<input type="password">""") }
            assertEquals(failed(DormProblem.SIGN_IN), DormElectricity.query(UsstPortal(web), student, false))
            assertEquals(listOf(api, dorm.entry), web.requests.map { it.first })
        }
    }

    @Test fun visibleLoginOnlyRetriesTheReadOnceAndDoesNotLoopOnFailure() = runBlocking {
        val web = Fake { anonymous }
        assertEquals(failed(DormProblem.SIGN_IN), DormElectricity.query(UsstPortal(web), student, true))
        assertEquals(listOf(api, api), web.requests.map { it.first })
    }

    @Test fun exactHttpsAndSchoolDomainBoundariesAreIndependentFromClassroomAndAcademic() {
        assertEquals(cas, dorm.navigation(cas))
        assertTrue(dorm.returned(dorm.entry))
        assertTrue(dorm.returned(dorm.entry + "?ticket=example"))
        assertFalse(dorm.returned(cas))
        assertNull(CampusSession.loginDestination(dorm.entry))
        for (url in listOf(
            "http://ssgl.usst.edu.cn/", "https://ssgl.usst.edu.cn.evil.invalid/", "https://ssgl.usst.edu.cn:8600/",
            "https://user@ssgl.usst.edu.cn/", "https://jwgl.usst.edu.cn/", "https://1906.usst.edu.cn/login",
            "https://ids6.usst.edu.cn/unrelated", "javascript:alert(1)", api,
        )) {
            assertNull(dorm.navigation(url))
            val web = Fake { UsstPortal.Response(302, url, "") }
            org.junit.Assert.assertThrows(UsstPortal.SignInRequired::class.java) { UsstPortal(web).resume(dorm) }
            assertEquals(1, web.requests.size)
        }
    }

    @Test fun timeoutWrongAccountAndUserSwitchNeverRetryOtherServices() = runBlocking {
        val offline = Fake { throw SocketTimeoutException("do not display") }
        assertEquals(failed(DormProblem.UNREACHABLE), DormElectricity.query(UsstPortal(offline), student, false))
        assertEquals(1, offline.requests.size)
        val wrong = Fake { json(document(id = "\"other\"")) }
        assertEquals(failed(DormProblem.ACCOUNT_MISMATCH), DormElectricity.query(UsstPortal(wrong), student, false))
        assertEquals(1, wrong.requests.size)
        var valid = true
        val late = Fake {
            valid = false
            UsstPortal.Response(200, null, document(), listOf("stale"), "application/json")
        }
        val result = runCatching {
            DormElectricity.query(UsstPortal(late) { if (!valid) throw CancellationException() }, student, false)
        }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertFalse(late.jar.containsValue("stale"))
    }
}
