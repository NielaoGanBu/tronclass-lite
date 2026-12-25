package top.nyqking.wallet

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** "Check your network" is reserved for a real transport failure. */
class BathFaultTest {
    private fun refuse(name: String, message: String = "设备繁忙,请稍后重试") = { call: String ->
        if (call == name) """{"result":false,"err_msg":"refused","msg":"$message"}""" else null
    }

    @Test fun eachLookupReportsTheServiceAnswerAndItsOwnStage() = bathTest {
        for ((call, code) in listOf("get_staff_consumeing" to "ORDERS", "get_by_id" to "DEVICE", "get" to "RULE",
            "query_pay_method" to "PAY", "query_pending_order" to "PENDING")) {
            raw = refuse(call)
            control.inspect(ref)
            assertEquals(BathProblem.REJECTED, state.problem)
            assertEquals("$code-REFUSED", state.fault?.code)
            assertTrue(state.fault!!.reply.contains("设备繁忙"))
        }
        assertEquals(0, starts)
        raw = null
        inspect()
        assertNull(state.fault)
    }

    @Test fun transportFailuresAreToldApart() = bathTest {
        for ((error, expected) in listOf(
            IOException("reset") to (BathProblem.NETWORK to "DEVICE-CONNECT"),
            UnknownHostException("host") to (BathProblem.NETWORK to "DEVICE-DNS"),
            SocketTimeoutException("slow") to (BathProblem.TIMEOUT to "DEVICE-TIMEOUT"),
        )) {
            hook = { if (it == "get_by_id") throw error }
            control.inspect(ref)
            assertEquals(expected, state.problem to state.fault?.code)
            assertEquals("", state.fault?.reply)
        }
    }

    @Test fun anUnknownDeviceIsNotANetworkFault() = bathTest {
        device = "null"
        control.inspect(ref)
        assertEquals(BathProblem.DEVICE, state.problem)
    }

    @Test fun anExpiredLoginIsNotANetworkFault() = bathTest {
        raw = { if (it == "get_by_id") """{"result":false,"err_msg":"login_timeout","msg":""}""" else null }
        control.inspect(ref)
        assertEquals(BathProblem.IDENTITY, state.problem)
        assertEquals(WalletLogin.SignedOut, access.login.value)
    }

    @Test fun repliesNeverExposeLongNumbers() = bathTest {
        raw = refuse("get", "用户13800000000的设备 0000042 未配置")
        control.inspect(ref)
        assertFalse(Regex("[0-9]{6}").containsMatchIn(state.fault!!.reply))
    }

    @Test fun aRefusedStartDoesNotBlockTheNextShower() = bathTest {
        raw = refuse("create_order")
        begin()
        assertEquals(1, starts)
        assertEquals(BathProblem.REJECTED, state.problem)
        assertEquals("START-REFUSED", state.fault?.code)
        assertNull(state.use)
        assertTrue(data.isEmpty())
        raw = null
        begin()
        assertEquals(BathStage.ACTIVE, state.use?.stage)
        assertEquals(2, starts)
    }

    @Test fun aRefusedStartKeepsItsMarkerWhileAnOrderIsRunningOrUnverified() = bathTest {
        val preview = inspect()
        raw = refuse("create_order")
        hook = { if (it == "create_order") active = "[$detail]" }
        control.start(preview) { true }
        assertTrue(state.unresolved)
        assertTrue(data.isNotEmpty())
        assertEquals(1, starts)
    }

    @Test fun aRefusedStartKeepsItsMarkerWhenTheOrderListIsUnreachable() = bathTest {
        val preview = inspect()
        var sent = false
        raw = refuse("create_order")
        hook = {
            if (it == "create_order") sent = true
            if (sent && it == "get_staff_consumeing") throw IOException("lost")
        }
        control.start(preview) { true }
        assertTrue(state.unresolved)
        assertTrue(data.isNotEmpty())
    }

    @Test fun serverErrorAfterStartIsStillAnUnknownResult() = bathTest {
        raw = { if (it == "create_order") "not json" else null }
        begin()
        assertEquals(BathStage.START_UNKNOWN, state.use?.stage)
        assertTrue(data.isNotEmpty())
    }

    @Test fun aRefusedStopCanBeRepeatedByThePerson() = bathTest {
        begin()
        active = "[$detail]"
        raw = refuse("remote_end_order")
        control.end(state.use!!) { true }
        assertEquals(1, ends)
        assertEquals("STOP-REFUSED", state.fault?.code)
        assertTrue(state.use!!.canEnd)
        raw = null
        hook = { if (it == "remote_end_order") detail = record("finished", ""","pay_money_fen":88""") }
        control.end(state.use!!) { true }
        assertEquals(2, ends)
        assertEquals(BathStage.FINISHED, state.use?.stage)
    }

    @Test fun aBareAcknowledgementAllowsOneRefreshButIsNotAvailability() = bathTest {
        online = "{}"
        begin()
        assertEquals(BathProblem.INCOMPLETE_STATUS, state.problem)
        assertEquals(0, starts)
        refreshed = device
        begin()
        assertEquals(1, starts)
        assertEquals(BathStage.ACTIVE, state.use?.stage)
    }
}
