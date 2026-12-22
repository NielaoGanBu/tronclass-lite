package top.nyqking.wallet

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class BathControlTest {
    @Test fun passiveChecksCannotManufactureAStartOrStop() = bathTest {
        inspect()
        control.leave()
        hook = { throw IOException() }
        control.checkOrder()
        assertNull(state.use)
        assertNull(state.problem)
        control.checkOrder(manual = true)
        assertNotNull(state.problem)
        hook = {}
        for (rows in listOf("[]", "[${record("finished")}]", "[${record("cancelled")}]", "[${record("refund")}]")) {
            active = rows
            control.checkOrder()
            assertNull(state.use)
            assertNull(state.problem)
            assertTrue(data.isEmpty())
        }
        assertEquals(0, starts)
        assertEquals(0, ends)
    }

    @Test fun failedPassiveLookupWithARealMarkerPreservesBillingProtection() = bathTest {
        create = "{}"
        begin()
        hook = { throw IOException() }
        val next = restored()
        next.checkOrder()
        assertEquals(BathStage.START_UNKNOWN, next.state.value.use?.stage)
        assertNotNull(next.state.value.problem)
        assertTrue(data.isNotEmpty())
        assertEquals(1, starts)
        assertEquals(0, ends)
    }

    @Test fun scanningOnlyReadsAuthorisedProjectAndQuotesLiveBalance() = bathTest {
        val preview = inspect()
        assertEquals(deviceId, preview.device.id)
        assertEquals(BathTerms(6, "升", 300, 200, 625), preview.terms)
        assertEquals(listOf("get_staff_consumeing", "get_by_id", "get", "query_pay_method", "query_pending_order"), calls.toList())
        assertTrue(data.isEmpty())
        assertNull(access.savedBathId(login.owner))
        assertTrue(debug.all { it == "HTTP 200" })
        assertFalse(preview.toString().contains(deviceId))
    }

    @Test fun onlyConfirmedBalanceOrderAndExactBillSettleOnce() = bathTest {
        val preview = inspect()
        control.start(preview) { true }
        val use = checkNotNull(state.use)
        assertEquals(BathStage.ACTIVE, use.stage)
        assertNull(use.feeFen)
        assertTrue(use.walletPayment)
        assertTrue(data.isNotEmpty())
        control.start(preview) { true }
        assertEquals(1, starts)
        active = "[${record("consuming")}]"
        hook = { if (it == "remote_end_order") detail = record("finished", ""","pay_money":"1.27"""") }
        control.end(use) { true }
        control.end(use) { true }
        assertEquals(1, ends)
        assertEquals(BathStage.FINISHED, state.use?.stage)
        assertEquals(127L, state.use?.feeFen)
        assertTrue(data.isEmpty())
        assertFalse(state.unresolved)
        control.leave()
        assertEquals(BathStage.FINISHED, state.use?.stage)
        control.leave(dismissReceipt = true)
        assertNull(state.use)
        assertTrue(debug.none { it.contains(deviceId) })
    }

    @Test fun blankCreateStatusAndEndAcknowledgementDoNotProveSuccess() = bathTest {
        create = """{"order_id":"test-order"}"""
        detail = record("")
        begin()
        assertEquals(BathStage.START_UNKNOWN, state.use?.stage)
        assertFalse(state.use!!.canEnd)
        detail = record("waiting_start")
        control.checkOrder()
        assertEquals(BathStage.WAITING_START, state.use?.stage)
        detail = record("consuming")
        active = "[$detail]"
        control.checkOrder()
        control.end(state.use!!) { true }
        assertEquals(BathStage.END_UNKNOWN, state.use?.stage)
        assertEquals(1, ends)
        control.checkOrder()
        assertFalse(state.use!!.canEnd)
        control.checkOrder(manual = true)
        assertTrue(state.use!!.canEnd)
        assertEquals(1, ends)
        detail = record("finished")
        control.checkOrder()
        assertEquals(BathStage.SETTLING, state.use?.stage)
        assertTrue(data.isNotEmpty())
        detail = record("finished", ""","pay_money_fen":0""")
        control.checkOrder()
        assertEquals(0L, state.use?.feeFen)
        assertEquals(BathStage.FINISHED, state.use?.stage)
    }

    @Test fun inFlightDoubleClicksAndOtherControllerCannotRepeatMutation() = bathTest {
        val preview = inspect()
        val another = restored()
        val otherPreview = inspect(another)
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        hook = {
            if (it == "create_order") {
                entered.complete(Unit)
                resume.await()
            }
        }
        coroutineScope {
            val first = async { control.start(preview) { true } }
            withTimeout(3_000) { entered.await() }
            control.start(preview) { true }
            control.checkOrder()
            another.start(otherPreview) { true }
            assertEquals(BathStage.START_UNKNOWN, another.state.value.use?.stage)
            resume.complete(Unit)
            first.await()
        }
        assertEquals(1, starts)
        assertTrue(state.use!!.canEnd)
        active = "[$detail]"
        val endEntered = CompletableDeferred<Unit>()
        val endReturn = CompletableDeferred<Unit>()
        hook = { if (it == "remote_end_order") { endEntered.complete(Unit); endReturn.await() } }
        val use = state.use!!
        coroutineScope {
            val first = async { control.end(use) { true } }
            withTimeout(3_000) { endEntered.await() }
            control.end(use) { true }
            endReturn.complete(Unit)
            first.await()
        }
        assertEquals(1, ends)
    }

    @Test fun unknownCreatePersistsAcrossDisconnectAndNeverRetriesOnEmptyList() = bathTest {
        hook = { if (it == "create_order") throw IOException("synthetic transport failure") }
        begin()
        assertEquals(1, starts)
        assertEquals(BathStage.START_UNKNOWN, state.use?.stage)
        assertEquals(BathProblem.NETWORK, state.problem)
        access.disconnect()
        saved = session
        val new = restored()
        new.checkOrder()
        new.inspect(ref)
        assertNull(new.state.value.preview)
        assertEquals(BathStage.START_UNKNOWN, new.state.value.use?.stage)
        assertEquals(1, starts)
        active = """{"rows":[$detail]}"""
        new.checkOrder(manual = true)
        assertTrue(new.state.value.use!!.canEnd)
        assertEquals(1, starts)
        assertEquals(0, ends)
    }

    @Test fun timeoutDuringEndNeverMeansFinishedOrTriggersAutomaticRepeat() = bathTest {
        val client = restored(500)
        client.start(inspect(client)) { true }
        active = "[$detail]"
        hook = { if (it == "remote_end_order") delay(2_000) }
        val use = checkNotNull(client.state.value.use)
        client.end(use) { true }
        assertEquals(BathStage.END_UNKNOWN, client.state.value.use?.stage)
        assertFalse(client.state.value.busy)
        val recovered = restored()
        recovered.checkOrder()
        assertEquals(BathStage.END_UNKNOWN, recovered.state.value.use?.stage)
        active = "[]"
        detail = record("finished", ""","pay_money_fen":219""")
        recovered.checkOrder()
        assertEquals(BathStage.FINISHED, recovered.state.value.use?.stage)
        assertEquals(219L, recovered.state.value.use?.feeFen)
        assertEquals(1, ends)
        assertEquals(1, starts)
    }

    @Test fun cancellationDuringCreateKeepsDurablePendingMarker() = bathTest {
        val preview = inspect()
        val entered = CompletableDeferred<Unit>()
        hook = { if (it == "create_order") { entered.complete(Unit); delay(5_000) } }
        coroutineScope {
            val job = launch { control.start(preview) { true } }
            withTimeout(3_000) { entered.await() }
            job.cancelAndJoin()
        }
        control.leave()
        control.checkOrder()
        assertEquals(BathStage.START_UNKNOWN, state.use?.stage)
        assertFalse(state.busy)
        assertTrue(data.isNotEmpty())
        assertEquals(1, starts)
    }

    @Test fun previouslyActiveOrderMustBeReconciledBeforeAnyScanOrCreate() = bathTest {
        active = "[$detail]"
        control.inspect(ref)
        assertEquals(BathStage.ACTIVE, state.use?.stage)
        assertNull(state.preview)
        assertFalse(calls.contains("get_by_id"))
        assertEquals(0, starts)
        assertEquals(0, ends)
        val use = state.use!!
        active = "[]"
        control.end(use) { true }
        assertEquals(0, ends)
        assertTrue(state.unresolved)
        assertEquals(BathProblem.UNCONFIRMED, state.problem)
    }

    @Test fun newActiveOrderJustBeforeCreationStopsRequest() = bathTest {
        hook = { if (it == "collect_gprs_device_status") active = "[$detail]" }
        begin()
        assertEquals(BathStage.ACTIVE, state.use?.stage)
        assertEquals(0, starts)
        assertEquals(0, ends)
    }

    @Test fun untrustedOrConflictingBillsCannotCloseOrStopAnOrder() = bathTest {
        begin()
        val valid = record("finished", ""","pay_money_fen":220""")
        for (bad in listOf(
            valid.replace("test-order", "another"), valid.replace(deviceId, "other"),
            valid.replace("bath", "laundry"), valid.replace(""""net_type":1""", """"net_type":4"""),
            valid.replace(""""order_id":"test-order",""", ""), valid.replace(""""consume_type":"bath",""", ""),
            record("finished", ""","project_id":"other","pay_money_fen":10"""),
            record("finished", ""","staff_id":"another","pay_money_fen":10"""),
            record("finished", ""","bill_id":"another","pay_money_fen":10"""),
            record("finished", ""","order_status":"consuming","pay_money_fen":10"""),
            record("finished", ""","pay_channel_name":"card","pay_money_fen":10"""),
        )) {
            detail = bad
            control.checkOrder()
            assertTrue(state.unresolved)
            assertFalse(state.use!!.terminal)
            control.end(state.use!!) { true }
            assertEquals(0, ends)
            assertTrue(data.isNotEmpty())
        }
    }

    @Test fun missingOrInvalidFeeDoesNotBecomeZero() = bathTest {
        begin()
        for (fields in listOf("", ""","amount_fen":999""", ""","pay_money":"-1"""",
            ""","pay_money":"0.00001"""", ""","pay_money_fen":1.1""", ""","pay_money_fen":null""",
            ""","pay_money":1,"pay_money_fen":55""")) {
            detail = record("finished", fields)
            control.checkOrder()
            assertEquals(BathStage.SETTLING, state.use?.stage)
            assertNull(state.use?.feeFen)
            assertTrue(state.unresolved)
        }
    }

    @Test fun pendingPaymentIsNotSettlementOrPermissionToStartAnother() = bathTest {
        detail = record("waiting_pay", ""","pay_money":"1.50"""")
        begin()
        control.inspect(ref)
        assertEquals(BathStage.NEED_PAY, state.use?.stage)
        assertFalse(state.use!!.canEnd)
        assertNull(state.preview)
        assertTrue(state.unresolved)
        assertEquals(1, starts)
        detail = record("cancled")
        control.checkOrder()
        assertEquals(BathStage.CANCELLED, state.use?.stage)
        assertNull(state.use?.feeFen)
        assertTrue(data.isEmpty())
    }
}
