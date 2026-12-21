package top.nyqking.wallet

import org.junit.Assert.*
import org.junit.Test

class BathReceiptTest {
    private suspend fun BathFixture.missingId() {
        create = "{}"
        begin()
        now += 90_000
        detail = record("finished", ""","pay_money_fen":42,"create_at":"1970-01-01 08:00:11"""")
        history = "[$detail]"
    }

    @Test fun unknownCreateCanOnlyBeReconciledFromOneMatchingBillAndUserReview() = bathTest {
        missingId()
        val client = restored()
        client.checkOrder()
        assertFalse("list_record_by_staffid" in calls)
        client.checkOrder(manual = true)
        val related = checkNotNull(client.state.value.use)
        assertEquals(BathStage.REVIEW_RECEIPT, related.stage)
        assertFalse(related.terminal)
        assertEquals(42L, related.feeFen)
        assertEquals("1970-01-01 08:00:11", related.createdAt)
        assertTrue(data.isNotEmpty())
        client.inspect(ref)
        assertNull(client.state.value.preview)
        client.confirmReceipt(related)
        assertEquals(BathStage.FINISHED, client.state.value.use?.stage)
        assertEquals(42L, client.state.value.use?.feeFen)
        assertTrue(data.isEmpty())
        assertEquals(1, starts)
        assertEquals(0, ends)
    }

    @Test fun historyAloneNeverUnlocksOrSettlesAnUnknownOrder() = bathTest {
        missingId()
        val good = detail
        for (bad in listOf("[]", "[$good,$good]", "[${good.replace(deviceId, "other1")}]",
            "[${good.replace("08:00:11", "08:01:11")}]", "[${good.replace("08:00:11", "08:00:08")}]",
            "[${good.replace("balance", "alipay_withhold")}]", "[${good.replace(":42,", ":99,")}]",
            "[${good.replace("finished", "created")}]")) {
            history = bad
            control.checkOrder(manual = true)
            assertEquals(BathStage.START_UNKNOWN, state.use?.stage)
            assertTrue(data.isNotEmpty())
        }
        history = "[$good]"
        detail = good.replace("test-order", "another")
        control.checkOrder(manual = true)
        assertEquals(BathStage.START_UNKNOWN, state.use?.stage)
        assertTrue(data.isNotEmpty())
    }

    @Test fun newOpenOrderBetweenShowingCandidateAndUserVerificationKeepsLock() = bathTest {
        missingId()
        control.checkOrder(manual = true)
        val use = checkNotNull(state.use)
        assertEquals(BathStage.REVIEW_RECEIPT, use.stage)
        active = "[${record("consuming")}]"
        control.confirmReceipt(use)
        assertTrue(data.isNotEmpty())
        assertTrue(state.unresolved)
        assertEquals(1, starts)
        assertEquals(0, ends)
    }
}
