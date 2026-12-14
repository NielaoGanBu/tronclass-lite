package top.nyqking.tronclasslite.ui

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.MotionDurationScale
import java.time.Instant
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedesignTest {
    @Test
    fun dialPadUsesPhoneOrderAndPreservesLeadingZeroes() {
        assertEquals(
            listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "清空", "0", "退格"),
            RollcallKey.entries.map { it.label },
        )
        val keys = listOf(RollcallKey.Zero, RollcallKey.Zero, RollcallKey.Three, RollcallKey.Seven)
        assertEquals("0037", keys.fold("") { code, key -> key.edit(code) })
    }

    @Test
    fun backspaceRemovesOneDigitAndClearResetsEvenAfterRepeatedTaps() {
        assertEquals("012", RollcallKey.Backspace.edit("0123"))
        assertEquals("", RollcallKey.Backspace.edit("0"))
        assertEquals("", RollcallKey.Clear.edit("0123"))
        for (key in listOf(RollcallKey.Backspace, RollcallKey.Clear)) {
            assertFalse(key.canEdit(""))
            assertEquals("", key.edit(""))
        }
    }

    @Test
    fun dialPadStopsAtEightDigitsAndAllowsCorrections() {
        val full = RollcallKey.Eight.edit("0123456")
        assertEquals("01234568", full)
        assertFalse(RollcallKey.Nine.canEdit(full))
        assertEquals(full, RollcallKey.Nine.edit(full))
        assertEquals("01234569", RollcallKey.Nine.edit(RollcallKey.Backspace.edit(full)))
        assertEquals("", RollcallKey.Clear.edit(full))
    }

    @Test
    fun deadlineBoundariesIncludeTheLastMillisecond() {
        val now = Instant.parse("2026-12-14T00:00:00Z").toEpochMilli()
        fun group(delta: Long) = deadlineGroup(Instant.ofEpochMilli(now + delta).toString(), now)
        assertEquals(DeadlineGroup.Overdue, group(-1))
        assertEquals(DeadlineGroup.Urgent, group(0))
        assertEquals(DeadlineGroup.Urgent, group(86_400_000))
        assertEquals(DeadlineGroup.Week, group(86_400_001))
        assertEquals(DeadlineGroup.Week, group(WeekMillis))
        assertEquals(DeadlineGroup.Later, group(WeekMillis + 1))
        assertEquals(DeadlineGroup.None, deadlineGroup(null, now))
        assertEquals(DeadlineGroup.None, deadlineGroup("unknown", now))
    }

    @Test
    fun coverGroupsOnlyInsertInvisibleBreakGuards() {
        val title = "计算机原理（双语） A（2）"
        val display = title.keepCoverGroups()
        assertTrue(display.contains("双\u2060语"))
        assertTrue(display.contains("A\u2060（"))
        assertEquals(title, display.replace("\u2060", ""))
    }

    @Test
    fun courseLayoutSwapsWhileInvisibleAndStaggersRows() = runBlocking {
        val clock = BroadcastFrameClock()
        val motion = CourseLayoutMotion(false)
        val job = launch(clock, start = CoroutineStart.UNDISPATCHED) { motion.select(true) }
        suspend fun frame(ms: Long) {
            clock.sendFrame(ms * 1_000_000)
            yield()
        }
        frame(0)
        frame(119)
        assertFalse(motion.grid)
        assertTrue(motion.exitFraction > .9f)
        frame(120)
        assertTrue(motion.grid)
        assertEquals(0f, motion.entryFraction(0))
        frame(121)
        frame(131)
        assertTrue(motion.entryFraction(0) > 0f)
        assertEquals(0f, motion.entryFraction(1))
        frame(151)
        assertEquals(0f, motion.entryFraction(4))
        frame(326)
        assertEquals(1f, motion.entryFraction(0))
        frame(366)
        assertEquals(1f, motion.entryFraction(100))
        assertTrue(job.isCompleted)
    }

    @Test
    fun reversingAnExitKeepsTheOriginalLayoutAndOpacity() = runBlocking {
        val clock = BroadcastFrameClock()
        val motion = CourseLayoutMotion(true)
        val first = launch(clock, start = CoroutineStart.UNDISPATCHED) { motion.select(false) }
        clock.sendFrame(0)
        yield()
        clock.sendFrame(60_000_000)
        yield()
        first.cancelAndJoin()
        val partial = motion.exitFraction
        assertTrue(partial > 0f && partial < 1f)
        val reverse = launch(clock, start = CoroutineStart.UNDISPATCHED) { motion.select(true) }
        assertEquals(partial, motion.exitFraction)
        clock.sendFrame(61_000_000)
        yield()
        clock.sendFrame(181_000_000)
        yield()
        assertTrue(reverse.isCompleted)
        assertTrue(motion.grid)
        assertEquals(0f, motion.exitFraction)
        assertEquals(1f, motion.entryFraction(0))
    }

    @Test
    fun switchingDuringEntryNeverFlashesTheUnfinishedRows() = runBlocking {
        val clock = BroadcastFrameClock()
        val motion = CourseLayoutMotion(false)
        suspend fun frame(ms: Long) {
            clock.sendFrame(ms * 1_000_000)
            yield()
        }
        val first = launch(clock, start = CoroutineStart.UNDISPATCHED) { motion.select(true) }
        frame(0)
        frame(120)
        frame(121)
        frame(141)
        first.cancelAndJoin()
        assertTrue(motion.grid)
        assertEquals(0f, motion.entryFraction(4))
        val partial = motion.entryFraction(0)
        val next = launch(clock, start = CoroutineStart.UNDISPATCHED) { motion.select(false) }
        frame(142)
        frame(202)
        assertTrue(motion.grid)
        assertEquals(partial, motion.entryFraction(0))
        assertEquals(0f, motion.entryFraction(4))
        frame(262)
        assertFalse(motion.grid)
        assertEquals(0f, motion.entryFraction(0))
        frame(263)
        frame(508)
        assertTrue(next.isCompleted)
        assertEquals(1f, motion.entryFraction(4))
    }

    @Test
    fun disabledAnimationsSkipExitAndStagger() = runBlocking {
        val clock = BroadcastFrameClock()
        val disabled = object : MotionDurationScale { override val scaleFactor = 0f }
        val motion = CourseLayoutMotion(false)
        val job = launch(clock + disabled, start = CoroutineStart.UNDISPATCHED) { motion.select(true) }
        repeat(2) {
            clock.sendFrame(it * 16_000_000L)
            yield()
        }
        assertTrue(job.isCompleted)
        assertTrue(motion.grid)
        assertEquals(1f, motion.entryFraction(4))
    }
}
