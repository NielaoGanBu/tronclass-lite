package top.nyqking.kb

import java.security.KeyPairGenerator
import java.util.concurrent.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DormApprovalTest {
    private val key = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
    private fun result(body: String, code: String = "", status: Int = 202, mime: String = "application/json"): DormProblem {
        val api = DormIssuer { path, _ ->
            if (path == "/v1/challenge") {
                UsstPortal.Response(200, null, """{"challenge":"${"ab".repeat(32)}"}""", contentType = "application/json")
            } else UsstPortal.Response(status, null, body, contentType = mime)
        }
        return assertThrows(DormAccessFailure::class.java) {
            DormPairing.acquire(key, api, null, code, System::currentTimeMillis, {}) { error("premature write") }
        }.problem
    }

    @Test fun onlyStrictBooleanPendingOnNoCodeEnrollmentCanStartPolling() {
        val pending = """{"pending":true}"""
        assertEquals(DormProblem.PENDING_APPROVAL, result(pending))
        for (invalid in listOf(
            "{}", "", """{"pending":1}""", """{"pending":"true"}""", """{"pending":false}""",
            """{"pending":true,"pending":false}""", """{"pending":true}{}""", "<html>pending</html>",
        )) assertEquals(DormProblem.ENROLL_FAILED, result(invalid))
        assertEquals(DormProblem.ENROLL_FAILED, result(pending, mime = "text/html"))
        assertEquals(DormProblem.ENROLL_FAILED, result(pending, code = "e".repeat(20)))
        assertEquals(DormProblem.PAIRING_REQUIRED, result(pending, status = 403))
        assertEquals(DormProblem.RATE_LIMITED, result(pending, status = 429))
    }

    @Test fun eachAttemptRequestsANewChallengeAndStopsImmediatelyOnApproval() = runTest {
        var count = 0
        val times = mutableListOf<Long>()
        var pending = 0
        val result = DormApproval.request("", { pending++ }) { code ->
            assertEquals("", code)
            times += currentTime
            count++
            if (count < 3) DormProblem.PENDING_APPROVAL else null
        }
        assertNull(result)
        assertEquals(listOf(0L, 12_000L, 24_000L), times)
        assertEquals(2, pending)
    }

    @Test fun eachPendingRequestGetsANewSignedChallengeAndNoDeviceCode() = runTest {
        var challenges = 0
        var enrolls = 0
        val api = DormIssuer { path, body ->
            if (path == "/v1/challenge") {
                challenges++
                val bytes = challenges.toString().padStart(64, '0')
                UsstPortal.Response(200, null, """{"challenge":"$bytes"}""", contentType = "application/json")
            } else {
                enrolls++
                assertTrue(body.contains(enrolls.toString().padStart(64, '0')))
                assertTrue(!body.contains("code"))
                if (enrolls < 4) UsstPortal.Response(202, null, """{"pending":true}""", contentType = "application/json")
                else UsstPortal.Response(403, null, "")
            }
        }
        val response = DormApproval.request("", {}) {
            assertThrows(DormAccessFailure::class.java) {
                DormPairing.acquire(key, api, null, "", System::currentTimeMillis, {}) { error("unsolicited certificate") }
            }.problem
        }
        assertEquals(DormProblem.PAIRING_REQUIRED, response)
        assertEquals(4, challenges)
        assertEquals(4, enrolls)
        assertEquals(36_000L, currentTime)
    }

    @Test fun timeoutUsesTwoMinutesAndDoesNotRepeatTheCodeOrContinueInBackground() = runTest {
        var requests = 0
        val result = DormApproval.request("", {}) { requests++; DormProblem.PENDING_APPROVAL }
        assertEquals(DormProblem.APPROVAL_TIMEOUT, result)
        assertEquals(120_000L, currentTime)
        assertEquals(10, requests)
        advanceTimeBy(120_000L)
        assertEquals(10, requests)
        assertEquals(DormProblem.ENROLL_FAILED, DormApproval.request("0".repeat(20), {}) {
            requests++
            DormProblem.PENDING_APPROVAL
        })
        assertEquals(11, requests)
    }

    @Test fun noRetryAfterRejectionRateLimitErrorOrCancellation() = runTest {
        for (problem in listOf(DormProblem.PAIRING_REQUIRED, DormProblem.RATE_LIMITED, DormProblem.ENROLL_TLS, DormProblem.SCHOOL_TLS)) {
            var count = 0
            assertEquals(problem, DormApproval.request("", {}) { count++; problem })
            assertEquals(1, count)
        }
        var calls = 0
        val job = async { DormApproval.request("", {}) { calls++; DormProblem.PENDING_APPROVAL } }
        runCurrent()
        assertEquals(1, calls)
        advanceTimeBy(11_999L)
        job.cancelAndJoin()
        advanceTimeBy(25_000L)
        assertTrue(job.isCancelled)
        assertEquals(1, calls)
        val thrown = runCatching { DormApproval.request("", {}) { throw CancellationException() } }
        assertTrue(thrown.exceptionOrNull() is CancellationException)
    }
}
