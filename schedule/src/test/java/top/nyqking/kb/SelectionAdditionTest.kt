package top.nyqking.kb

import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectionAdditionTest {
    @Test fun courseSpecificDisplayControlsAreRefetchedAndCannotChangeTermOrMajor() = runTest {
        for (extra in listOf("", "<input name='zyh_id' value='other'>", "<input name='xkxqm' value='3'>",
            "<input name='sfyzm' value='1'>", "<input name='rwlx' value='2'>")) {
            val f = SelectionAutoFixture()
            f.displayHtml = "<input name='rwlx' value='3'>" + extra
            f.controls.remove("rwlx")
            val engine = f.watch()
            f.tick(engine)
            if (extra.isEmpty()) {
                assertEquals("3", f.posts.single()["rwlx"])
                assertEquals(WatchOutcome.ADDED, engine.rows.single().outcome)
            } else {
                assertTrue(f.posts.isEmpty() && engine.blocked != null)
            }
        }
    }

    @Test fun previousReceiptLocksCourseEvenIfOfficialListLaterChanges() = runTest {
        val f = SelectionAutoFixture()
        f.tick(f.watch())
        f.roster = f.original
        val retry = f.watch()
        f.tick(retry)
        assertEquals(WatchBlock.DUPLICATE, retry.blocked)
        assertEquals(1, f.posts.size)
    }

    @Test fun ledgerFailureDoesNotSendAndLossOfSessionDuringPrecheckStopsImmediately() = runTest {
        val f = SelectionAutoFixture()
        val watch = f.watch()
        f.afterReserve = { throw IOException() }
        f.tick(watch)
        assertTrue(f.posts.isEmpty() && watch.blocked != null)
        val changed = SelectionAutoFixture()
        changed.onRead = { if (it == SelectionPost.TITLE) changed.cookies = "rotated" }
        val engine = changed.watch()
        changed.tick(engine)
        assertEquals(WatchBlock.SESSION, engine.blocked)
        assertTrue(changed.reads.none { it.first == SelectionPost.CONFLICT })
        assertTrue(changed.posts.isEmpty())
    }

    @Test fun realProtocolWaitsForVacancyPrechecksThenPostsExactFormOnceAndPreservesAllChosen() = runTest {
        val f = SelectionAutoFixture().apply { seats = 0 }
        val engine = f.watch()
        f.tick(engine, 0)
        f.tick(engine, 59_999)
        assertTrue(f.reads.isEmpty())
        f.tick(engine, 1)
        assertEquals(WatchOutcome.FULL, engine.rows.single().outcome)
        assertTrue(f.posts.isEmpty() && f.reserved.isEmpty())
        assertEquals(2, f.reads.size)
        f.seats = 1
        repeat(4) { f.tick(engine) }
        assertNull(engine.blocked)
        assertEquals(WatchOutcome.ADDED, engine.rows.single().outcome)
        assertTrue(engine.complete)
        assertFalse(f.pending)
        assertEquals(listOf("C1"), f.clicked)
        val common = mapOf("jxb_ids" to "fresh+1/=", "xkxnm" to "2026", "xkxqm" to "12",
            "kch_id" to "C1", "csrftoken" to "fresh-csrf")
        val checks = f.reads.filter { it.first in setOf(SelectionPost.TITLE, SelectionPost.CONFLICT) }
        assertEquals(listOf(SelectionPost.TITLE, SelectionPost.CONFLICT), checks.map { it.first })
        assertEquals(common + mapOf("bj" to "2", "njdm_id" to "2024", "zyh_id" to "MAJOR", "kklxdm" to "10"), checks[0].second)
        assertEquals(common + ("sfyxsksjct" to "0"), checks[1].second)
        assertEquals(common + mapOf("kcmc" to "建筑与艺术", "xklc" to "1", "xkkz_id" to "BATCH", "kklxdm" to "10",
            "rwlx" to "2", "rlkz" to "0", "cdrlkz" to "1", "rlzlkz" to "0", "njdm_id" to "2024",
            "zyh_id" to "MAJOR", "xxkbj" to "0", "cxbj" to "0", "qz" to "0", "jcxx_id" to "", "sxbj" to "1"),
            f.posts.single())
        assertEquals(2, f.reads.count { "ChoosedDisplay" in it.first })
        assertTrue(f.roster.contains("original"))
    }

    @Test fun allCapacitySwitchCombinationsAreDerivedFromLivePage() = runTest {
        for (mask in 0..7) {
            val f = SelectionAutoFixture()
            val watch = f.watch()
            listOf("rlkz","cdrlkz","rlzlkz").forEachIndexed { i, key ->
                f.controls[key] = ((mask shr i) and 1).toString()
            }
            f.tick(watch)
            assertEquals(if (mask == 0) "0" else "1", f.posts.single()["sxbj"])
        }
    }

    @Test fun multipleExplicitClassesUseIndependentLocksAndCumulativeRoster() = runTest {
        val f = SelectionAutoFixture()
        val watch = f.watch(2)
        f.tick(watch)
        assertFalse(watch.complete)
        assertEquals(listOf("C1"), f.clicked)
        f.tick(watch)
        assertEquals(listOf("C1","C2"), f.clicked)
        assertTrue(watch.complete && watch.rows.all { it.outcome == WatchOutcome.ADDED })
        assertEquals(3, SelectionReads.chosen(SelectionReads.json(f.roster)).size)
    }

    @Test fun defaultAndExistingReminderNeverCallPrechecksOrSubmitEvenWhenEligible() = runTest {
        val f = SelectionAutoFixture()
        val task = f.task()
        val reader = VacancyReader { item, _ -> SchoolVacancyReader.inspect(UsstPortal(f), task, item) }
        val watch = VacancyWatch(task, reader, { f.now }, { f.elapsed })
        f.elapsed += 60_000
        watch.advance { true }
        assertEquals(WatchOutcome.AVAILABLE, watch.rows.single().outcome)
        assertTrue(f.reads.none { it.first == SelectionPost.TITLE || it.first == SelectionPost.CONFLICT })
        assertTrue(f.posts.isEmpty() && f.reserved.isEmpty())
    }

    @Test fun grantNeedsEveryExactClassAndACompleteNonemptyUnfilteredRoster() {
        val f = SelectionAutoFixture()
        assertThrows(Exception::class.java) { AdditionGrant.authorize(f.task(2), setOf("J1")) }
        assertThrows(Exception::class.java) { AdditionGrant.authorize(f.task(), setOf("J2")) }
        assertThrows(Exception::class.java) { AdditionGrant.authorize(f.task(), setOf("J1","J2")) }
        val raw = f.document()
        listOf(raw.replace(f.roster, "[]"), raw.replace("综合素养","其他"), raw.replace("\"jxbzls\":1", "\"jxbzls\":2"),
            raw.replace("10\"", "01\""), raw.replace("PHY", "GE1"), raw.replace("周五第5-6节", "周一第4-6节"),
            raw.replace("\"xf\":3", "\"xf\":35"), raw.replace("\"xf\":3", "\"xf\":null"),
            raw.replace("周五第5-6节", "待定"), raw.replace("\"xklc\":\"1\"", "\"xklc\":\"2\""),
            raw.replace("original", ""), raw.replace("OTHER", "C1")).forEach { invalid ->
            assertThrows(Exception::class.java) { AdditionGrant.validate(f.task(data = f.snapshot(invalid))) }
        }
    }

    @Test fun currentControlsFreshTokenTermAccountGradeAndPermissionMustBeVerified() = runTest {
        for ((key, value) in mapOf("csrftoken" to "", "xh" to "someone", "xkxnm" to "2027", "xkxqm" to "3",
            "iskxk" to "0", "njdm_id" to "2023", "zyh_id" to "changed", "xklc" to "2", "kklxdm" to "01",
            "sfyxsksjct" to "1", "cxbj" to "1", "qz" to "9", "jcxx_id" to "book", "xkkz_id" to "other",
            "rlkz" to "unknown", "xxkbj" to "", "rwlx" to "")) {
            val f = SelectionAutoFixture()
            val watch = f.watch()
            f.controls[key] = value
            f.tick(watch)
            assertTrue("blocked $key", watch.blocked != null)
            assertTrue(f.posts.isEmpty() && f.reserved.isEmpty())
        }
    }

    @Test fun changedClassAndUnknownInteractionPauseBeforeReservation() = runTest {
        for (replace in listOf("J1" to "other", "郑老师" to "教师变更", "fresh+1/=" to "J1,J2",
            "\"jxbzls\":1" to "\"jxbzls\":2", "\"xf\":2" to "\"xf\":5",
            "\"kch_id\":\"C1\"" to "\"kch_id\":\"C2\"", "\"do_jxb_id\"" to "\"confirm\":true,\"do_jxb_id\"")) {
            val f = SelectionAutoFixture()
            val engine = f.watch()
            f.change = { it.replace(replace.first, replace.second) }
            f.tick(engine)
            assertTrue(engine.blocked != null && f.posts.isEmpty() && f.reserved.isEmpty())
        }
    }

    @Test fun bothChecksRequireUnambiguousPositiveFlagAndNoPrompts() = runTest {
        for (bad in listOf("""{"flag":0}""", """{"flag":1,"msg":"请确认"}""", """{"flag":"1","captcha":true}""",
            """{"flag":1,"next":{}}""", """{"flag":0,"flag":1}""", """{"flag":true}""", "<html>login</html>", "{}")) {
            for (first in listOf(true,false)) {
                val f = SelectionAutoFixture()
                val engine = f.watch()
                if (first) f.title = bad else f.conflict = bad
                f.tick(engine)
                assertTrue(engine.blocked != null && f.posts.isEmpty() && f.reserved.isEmpty())
                assertEquals(!first, f.reads.any { it.first == SelectionPost.CONFLICT })
            }
        }
    }

    @Test fun preexistingAndPostSubmitRecordChangesAreNeverAcceptedOrRepaired() = runTest {
        for (before in listOf(true, false)) {
            val f = SelectionAutoFixture()
            val engine = f.watch()
            if (before) f.roster = f.roster.replace("original", "other") else f.after = "[${f.enrolled()}]"
            repeat(3) { f.tick(engine) }
            assertEquals(if (before) WatchBlock.ROSTER else WatchBlock.UNKNOWN, engine.blocked)
            assertEquals(if (before) 0 else 1, f.posts.size)
            assertEquals(!before, f.pending)
        }
    }

    @Test fun timeoutOrWrongReceiptReadsChosenOnlyOnceAndNeverRestarts() = runTest {
        for (case in listOf("disconnect", "wrong", "missing", "mismatch", "status", "type")) {
            val f = SelectionAutoFixture()
            val watch = f.watch(2)
            when (case) {
                "disconnect" -> f.afterWrite = { throw IOException() }
                "wrong" -> f.receipt = """{"flag":0}"""
                "missing" -> f.after = f.roster
                "mismatch" -> f.after = f.roster.dropLast(1) + "," + f.enrolled(2) + "]"
                "status" -> f.status = 500
                "type" -> f.contentType = "text/plain"
            }
            repeat(4) { f.tick(watch) }
            assertEquals(WatchBlock.UNKNOWN, watch.blocked)
            assertTrue(f.pending)
            assertEquals(WatchOutcome.UNCERTAIN, watch.rows.first().outcome)
            assertEquals(2, f.reads.count { "ChoosedDisplay" in it.first })
            f.roster = f.original
            val fresh = f.watch()
            f.tick(fresh)
            assertEquals(WatchBlock.PENDING, fresh.blocked)
            assertEquals(1, f.posts.size)
        }
    }

    @Test fun challengeExpiryAndThrottleAfterWriteDoNotTriggerFurtherReads() = runTest {
        for (status in listOf(200, 302, 401, 403, 429, 901)) {
            val f = SelectionAutoFixture()
            val engine = f.watch()
            f.receipt = "<html>验证码</html>"
            f.status = status
            repeat(3) { f.tick(engine) }
            assertEquals(1, f.posts.size)
            assertEquals(1, f.reads.count { "ChoosedDisplay" in it.first })
            assertTrue(f.pending && engine.blocked != null)
        }
    }

    @Test fun pauseAccountAndTimeGuardsCheckedAtTheActualWriteBoundary() = runTest {
        for (case in listOf("cancel", "account", "night", "late", "deadline")) {
            val f = SelectionAutoFixture()
            val engine = f.watch()
            f.beforeWrite = {
                when (case) {
                    "cancel" -> f.active = false
                    "account" -> f.cookies = "other"
                    "night" -> f.now = Instant.parse("2026-12-22T15:00:00Z")
                    "late" -> f.now = f.now.plusSeconds(40)
                    "deadline" -> f.elapsed += 1_800_000
                }
            }
            try { f.tick(engine) } catch (_: CancellationException) { }
            assertTrue(f.pending && f.posts.isEmpty() && engine.blocked != null)
        }
    }
}
