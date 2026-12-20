package top.nyqking.wallet

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class WalletTest {
    private val id = WalletId("test", "campus", "water", "vendor")
    private var active = id
    private val purchase = Purchase(id, "action-1", 500)
    private val order = Order(purchase, "1", "A", "CNY")
    private var created = order
    private var result: Receipt? = null
    private var snapshot = Balance(id, 0)
    private var calls = 0
    private val cashier = Cashier { calls++; ClientResult.SUBMITTED }
    private val wallet = Wallet(id, object : WalletService {
        override suspend fun balance(owner: WalletId) = snapshot
        override suspend fun create(purchase: Purchase) = Checkout(created, "mock")
        override suspend fun receipt(order: Order) = result
    }) { active }

    private suspend fun rejected(action: suspend () -> Unit) {
        try { action(); fail("expected rejection") } catch (_: IllegalStateException) { }
    }

    @Test fun zeroAndMissingAreDistinct() = runTest {
        assertEquals(0L, wallet.balance())
        snapshot = Balance(id, null)
        assertNull(wallet.balance())
    }

    @Test fun doesNotDisplayOtherWallet() = runTest {
        snapshot = Balance(id.copy(wallet = "other"), 100)
        rejected { wallet.balance() }
    }

    @Test fun wrongAmountNeverOpensCashier() = runTest {
        created = order.copy(purchase = purchase.copy(amountFen = 1))
        rejected { wallet.pay(purchase, cashier) }
        assertEquals(0, calls)
    }

    @Test fun submittedIsNotCredited() = runTest {
        assertEquals(ClientResult.SUBMITTED, wallet.pay(purchase, cashier))
        assertEquals(Settlement.PENDING, wallet.reconcile())
        result = Receipt(order, Settlement.PAID)
        assertEquals(Settlement.PAID, wallet.reconcile())
        result = Receipt(order, Settlement.CREDITED)
        rejected { wallet.reconcile() }
        assertEquals(order, wallet.pending)
        result = Receipt(order, Settlement.CREDITED, "ledger-1")
        assertEquals(Settlement.CREDITED, wallet.reconcile())
        assertNull(wallet.pending)
    }

    @Test fun rejectWrongReceipts() = runTest {
        wallet.pay(purchase, cashier)
        for (other in listOf(order.copy(id = "2"), order.copy(tradeNo = "B"),
            order.copy(currency = "USD"), order.copy(purchase = purchase.copy(amountFen = 499)),
            order.copy(purchase = purchase.copy(owner = id.copy(project = "other"))))) {
            result = Receipt(other, Settlement.CREDITED, "ledger")
            rejected { wallet.reconcile() }
            assertEquals(order, wallet.pending)
        }
    }

    @Test fun doubleTapAndCancelRequireReconciliation() = runTest {
        wallet.pay(purchase) {
            rejected { wallet.pay(purchase, cashier) }
            ClientResult.CANCELLED
        }
        rejected { wallet.pay(purchase, cashier) }
        assertEquals(0, calls)
        result = Receipt(order, Settlement.CLOSED)
        assertEquals(Settlement.CLOSED, wallet.reconcile())
        assertNull(wallet.pending)
    }

    @Test fun switchingAccountInvalidatesRequest() = runTest {
        wallet.pay(purchase, cashier)
        active = id.copy(account = "other")
        result = Receipt(order, Settlement.CREDITED, "ledger")
        rejected { wallet.reconcile() }
        assertEquals(order, wallet.pending)
    }
}
