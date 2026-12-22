package top.nyqking.kb

import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectionWatchTest {
    private val id = WatchIdentity(SelectionScope("1".repeat(64)), SelectionRound.Grade.G2024, 1, "2026", "12", "N253512")
    private fun target(code: String, day: Int) = WatchTarget("01", "C$code", "T$code", TeachingClass(
        "测试课程$code", code, "一班", credits = 200, meetings = listOf(Meeting(CourseSlot(day, 1, 2), setOf(3, 5))),
    ))
    private val a = target("A", 1)
    private val b = target("B", 2)

    private inner class Fake : WatchGateway, WatchLedger {
        var time = Instant.parse("2026-12-22T05:30:00Z")
        var elapsed = 0L
        var valid = true
        val chosen = mutableListOf<WatchTarget>()
        val reads = mutableListOf<WatchTarget>()
        val writes = mutableListOf<WatchTarget>()
        val claims = mutableSetOf<WatchTarget>()
        var audits = 0
        var result = AddResult.ACCEPTED
        var beforeRead: suspend () -> Unit = {}
        var adapt: (WatchCheck) -> WatchCheck = { it }
        var beforeSend: () -> Unit = {}
        var afterSend: suspend () -> Unit = {}
        var afterRead: (WatchRoster) -> WatchRoster = { it }
        var accepted = true
        private fun roster() = WatchRoster(id, time, true, chosen.toList())
        override suspend fun inspect(target: WatchTarget): WatchCheck {
            reads.add(target)
            beforeRead()
            return adapt(WatchCheck(roster(), target, SeatCount(40, 39), "1", eligible = true, automationAllowed = true))
        }
        override suspend fun claim(owner: WatchIdentity, target: WatchTarget) = claims.add(target)
        override suspend fun addOnce(target: WatchTarget, guard: () -> Unit): AddResult {
            check(target in claims)
            beforeSend()
            guard()
            writes.add(target)
            if (accepted) chosen.add(target)
            afterSend()
            return result
        }
        override suspend fun chosen(): WatchRoster {
            audits++
            return afterRead(roster())
        }
        fun engine(vararg items: WatchTarget = arrayOf(a)) =
            SelectionWatch(WatchGrant(id, items.toList(), 60), this, this, { time }, { elapsed })
        suspend fun step(engine: SelectionWatch, ms: Long = 60_000) {
            elapsed += ms
            time = time.plusMillis(ms)
            engine.advance { valid }
        }
    }

    @Test fun onlyExplicitCompleteDistinctClassesAndSupportedTermCanBeGranted() {
        fun refuses(items: List<WatchTarget>, seconds: Int = 60, identity: WatchIdentity = id) {
            assertThrows(IllegalArgumentException::class.java) { WatchGrant(identity, items, seconds) }
        }
        refuses(emptyList())
        refuses(listOf(a, a.copy(jxbId = "other")))
        refuses(listOf(a, b.copy(jxbId = a.jxbId)))
        refuses(listOf(a, target("overlap", 1)))
        refuses(listOf(a.copy(course = a.course.copy(credits = null))))
        refuses(listOf(a.copy(course = a.course.copy(meetings = emptyList()))))
        refuses(listOf(a, b.copy(course = b.course.copy(credits = 3401))))
        refuses(listOf(a), seconds = 59)
        refuses(listOf(a), identity = id.copy(round = 2))
        refuses(listOf(a), identity = id.copy(xkxqm = "3"))
        refuses(listOf(a), identity = id.copy(scope = id.scope.copy(term = "2027-2028-1")))
        assertThrows(IllegalArgumentException::class.java) { a.copy(category = "99") }
        assertThrows(IllegalArgumentException::class.java) { a.copy(jxbId = "") }
        val targets = mutableListOf(a)
        val grant = WatchGrant(id, targets, 300)
        targets.add(b)
        assertEquals(listOf(a), grant.targets)
    }

    @Test fun countsNeverGuessAvailability() {
        listOf(null, "", " 1", "-1", "+1", "3.0", "1e2", "９", "2147483648").forEach {
            assertNull(SeatCount.fromDetail("40", it))
            assertNull(SeatCount.fromDetail(it, "0"))
        }
        assertNull(SeatCount.fromDetail("0", "0"))
        assertNull(SeatCount.fromDetail("12", "15"))
        assertEquals(0, SeatCount.fromDetail("12", "12")!!.remaining)
        assertEquals(2, SeatCount.fromDetail("12", "10")!!.remaining)
    }

    @Test fun fullIsReadOnlyAndEachIntervalChecksExactlyOneTarget() = runTest {
        val f = Fake()
        val engine = f.engine(a, b)
        f.adapt = { it.copy(seats = SeatCount(40, 40)) }
        f.step(engine, 0)
        repeat(100) { f.step(engine, 0) }
        f.step(engine, 59_999)
        assertEquals(listOf(a), f.reads)
        f.step(engine, 1)
        f.step(engine)
        assertEquals(listOf(a, b, a), f.reads)
        assertTrue(f.claims.isEmpty() && f.writes.isEmpty() && f.audits == 0)
        f.adapt = { it }
        repeat(10) { f.step(engine) }
        assertEquals(listOf(b, a), f.writes)
        assertEquals(2, f.audits)
        assertTrue(engine.complete)
        assertTrue(engine.rows.all { it.outcome == WatchOutcome.ADDED })
    }

    @Test fun incompleteScopeStaleDataOrMissingPermissionsStopBeforeClaim() = runTest {
        val changes = listOf<(WatchCheck) -> WatchCheck>(
            { it.copy(iskxk = "0") }, { it.copy(eligible = false) }, { it.copy(automationAllowed = false) },
            { it.copy(target = a.copy(jxbId = "new")) }, { it.copy(seats = null) },
            { it.copy(target = a.copy(course = a.course.copy(teacher = "变更"))) },
            { it.copy(roster = it.roster.copy(complete = false)) },
            { it.copy(roster = it.roster.copy(asOf = it.roster.asOf.minusSeconds(16))) },
            { it.copy(roster = it.roster.copy(chosen = listOf(b.copy(course = b.course.copy(credits = null))))) },
            { it.copy(roster = it.roster.copy(chosen = listOf(b, b))) },
        ) + listOf(id.copy(scope = SelectionScope("a".repeat(64))), id.copy(xkxnm = "2025"),
            id.copy(grade = SelectionRound.Grade.G2023), id.copy(module = "OTHER"), id.copy(round = 2),
            id.copy(xkxqm = "3")).map { changed -> { c: WatchCheck -> c.copy(roster = c.roster.copy(identity = changed)) } }
        changes.forEach { change ->
            val f = Fake()
            val engine = f.engine()
            f.adapt = change
            repeat(2) { f.step(engine) }
            assertTrue(engine.blocked != null)
            assertEquals(1, f.reads.size)
            assertTrue(f.claims.isEmpty() && f.writes.isEmpty())
        }
    }

    @Test fun chosenSameCourseConflictAndCreditLimitNeverCauseReplacement() = runTest {
        listOf(a to WatchOutcome.ALREADY, a.copy(jxbId = "other") to WatchOutcome.OTHER_CLASS,
            target("conflict", 1) to WatchOutcome.CONFLICT,
            b.copy(course = b.course.copy(credits = 3401)) to WatchOutcome.CREDITS).forEach { (existing, expected) ->
            val f = Fake()
            f.chosen.add(existing)
            val engine = f.engine()
            f.step(engine)
            assertEquals(expected, engine.rows.single().outcome)
            assertTrue(f.claims.isEmpty() && f.writes.isEmpty())
            assertEquals(listOf(existing), f.chosen)
        }
    }

    @Test fun previousSuccessMissingFromNextSnapshotBlocksNextTarget() = runTest {
        val f = Fake()
        val engine = f.engine(a, b)
        f.step(engine)
        f.chosen.clear()
        f.step(engine)
        assertEquals(WatchBlock.DATA, engine.blocked)
        assertEquals(listOf(a), f.writes)
    }

    @Test fun windowNightDeadlineAndLateSubmissionAreGuarded() = runTest {
        for (time in listOf("2026-12-22T04:29:59Z", "2026-12-22T15:00:00Z", "2026-12-25T08:00:00Z")) {
            val f = Fake()
            f.time = Instant.parse(time)
            val engine = f.engine()
            f.step(engine, 0)
            assertEquals(WatchBlock.WINDOW, engine.blocked)
            assertTrue(f.reads.isEmpty())
        }
        val f = Fake()
        val engine = f.engine()
        f.step(engine, WatchGrant.LIMIT_MS)
        assertEquals(WatchBlock.WINDOW, engine.blocked)
        assertTrue(f.reads.isEmpty())
        val late = Fake()
        late.beforeSend = { late.time = Instant.parse("2026-12-22T15:00:00Z") }
        late.step(late.engine())
        assertTrue(late.writes.isEmpty())
    }

    @Test fun unknownOrLostResponseReconcilesOnlyOnceThenFreezesWholeGrant() = runTest {
        for (picked in listOf(false, true)) {
            val f = Fake()
            val engine = f.engine(a, b)
            f.accepted = picked
            f.afterSend = { throw IOException() }
            repeat(10) { f.step(engine) }
            assertEquals(listOf(a), f.reads)
            assertEquals(listOf(a), f.writes)
            assertEquals(1, f.audits)
            assertEquals(if (picked) WatchBlock.VERIFIED else WatchBlock.UNKNOWN, engine.blocked)
            assertEquals(if (picked) WatchOutcome.ADDED else WatchOutcome.UNCERTAIN, engine.rows[0].outcome)
            assertFalse(engine.complete)
        }
    }

    @Test fun sendTimeoutRetainsTimeForJustOneReadOnlyReconciliation() = runTest {
        val f = Fake()
        val engine = f.engine(a, b)
        f.afterSend = { delay(60_000) }
        repeat(3) { f.step(engine) }
        assertEquals(WatchBlock.VERIFIED, engine.blocked)
        assertEquals(1, f.audits)
        assertEquals(listOf(a), f.writes)
        assertEquals(WatchOutcome.WAITING, engine.rows.last().outcome)
    }

    @Test fun positiveResponseStillRequiresCurrentCompleteChosenSnapshot() = runTest {
        listOf<(WatchRoster) -> WatchRoster>(
            { it.copy(chosen = emptyList()) }, { it.copy(identity = id.copy(round = 2)) },
            { it.copy(complete = false) }, { it.copy(asOf = it.asOf.minusSeconds(1)) },
        ).forEach { corrupt ->
            val f = Fake()
            f.afterRead = corrupt
            val engine = f.engine()
            repeat(3) { f.step(engine) }
            assertEquals(WatchOutcome.UNCERTAIN, engine.rows.single().outcome)
            assertEquals(1, f.writes.size)
            assertEquals(1, f.audits)
        }
    }

    @Test fun limitsExpiryChallengesAndDenialsNeverTriggerAnotherRequest() = runTest {
        for (block in listOf(WatchBlock.SESSION, WatchBlock.LIMIT, WatchBlock.CHALLENGE, WatchBlock.PERMISSION)) {
            for (duringSend in listOf(false, true)) {
                val f = Fake()
                if (duringSend) f.afterSend = { throw WatchFailure(block) }
                else f.beforeRead = { throw WatchFailure(block) }
                val engine = f.engine(a, b)
                repeat(3) { f.step(engine) }
                assertEquals(block, engine.blocked)
                assertEquals(1, f.reads.size)
                assertEquals(if (duringSend) 1 else 0, f.writes.size)
                assertEquals(0, f.audits)
            }
        }
    }

    @Test fun rejectedOrUnresolvedAttemptCannotBeSentAgainWithNewGrant() = runTest {
        for (result in listOf(AddResult.REJECTED, AddResult.UNKNOWN)) {
            val f = Fake()
            f.result = result
            f.accepted = false
            f.step(f.engine())
            val next = f.engine()
            f.step(next)
            assertEquals(WatchBlock.DUPLICATE, next.blocked)
            assertEquals(1, f.writes.size)
            assertEquals(if (result == AddResult.REJECTED) 0 else 1, f.audits)
        }
    }

    @Test fun simultaneousTickAndRevocationInFlightCannotStartASecondCheckOrWrite() = runTest {
        val f = Fake()
        val engine = f.engine()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        f.beforeRead = { entered.complete(Unit); release.await() }
        val first = async { f.step(engine) }
        entered.await()
        f.step(engine)
        f.valid = false
        release.complete(Unit)
        try { first.await(); error("expected cancellation") } catch (_: CancellationException) { }
        assertEquals(1, f.reads.size)
        assertTrue(f.claims.isEmpty() && f.writes.isEmpty())
    }

    @Test fun revocationAtSendBoundaryPreventsWriteAndRevocationAfterSendPreventsFurtherReads() = runTest {
        for (before in listOf(false, true)) {
            val f = Fake()
            val engine = f.engine(a, b)
            if (before) f.beforeSend = { f.valid = false } else f.afterSend = { f.valid = false }
            try { f.step(engine); error("expected cancellation") } catch (_: CancellationException) { }
            f.valid = true
            f.step(engine)
            assertEquals(WatchBlock.UNKNOWN, engine.blocked)
            assertEquals(if (before) 0 else 1, f.writes.size)
            assertEquals(0, f.audits)
        }
    }
}
