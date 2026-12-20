package top.nyqking.wallet

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WalletBeta6Test {
    private val owner = WalletId("account", "project", "wallet", "merchant")
    private val offer = RechargeQuotaItem("q20", 2_000, 100)

    private class Service : WalletService {
        var paid = false
        var balance = 500L
        var createError: Throwable? = null
        val created = mutableListOf<Purchase>()
        override suspend fun balance(owner: WalletId) = Balance(owner, balance)
        override suspend fun rechargeOptions(owner: WalletId, requestId: String?) =
            RechargeOptions(owner, listOf(RechargeQuotaItem("q20", 2_000, 100)))
        override suspend fun create(purchase: Purchase): Checkout {
            created += purchase
            createError?.let { throw it }
            return Checkout(Order(purchase, "order-${created.size}", "trade-${created.size}", "CNY"), "INERT")
        }
        override suspend fun receipt(order: Order) = Receipt(
            order,
            if (paid) Settlement.CREDITED else Settlement.PENDING,
            if (paid) "ledger" else null,
        )
    }

    @Test fun customAmountUsesTheSameVerifiedOrderFlow() = runTest {
        val service = Service()
        val controller = WalletController(owner, service) { owner }
        val opened = mutableListOf<Checkout>()
        val cashier = Cashier { opened += it; ClientResult.SUBMITTED }
        controller.refresh()
        controller.payCustom(2_550, cashier)
        val purchase = service.created.single()
        assertEquals(2_550, purchase.amountFen)
        assertNull(purchase.quotaId)
        assertTrue(purchase.requestId.isNotBlank())
        assertEquals("INERT", opened.single().signedPayload)
        assertEquals(Settlement.PENDING, controller.state.value.settlement)
        assertTrue(controller.state.value.unresolved)
        service.paid = true
        service.balance = 3_050
        controller.poll()
        assertEquals(Settlement.CREDITED, controller.state.value.settlement)
        assertEquals(3_050L, controller.state.value.balance?.availableFen)
        assertFalse(controller.state.value.unresolved)
    }

    @Test fun failedCheckoutCreationIsRetryableButTimeoutStillNeedsReconciliation() = runTest {
        val service = Service()
        val controller = WalletController(owner, service) { owner }
        var launches = 0
        val cashier = Cashier { launches++; ClientResult.SUBMITTED }
        controller.refresh()
        service.createError = CheckoutUnavailable("rejected")
        controller.pay(offer, cashier)
        assertEquals(WalletProblem.CREATE, controller.state.value.problem)
        assertFalse(controller.state.value.awaitingOrder)
        assertFalse(controller.state.value.unresolved)
        assertEquals(0, launches)
        service.createError = null
        controller.pay(offer, cashier)
        assertEquals(1, launches)
        assertTrue(controller.state.value.unresolved)
        assertEquals(2, service.created.size)
    }
}
