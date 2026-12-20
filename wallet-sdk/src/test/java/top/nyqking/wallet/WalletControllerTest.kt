package top.nyqking.wallet

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WalletControllerTest {
    private val owner = WalletId("synthetic", "project", "water", "merchant")
    private val choice = RechargeQuotaItem("Q20", 2_000, 100)
    private val other = owner.copy(wallet = "elsewhere")

    private class Fixture(val owner: WalletId, val choice: RechargeQuotaItem) : WalletService {
        var reads = 0
        var creates = 0
        var launches = 0
        var checks = 0
        var calls = mutableListOf<String?>()
        var active: WalletId? = owner
        var order: Order? = null
        var last: Purchase? = null
        var getBalance: suspend () -> Balance = { Balance(owner, 0L) }
        var getOptions: suspend (String?) -> RechargeOptions? = { RechargeOptions(owner, listOf(choice)) }
        var createOrder: suspend (Purchase) -> Checkout = {
            val created = Order(it, "test-id", "test-trade", "CNY")
            order = created
            Checkout(created, "INERT-CHECKOUT")
        }
        var reply: suspend (Order) -> Receipt? = { null }
        var open: suspend () -> ClientResult = { ClientResult.SUBMITTED }
        val cashier = Cashier { launches++; open() }
        val controller = WalletController(owner, this) { active }
        val state get() = controller.state.value

        override suspend fun balance(owner: WalletId): Balance {
            assertEquals(this.owner, owner)
            reads++
            return getBalance()
        }

        override suspend fun rechargeOptions(owner: WalletId, requestId: String?): RechargeOptions? {
            assertEquals(this.owner, owner)
            calls.add(requestId)
            return getOptions(requestId)
        }

        override suspend fun create(purchase: Purchase): Checkout {
            creates++
            last = purchase
            return createOrder(purchase)
        }

        override suspend fun receipt(order: Order): Receipt? {
            checks++
            assertEquals(this.order, order)
            return reply(order)
        }

        suspend fun begin() {
            controller.refresh()
            controller.pay(choice, cashier)
        }
    }

    private val f = Fixture(owner, choice)

    @Test fun disconnectedPaymentReturnRetriesOnlyTheReceipt() = runTest {
        f.begin()
        f.reply = {
            if (f.checks == 1) throw java.net.SocketException("connection reset")
            Receipt(it, Settlement.CREDITED, "ledger")
        }
        f.controller.poll()
        assertEquals(2, f.checks)
        assertEquals(1, f.creates)
        assertEquals(1, f.launches)
        assertEquals(2, f.reads)
        assertEquals(Settlement.CREDITED, f.state.settlement)
        assertNull(f.state.problem)
    }

    @Test fun disconnectedReceiptPollStopsAndKeepsOrderForManualRetry() = runTest {
        f.begin()
        f.reply = { throw java.net.SocketException() }
        f.controller.poll()
        assertEquals(6, f.checks)
        assertEquals(WalletProblem.RECEIPT, f.state.problem)
        assertTrue(f.state.unresolved)
        f.controller.checkOrder()
        assertEquals(7, f.checks)
        assertEquals(1, f.creates)
        assertEquals(1, f.launches)
    }

    @Test fun explicitZeroWinsOverOtherMoneyAndMissingIsNeverDisplayedAsZero() = runTest {
        f.getBalance = { Balance(owner, 0, WalletInfo(balanceFen = 1000, giftBalanceFen = 100)) }
        f.controller.refresh()
        assertEquals(0L, f.state.balance?.availableFen)
        assertEquals(100L, f.state.balance?.details?.giftBalanceFen)
        assertNotNull(f.state.queriedAt)
        f.getBalance = { Balance(owner, null) }
        f.controller.refresh()
        assertNull(f.state.balance?.availableFen)
        assertNull(f.state.queriedAt)
        f.getBalance = { Balance(other, 3_000) }
        f.controller.refresh()
        assertNull(f.state.balance)
        assertEquals(WalletProblem.IDENTITY, f.state.problem)
        assertTrue(f.state.offers.isEmpty())
        f.controller.pay(choice, f.cashier)
        assertEquals(0, f.creates)
        f.getBalance = { Balance(owner, -1) }
        f.controller.refresh()
        assertNull(f.state.balance)
    }

    @Test fun slowBalanceDoesNotBlockForeverOrBecomeZero() = runTest {
        f.getBalance = { awaitCancellation() }
        f.controller.refresh()
        assertEquals(15_000L, currentTime)
        assertNull(f.state.balance)
        assertEquals(WalletProblem.BALANCE, f.state.problem)
        assertFalse(f.state.busy)
    }

    @Test fun timedOutCreateAndReceiptStayRecoverableWithoutAnotherCheckout() = runTest {
        f.createOrder = { awaitCancellation() }
        f.begin()
        assertEquals(15_000L, currentTime)
        assertTrue(f.state.awaitingOrder)
        f.order = Order(checkNotNull(f.last), "test", "trade", "CNY")
        f.getOptions = { RechargeOptions(owner, emptyList(), f.order) }
        f.reply = { awaitCancellation() }
        f.controller.poll()
        assertEquals(30_000L, currentTime)
        assertEquals(WalletProblem.RECEIPT, f.state.problem)
        assertTrue(f.state.unresolved)
        assertFalse(f.state.busy)
        assertEquals(1, f.creates)
        assertEquals(0, f.launches)
    }

    @Test fun serviceFailureDropsOldBalanceAndDoesNotLeakPayload() = runTest {
        f.controller.refresh()
        f.getBalance = { error("not-for-ui") }
        f.controller.refresh()
        assertNull(f.state.balance)
        assertNull(f.state.queriedAt)
        assertFalse(f.state.toString().contains("not-for-ui"))
        assertFalse(Checkout(Order(Purchase(owner, "r", 1), "a", "b", "CNY"), "not-for-ui").toString().contains("not-for-ui"))
    }

    @Test fun invalidDuplicateOrFabricatedOfferCannotStartCheckout() = runTest {
        val offers = listOf(choice, choice.copy(quotaFen = 500), choice.copy(id = ""),
            choice.copy(id = "bad", quotaFen = 0), choice.copy(id = "negative", giftFen = -1),
            choice.copy(id = "custom", isCustom = true), choice.copy(id = "good"))
        f.getOptions = { RechargeOptions(owner, offers) }
        f.controller.refresh()
        assertEquals(listOf(offers.last()), f.state.offers)
        f.controller.pay(choice, f.cashier)
        f.controller.pay(offers.last().copy(quotaFen = 1), f.cashier)
        assertEquals(0, f.creates)
        assertEquals(0, f.launches)
        f.getOptions = { RechargeOptions(other, listOf(choice)) }
        f.controller.refresh()
        assertTrue(f.state.offers.isEmpty())
        assertEquals(WalletProblem.OFFERS, f.state.problem)
    }

    @Test fun noOffersMeansNoPaymentEvenIfBalanceIsAvailable() = runTest {
        f.getOptions = { null }
        f.begin()
        assertEquals(0L, f.state.balance?.availableFen)
        assertTrue(f.state.offers.isEmpty())
        assertEquals(0, f.creates)
    }

    @Test fun recoveryAfterCreateTimeoutUsesOriginalRequestAndNeverResubmits() = runTest {
        f.createOrder = { error("transport loss") }
        f.begin()
        val request = checkNotNull(f.last)
        assertTrue(f.state.awaitingOrder)
        f.controller.pay(choice, f.cashier)
        f.controller.checkOrder()
        assertEquals(request.requestId, f.calls.last())
        assertTrue(f.state.awaitingOrder)
        f.order = Order(request, "test-id", "test-trade", "CNY")
        f.getOptions = { if (it != null) RechargeOptions(owner, emptyList(), f.order) else RechargeOptions(owner, listOf(choice)) }
        f.reply = { Receipt(it, Settlement.CREDITED, "ledger") }
        f.controller.checkOrder()
        assertEquals(Settlement.CREDITED, f.state.settlement)
        assertEquals(1, f.creates)
        assertEquals(0, f.launches)
        assertEquals(1, f.checks)
        assertFalse(f.state.unresolved)
    }

    @Test fun recoveryRejectsWrongOwnerOrRequest() = runTest {
        f.createOrder = { error("timeout") }
        f.begin()
        for (wrong in listOf(f.last!!.copy(owner = other), f.last!!.copy(requestId = "wrong"), f.last!!.copy(amountFen = 250))) {
            f.getOptions = { RechargeOptions(owner, listOf(choice), Order(wrong, "test", "trade", "CNY")) }
            f.controller.checkOrder()
            assertTrue(f.state.awaitingOrder)
            assertTrue(f.state.offers.isEmpty())
            assertEquals(0, f.checks)
        }
    }

    @Test fun recreationRecoversPendingOrderBeforeAllowingNewPayment() = runTest {
        f.order = Order(Purchase(owner, "previous", 2000, choice.id), "previous-id", "old-trade", "CNY")
        f.getOptions = { RechargeOptions(owner, listOf(choice), f.order) }
        f.begin()
        assertEquals(0, f.creates)
        assertEquals(0, f.launches)
        assertTrue(f.state.unresolved)
        f.getOptions = { RechargeOptions(owner, listOf(choice)) }
        f.reply = { Receipt(it, Settlement.CLOSED) }
        f.controller.poll()
        assertEquals(1, f.checks)
        assertEquals(Settlement.CLOSED, f.state.settlement)
        assertFalse(f.state.unresolved)
        assertEquals(listOf(choice), f.state.offers)
    }

    @Test fun paidAloneDoesNotCreditAndLatePendingDoesNotUndoPaid() = runTest {
        f.begin()
        assertTrue(f.state.unresolved)
        assertEquals(choice.id, f.last?.quotaId)
        assertEquals(choice.quotaFen, f.last?.amountFen)
        f.reply = { Receipt(it, if (f.checks == 1) Settlement.PAID else Settlement.PENDING) }
        f.controller.poll()
        assertEquals(6, f.checks)
        assertEquals(10_000L, currentTime)
        assertEquals(Settlement.PAID, f.state.settlement)
        assertEquals(1, f.reads)
        f.controller.pay(choice, f.cashier)
        assertEquals(1, f.creates)
        assertEquals(1, f.launches)
        f.getBalance = { Balance(owner, 1_975) }
        f.reply = { Receipt(it, Settlement.CREDITED, "ledger") }
        f.controller.checkOrder()
        assertEquals(1_975L, f.state.balance?.availableFen)
        assertEquals(Settlement.CREDITED, f.state.settlement)
        assertEquals(2, f.reads)
    }

    @Test fun firstCreditedResponseStopsPollingAndRejectsAStaleBalance() = runTest {
        f.begin()
        f.getBalance = { Balance(owner, 10, observedAtMillis = 90) }
        f.reply = { Receipt(it, Settlement.CREDITED, "ledger", 100) }
        f.controller.poll()
        assertEquals(1, f.checks)
        assertEquals(0L, currentTime)
        assertEquals(Settlement.CREDITED, f.state.settlement)
        assertNull(f.state.balance)
        f.getBalance = { Balance(owner, 0, observedAtMillis = 101) }
        f.controller.refresh()
        assertEquals(0L, f.state.balance?.availableFen)
        assertEquals(101L, f.state.queriedAt)
    }

    @Test fun missingLedgerOrWrongReceiptStopsWithUnresolvedState() = runTest {
        f.begin()
        val o = checkNotNull(f.order)
        for (invalid in listOf(
            Receipt(o, Settlement.CREDITED, " "),
            Receipt(o.copy(tradeNo = "other"), Settlement.CREDITED, "ledger"),
            Receipt(o.copy(purchase = o.purchase.copy(quotaId = "other")), Settlement.CREDITED, "ledger"),
            Receipt(o.copy(purchase = o.purchase.copy(owner = other)), Settlement.CREDITED, "ledger"),
        )) {
            f.reply = { invalid }
            f.controller.poll()
            assertTrue(f.state.unresolved)
            assertEquals(WalletProblem.RECEIPT, f.state.problem)
            assertTrue(f.state.offers.isEmpty())
        }
        assertEquals(4, f.checks)
        assertEquals(1, f.reads)
    }

    @Test fun lostOrCancelledCashierNeverMeansClosed() = runTest {
        for (result in listOf(ClientResult.CANCELLED, ClientResult.UNKNOWN, null)) {
            val fixture = Fixture(owner, choice)
            fixture.open = { result ?: error("callback lost") }
            fixture.begin()
            assertTrue(fixture.state.unresolved)
            fixture.reply = { Receipt(it, Settlement.CLOSED) }
            fixture.controller.poll()
            assertEquals(Settlement.CLOSED, fixture.state.settlement)
            assertFalse(fixture.state.unresolved)
            assertEquals(1, fixture.launches)
        }
    }

    @Test fun switchingDuringCreateNeverOpensTheCashierOrExposesTheOldWallet() = runTest {
        f.createOrder = {
            f.active = other
            Checkout(Order(it,"test-id","trade","CNY"),"INERT-CHECKOUT")
        }
        f.begin()
        assertEquals(0, f.launches)
        assertEquals(WalletState(), f.state)
    }

    @Test fun switchingDuringReceiptClearsTheView() = runTest {
        f.begin()
        f.reply = { f.active = null; Receipt(it, Settlement.CREDITED, "ledger") }
        f.controller.poll()
        assertEquals(WalletState(), f.state)
        assertEquals(1, f.reads)
        assertEquals(1, f.checks)
    }

    @Test fun rapidDoubleTapSubmitsOnlyOnce() = runTest {
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        f.open = { entered.complete(Unit); resume.await(); ClientResult.SUBMITTED }
        val first = async { f.begin() }
        entered.await()
        f.controller.pay(choice, f.cashier)
        resume.complete(Unit)
        first.await()
        assertEquals(1, f.creates)
        assertEquals(1, f.launches)
        assertTrue(f.state.unresolved)
    }

    @Test fun cancellationDuringCashierLeavesOnlyAnUnresolvedOrder() = runTest {
        val entered = CompletableDeferred<Unit>()
        f.open = { entered.complete(Unit); awaitCancellation() }
        val job = launch { f.begin() }
        entered.await()
        job.cancelAndJoin()
        assertFalse(f.state.busy)
        assertTrue(f.state.unresolved)
        f.controller.pay(choice, f.cashier)
        assertEquals(1, f.creates)
    }

    @Test fun onlyValidProjectsAppearAndBoundProjectMustMatch() {
        val p = ProjectItem("a", "A")
        val q = ProjectItem("b", "B")
        val projects = WalletLogin.ChooseProject(listOf(p, p, q, p.copy(id = " "), p.copy(id = "c", name = " ")))
        assertEquals(listOf(q), projects.choices)
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { WalletLogin.Connected(owner, p) }
    }
}
