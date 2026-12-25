package top.nyqking.tronclasslite.data

import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SchoolRenewalTest {
    @Test fun requestsThatFailTogetherRenewOnce() = runTest {
        val renewal = SchoolRenewal()
        var calls = 0
        val mark = renewal.mark
        val results = List(4) { async { renewal.renew(mark, 1) { calls++; delay(50); true } } }.awaitAll()
        assertEquals(List(4) { true }, results)
        assertEquals(1, calls)
        assertTrue(renewal.renew(renewal.mark, 1) { calls++; true })
        assertEquals("会话再次过期时可以再续", 2, calls)
    }

    @Test fun passwordRequestStopsRetriesUntilTheNextLogin() = runTest {
        val renewal = SchoolRenewal()
        var calls = 0
        repeat(3) { assertFalse(renewal.renew(renewal.mark, 1) { calls++; false }) }
        assertEquals(1, calls)
        assertTrue(renewal.renew(renewal.mark, 2) { calls++; true })
        assertFalse(renewal.renew(renewal.mark, 3) { throw SessionExpiredException() })
    }

    @Test fun networkFailureIsNotSignOutAndBacksOff() = runTest {
        var clock = 0L
        val renewal = SchoolRenewal { clock }
        var calls = 0
        suspend fun attempt(ok: Boolean) = runCatching {
            renewal.renew(renewal.mark, 1) { calls++; if (ok) true else throw SocketTimeoutException() }
        }
        assertTrue(attempt(false).exceptionOrNull() is IOException)
        assertTrue(attempt(true).exceptionOrNull() is ApiException)
        assertEquals(1, calls)
        clock = 10_000
        assertTrue(attempt(true).getOrThrow())
    }
}
