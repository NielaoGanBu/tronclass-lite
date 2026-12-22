package top.nyqking.kb

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import top.nyqking.kb.ui.compactWeekRoom

class UsstIntegrationTest {
    private val data = JSONObject().put("courses", JSONArray())
    private fun backup(school: String?, username: String = "synthetic"): String {
        val schedule = JSONObject().put("username", username).put("data", data.put("school", school))
        return JSONObject().put("app", "usst-kb").put("version", 2).put("schedule", schedule).toString()
    }

    @Test fun namesComeOnlyFromMatchingStudentRecords() {
        val raw = JSONObject("""{"kbList":[{"xm":"授课教师","xh":"0001"}],"xsxx":{"xh":"0002","xm":"他人"}}""")
        assertNull(UsstData.studentName(raw, "0001"))
        raw.put("xsxxList", JSONArray("""[{"XH":"0001","XM":"张小明"}]"""))
        assertEquals("张小明", UsstData.studentName(raw, "0001"))
        raw.put("studentInfo", JSONObject("""{"xh":"0001","xm":"冲突姓名"}"""))
        assertNull(UsstData.studentName(raw, "0001"))
    }

    @Test fun acceptsOfficialAndLegacyUsstBackupsOnly() {
        assertTrue(Backup.inspect(backup(null)).hasSchedule)
        assertTrue(Backup.inspect(backup("usst")).hasSchedule)
        assertThrows(IllegalArgumentException::class.java) { Backup.inspect(backup("other")) }
        assertThrows(IllegalArgumentException::class.java) { Backup.inspect(backup("usst", " @import")) }
        assertThrows(IllegalArgumentException::class.java) { Backup.inspect(backup("usst").replace("usst-kb", "other")) }
    }

    @Test fun serviceResponsesMustBelongToTheUsstEdition() {
        assertTrue(ScheduleStore.isUsstProfile(data, "synthetic"))
        assertTrue(ScheduleStore.isUsstProfile(data.put("school", "usst"), "synthetic"))
        assertFalse(ScheduleStore.isUsstProfile(data.put("school", "custom"), "synthetic"))
        assertFalse(ScheduleStore.isUsstProfile(data.put("school", "usst"), "@custom"))
    }

    @Test fun linksWorkFromSharedMessagesCameraAndBrowser() {
        val sample = JSONObject().put("t", "o").put("v", 1).put("n", "同学")
        val code = ShareCodec.encode(sample)
        val link = ShareCodec.link(sample)
        assertEquals(code, ShareCodec.payloadFromText(link))
        assertEquals(code, ShareCodec.payloadFromText("课表分享\n$link"))
        assertEquals(code, ShareCodec.payloadFromText("usstkb://share#$code"))
        assertEquals(code, ShareCodec.payloadFromText("https://kb.nyqking.top/s#$code"))
        assertEquals("同学", ShareCodec.parse(ShareCodec.decode(code)).name)
    }

    @Test fun rejectsOtherOriginsCredentialsAndUnrelatedPaths() {
        listOf(
            "https://kb.nyqking.top/something#abc", "https://kb.nyqking.top.invalid/s/#abc",
            "https://kb.nyqking.top@invalid.test/s/#abc", "http://kb.nyqking.top/s/#abc",
            "usstkb://wrong#abc", "usstkb://share#x&bad", "usstkb://share#",
            "usstkb://share#" + "x".repeat(131073),
        ).forEach { assertNull(it.take(80), ShareCodec.payloadFromText(it)) }
    }

    @Test fun compressedSharesMustBeCompleteAndBounded() {
        val encoded = ShareCodec.encode(JSONObject().put("v", 1).put("name", "课程".repeat(500)))
        assertTrue(runCatching { ShareCodec.decode(encoded.dropLast(4)) }.isFailure)
        assertTrue(runCatching { ShareCodec.decode("not_a_schedule") }.isFailure)
        assertThrows(IllegalArgumentException::class.java) {
            ShareCodec.encode(JSONObject().put("payload", "x".repeat(1024 * 1024)))
        }
    }

    @Test fun rejectsOversizeBackupAndReadsUtf8Bom() {
        val json = backup("usst")
        assertEquals(json, Backup.readJson(("\uFEFF" + json).byteInputStream()))
        assertThrows(IllegalArgumentException::class.java) {
            Backup.readJson("x".repeat(8 * 1024 * 1024 + 1).byteInputStream())
        }
    }

    @Test fun roomAbbreviationsKeepTheDoorNumber() {
        assertEquals("一教 302", compactWeekRoom("第一教学楼 302"))
        assertEquals("二教 108", compactWeekRoom("二教学楼108"))
        assertEquals("实验中心\n106", compactWeekRoom("实验中心 106"))
        assertEquals("体育馆", compactWeekRoom("体育馆"))
    }
}
