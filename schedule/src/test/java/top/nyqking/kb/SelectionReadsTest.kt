package top.nyqking.kb

import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

internal object ReadFixture {
    const val student = "sample-24"
    val scope = SelectionScope("3".repeat(64))
    val opening: Instant = Instant.parse("2026-12-22T05:00:00Z")

    fun classes(n: Int = 40) = """[{"kch_id":"C1","jxb_id":"T1","jxbmc":"01 班","jxbrl":"40","yxzrs":$n,
        "sksj":"周一 3–4 节","jxdd":"教学楼 A","jsxx":"林老师"},
        {"kch_id":"C1","jxb_id":"T2","jxbmc":"02 班","jxbrl":30,"yxzrs":"28",
        "sksj":"周三 3–4 节","jxdd":"教学楼 B","jsxx":"杨老师"}]"""
    const val chosen = """[{"kch_id":"C0","jxb_id":"T0","jxbmc":"03 班","kcmc":"程序设计","sksj":"周五 6–7 节"}]"""
    private fun record(kind: SelectionRead, rows: String, form: String) = """{
        "path":"${kind.path}","method":"POST","query":{"gnmkdm":"N253512"},"form":$form,"data":$rows}"""

    fun page(includeChosen: Boolean = true, list: String = chosen): String {
        val courses = """{"flag":"uninterpreted","tmpList":[{"kch_id":"C1","kcmc":"工程光学","kch":"OPT101"},
            {"kch_id":"C2","kcmc":"机械原理","kch":"ME212"}]}"""
        val query = """{"kklxdm":"01","xkxnm":"2026","xkxqm":"12"}"""
        val args = """{"kklxdm":"01","kch_id":"C1","xkxnm":"2026","xkxqm":"12"}"""
        val records = listOfNotNull(record(SelectionRead.COURSES, courses, query),
            record(SelectionRead.CLASSES, classes(), args),
            if (includeChosen) record(SelectionRead.CHOSEN, list, query) else null)
        return """{"xh":"$student","xkxnm":"2026","xkxqm":"12","iskxk":"1","njdm_id":"2024",
            "records":[${records.joinToString()}]}"""
    }

    fun parse(json: String = page()) = SelectionReads.snapshot(json, scope, student)
    fun grant(snapshot: SelectionSnapshot = parse(), interval: Int = 60) =
        VacancyGrant(snapshot, SelectionRound.Grade.G2024, snapshot.sections, interval)
}

class SelectionReadsTest {
    private class FixtureSchool : UsstPortal.Transport {
        var detail = ReadFixture.classes()
        var selected = ReadFixture.chosen
        var code = 200
        val calls = mutableListOf<String>()
        override fun getCookies(url: String) = "synthetic"
        override fun setCookie(url: String, value: String) = error("unexpected cookie mutation")
        override fun send(url: String, body: String?, cookies: String): UsstPortal.Response {
            assertEquals("synthetic", cookies)
            assertTrue(url.startsWith(UsstPortal.JWGL + "/jwglxt/xsxk/zzxkyzb"))
            assertTrue(url.endsWith("?gnmkdm=N253512"))
            calls.add(url)
            val data = when {
                SelectionRead.CLASSES.path in url -> {
                    assertEquals("kklxdm=01&kch_id=C1&xkxnm=2026&xkxqm=12", body)
                    detail
                }
                SelectionRead.CHOSEN.path in url -> selected
                else -> error("not a known read")
            }
            return UsstPortal.Response(code, null, data)
        }
    }

    @Test fun htmlIsNeverMistakenForEmptyRowsAndObservedCourseAndClassIdsRemainDistinct() {
        val page = ReadFixture.parse()
        assertEquals(listOf("C1", "C2"), page.courses.map { it.id })
        assertEquals(listOf("T1", "T2"), page.sections.map { it.target.jxbId })
        assertEquals(listOf(0, 2), page.sections.map { it.seats!!.remaining })
        assertEquals("林老师", page.sections.first().target.course.teacher)
        assertEquals("教学楼 B", page.sections.last().room)
        assertEquals("T0", page.chosen!!.single().section)
        assertNull(ReadFixture.parse(ReadFixture.page(false)).chosen)
        assertTrue(ReadFixture.parse(ReadFixture.page(list = "[]")).chosen!!.isEmpty())
        assertThrows(WatchFailure::class.java) { SelectionReads.json("<html>登录</html>") }
        assertThrows(IllegalArgumentException::class.java) { SelectionReads.chosen(SelectionReads.json("{}")) }
    }

    @Test fun foreignOwnerWrongTermOverlappingControlsOrNonReadRoutesCannotBeGranted() {
        val page = ReadFixture.page()
        for (bad in listOf(
            page.replace(ReadFixture.student, "different"),
            page.replace("2026", "2025"), page.replace("12\"", "3\""),
            page.replace("cxJxbWithKchZzxkYzb", "saveSomething"),
            page.replace("N253512", "N000000"),
            page.replace("\"kch_id\":\"C1\"", "\"token\":\"test\""),
            page.replace("T2", "T1"), page.replace("2024", "2025"),
            page.replace("\"iskxk\":\"1\"", "\"iskxk\":\"0\""),
            page.replace("\"jxbrl\":\"40\"", "\"jxbrl\":null"),
        )) assertThrows(Exception::class.java) { ReadFixture.grant(ReadFixture.parse(bad)) }
        assertThrows(IllegalArgumentException::class.java) { ReadFixture.grant(interval = 1) }
        val snapshot = ReadFixture.parse()
        assertThrows(IllegalArgumentException::class.java) {
            VacancyGrant(snapshot, SelectionRound.Grade.G2024, listOf(ReadFixture.parse().sections.first()), 60)
        }
    }

    @Test fun missingTermAllowsViewingOnlyAndNoLongerOfferedSectionsDisappear() {
        val page = ReadFixture.page()
        val stripped = page.replace("\"kch_id\":\"C1\",\"xkxnm\":\"2026\",\"xkxqm\":\"12\"", "\"kch_id\":\"C1\"")
        val display = ReadFixture.parse(stripped)
        assertEquals(2, display.sections.size)
        assertNull(display.sections.first().request)
        assertThrows(IllegalArgumentException::class.java) { ReadFixture.grant(display) }
        val root = SelectionReads.json(page).asJsonObject
        val records = root.getAsJsonArray("records")
        val refresh = records[1].deepCopy().asJsonObject
        refresh.getAsJsonArray("data").remove(0)
        records.add(refresh)
        assertEquals("T2", ReadFixture.parse(root.toString()).sections.single().target.jxbId)
    }

    @Test fun allowsOnlyTrustedResourcesAndExactReadPaths() {
        val path = UsstPortal.JWGL + SelectionRead.CLASSES.path
        assertEquals(UsstPortal.JWGL + "/jwglxt/xsxk/zzxkyzbjk_cxJxbWithKchZzxkYzb.html", path)
        assertTrue(SelectionRead.allowedResource(path, "POST"))
        assertTrue(SelectionRead.allowedResource(SelectionRound.ENTRY, "GET"))
        assertTrue(SelectionRead.allowedResource(UsstPortal.JWGL + "/jwglxt/js/common.js", "GET"))
        for (url in listOf(path.replace("https:", "http:"), path.replace(".cn/", ".cn.example/"),
            path.replace("/jwglxt/", "/other/../jwglxt/"), path.replace("cxJxb", "saveJxb"),
            UsstPortal.Service.ACADEMIC.entry, "https://example.invalid/a.js", path + "/more"))
            assertFalse(SelectionRead.allowedResource(url, "POST"))
        assertFalse(SelectionRead.allowedResource(path, "DELETE"))
    }

    @Test fun fullReadsOnlyClassAndPositiveVacancyChecksAlreadyChosenCourse() {
        val fake = FixtureSchool()
        val grant = ReadFixture.grant()
        fun read() = SchoolVacancyReader.inspect(UsstPortal(fake), grant, grant.items.first()).outcome
        assertEquals(WatchOutcome.FULL, read())
        assertEquals(1, fake.calls.size)
        fake.detail = ReadFixture.classes(39)
        assertEquals(WatchOutcome.AVAILABLE, read())
        assertEquals(3, fake.calls.size)
        fake.selected = ReadFixture.chosen.replace("C0", "C1")
        assertEquals(WatchOutcome.OTHER_CLASS, read())
        fake.selected = fake.selected.replace("T0", "T1")
        assertEquals(WatchOutcome.ALREADY, read())
        assertTrue(fake.calls.all { SelectionRead.CLASSES.path in it || SelectionRead.CHOSEN.path in it })
    }

    @Test fun expiryThrottlingAndChallengesStopWithoutSessionRetryOrFollowingRedirects() = runTest {
        for ((code, expected) in listOf(901 to WatchBlock.SESSION, 302 to WatchBlock.SESSION, 403 to WatchBlock.SESSION,
            429 to WatchBlock.LIMIT, 200 to WatchBlock.CHALLENGE)) {
            val fake = FixtureSchool().apply { this.code = code; detail = "<html>验证码</html>" }
            val grant = ReadFixture.grant()
            var elapsed = 0L
            val watch = VacancyWatch(grant, VacancyReader { item, _ ->
                SchoolVacancyReader.inspect(UsstPortal(fake), grant, item)
            }, { ReadFixture.opening }, { elapsed })
            repeat(3) { elapsed += 60_000; watch.advance { true } }
            assertEquals(expected, watch.blocked)
            assertEquals(1, fake.calls.size)
        }
    }

    @Test fun oneClassPerIntervalNoImmediateReplayAndNoRepeatAlert() = runTest {
        var elapsed = 0L
        val calls = mutableListOf<String>()
        val watch = VacancyWatch(ReadFixture.grant(), VacancyReader { item, _ ->
            calls.add(item.target.jxbId)
            VacancyResult(SeatCount(40, 39), WatchOutcome.AVAILABLE)
        }, { ReadFixture.opening }, { elapsed })
        watch.advance { true }
        elapsed = 59_999
        watch.advance { true }
        assertTrue(calls.isEmpty())
        repeat(4) { elapsed += 60_000; watch.advance { true }; watch.advance { true } }
        assertEquals(listOf("T1", "T2"), calls)
        assertTrue(watch.complete)
    }

    @Test fun outsideAuthorizedTimeAndChangedClassNeverGenerateAnAlert() = runTest {
        val grant = ReadFixture.grant()
        var elapsed = 0L
        val watch = VacancyWatch(grant, VacancyReader { _, _ -> error("unexpected read") },
            { Instant.parse("2026-12-22T15:00:00Z") }, { elapsed })
        elapsed = 60_000
        watch.advance { true }
        assertEquals(WatchBlock.WINDOW, watch.blocked)
        val fake = FixtureSchool().apply { detail = ReadFixture.classes(39).replace("林老师", "陈老师") }
        assertThrows(IllegalArgumentException::class.java) {
            SchoolVacancyReader.inspect(UsstPortal(fake), grant, grant.items.first())
        }
        assertEquals(1, fake.calls.size)
    }
}
