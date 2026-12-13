package top.nyqking.tronclasslite.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

@OptIn(ExperimentalCoroutinesApi::class)
class SessionEpochTest {
    @Test
    fun lateWriteAfterLogoutOrSiteChangeCannotRestoreClearedState() = runTest {
        val guard = SessionEpoch()
        val values = mutableListOf<Int>()
        val gate = CompletableDeferred<Unit>()
        val old = launch {
            val ticket = guard.capture()
            guard.write(ticket) { values += 1 }
            gate.await()
            guard.write(ticket) { values += 2 }
        }
        runCurrent()
        guard.advance { values.clear() }
        guard.write(guard.capture()) { values += 3 }
        gate.complete(Unit)
        runCurrent()
        assertTrue(old.isCancelled)
        assertEquals(listOf(3), values)
    }

    @Test
    fun cancelledNonCooperativeIoDoesNotWriteEvenInSameSession() = runTest {
        val guard = SessionEpoch()
        var writes = 0
        lateinit var finish: Continuation<Unit>
        val request = launch {
            val ticket = guard.capture()
            suspendCoroutine { finish = it }
            guard.write(ticket) { writes++ }
        }
        runCurrent()
        request.cancel()
        finish.resume(Unit)
        runCurrent()
        assertTrue(request.isCancelled)
        assertEquals(0, writes)
    }

    @Test
    fun returningToSameSiteDoesNotRevalidateOldTicket() = runTest {
        val guard = SessionEpoch()
        val ticket = guard.capture()
        guard.advance()
        guard.advance()
        val failure = runCatching { guard.write(ticket) { error("unexpected write") } }.exceptionOrNull()
        assertTrue(failure is CancellationException)
    }
}
