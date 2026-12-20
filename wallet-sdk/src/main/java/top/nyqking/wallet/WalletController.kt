package top.nyqking.wallet

import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex

/** No checkout payload or order reference in UI state. Only a verified receipt can set CREDITED. */
data class WalletState(
    val balance: Balance? = null,
    val queriedAt: Long? = null,
    val offers: List<RechargeQuotaItem> = emptyList(),
    val settlement: Settlement? = null,
    val awaitingOrder: Boolean = false,
    val busy: Boolean = false,
    val problem: WalletProblem? = null,
) {
    val unresolved get() = awaitingOrder || settlement == Settlement.PENDING || settlement == Settlement.PAID
}

enum class WalletProblem { BALANCE, IDENTITY, OFFERS, CREATE, RECEIPT }

/**
 * Presentation state for one authorized connection. Wallet remains the sole authority over
 * the active identity, selected price, pending order and receipt. Nothing is persisted here.
 */
class WalletController(
    private val owner: WalletId,
    service: WalletService,
    private val active: () -> WalletId?,
) {
    private val wallet = Wallet(owner, service, active)
    private val lock = Mutex()
    private val mutable = MutableStateFlow(WalletState())
    val state = mutable.asStateFlow()

    private suspend fun action(block: suspend () -> Unit) {
        if (!lock.tryLock()) return
        try {
            if (active() != owner) return
            mutable.update { it.copy(busy = true, problem = null) }
            block()
        } finally {
            if (active() != owner) mutable.value = WalletState()
            else mutable.update { it.copy(busy = false) }
            lock.unlock()
        }
    }

    private suspend fun <T> request(problem: WalletProblem, call: suspend () -> T): T? {
        try {
            return call()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: WalletOwnerMismatch) {
            mutable.update { it.copy(balance = null, queriedAt = null, offers = emptyList(), problem = WalletProblem.IDENTITY) }
            return null
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            // Do not expose server text, identifying details or payment data in UI or logs.
            mutable.update { it.copy(problem = problem) }
            return null
        }
    }

    private suspend fun loadBalance() {
        val balance = request(WalletProblem.BALANCE) { wallet.snapshot() }
        if (mutable.value.problem == WalletProblem.IDENTITY) return
        val time = balance?.observedAtMillis ?: System.currentTimeMillis()
        mutable.update { it.copy(
            balance = balance, queriedAt = time.takeIf { balance?.availableFen != null },
            problem = if (balance?.availableFen == null) WalletProblem.BALANCE else it.problem,
        ) }
    }

    private suspend fun loadOffers() {
        if (mutable.value.problem == WalletProblem.IDENTITY) return
        mutable.update { it.copy(offers = emptyList()) }
        val offers = request(WalletProblem.OFFERS) { wallet.rechargeOptions() }.orEmpty()
        mutable.update { it.copy(
            offers = offers, awaitingOrder = wallet.awaitingOrder,
            settlement = if (wallet.pending == null) it.settlement else Settlement.PENDING,
        ) }
    }

    /**
     * Pay an amount chosen in the UI when the authorized provider supports the same free-form
     * top-up as its official app. Fixed offers continue to use [pay].
     */
    suspend fun payCustom(amountFen: Long, cashier: Cashier) = action {
        if (mutable.value.unresolved || amountFen <= 0L || amountFen > MAX_CUSTOM_AMOUNT_FEN) return@action
        val purchase = Purchase(owner, UUID.randomUUID().toString(), amountFen, null)
        mutable.update { it.copy(offers = emptyList(), settlement = null) }
        try {
            request(WalletProblem.CREATE) { wallet.pay(purchase, cashier) }
        } finally {
            mutable.update { it.copy(
                awaitingOrder = wallet.awaitingOrder,
                settlement = if (wallet.pending == null) null else Settlement.PENDING,
                problem = if (wallet.pending != null) null else it.problem,
            ) }
            if (wallet.pending == null && mutable.value.problem == WalletProblem.CREATE) loadOffers()
        }
    }

    suspend fun refresh() = action {
        loadBalance()
        if (!mutable.value.unresolved) loadOffers()
    }

    suspend fun pay(offer: RechargeQuotaItem, cashier: Cashier) = action {
        if (mutable.value.unresolved || offer !in mutable.value.offers) return@action
        val purchase = Purchase(owner, UUID.randomUUID().toString(), offer.quotaFen, offer.id)
        mutable.update { it.copy(offers = emptyList(), settlement = null) }
        try {
            request(WalletProblem.CREATE) { wallet.pay(purchase, cashier) }
        } finally {
            // Even cancellation or loss of the cashier callback requires checking the same order.
            mutable.update { it.copy(
                awaitingOrder = wallet.awaitingOrder,
                settlement = if (wallet.pending == null) null else Settlement.PENDING,
                problem = if (wallet.pending != null) null else it.problem,
            ) }
            if (wallet.pending == null && mutable.value.problem == WalletProblem.CREATE) loadOffers()
        }
    }

    /** One lookup for manual retry. An uncertain create may only be recovered by request id. */
    suspend fun checkOrder() = checkOrder(retryNetworkFailure = false)

    private suspend fun checkOrder(retryNetworkFailure: Boolean) = action {
        if (wallet.awaitingOrder) loadOffers()
        if (wallet.pending == null) return@action
        val result = request(WalletProblem.RECEIPT) {
            try {
                wallet.reconcile()
            } catch (e: java.net.SocketException) {
                // A disconnected cashier return may recover on the next read. Never resubmit payment.
                if (!retryNetworkFailure) throw e
                currentCoroutineContext().ensureActive()
                return@request null
            }
        } ?: return@action
        val credited = result == Settlement.CREDITED
        mutable.update { current ->
            current.copy(
                settlement = if (result == Settlement.PENDING && current.settlement == Settlement.PAID)
                    Settlement.PAID else result,
                balance = if (credited) null else current.balance,
                queriedAt = if (credited) null else current.queriedAt,
            )
        }
        if (credited) loadBalance()
        if (credited || result == Settlement.CLOSED) loadOffers()
    }

    /** The caller cancels this job when the campus page leaves the foreground. */
    suspend fun poll() {
        repeat(6) { attempt ->
            if (!state.value.unresolved || active() != owner) return
            if (attempt > 0) delay(2_000)
            if (!state.value.unresolved) return
            checkOrder(retryNetworkFailure = attempt < 5)
            if (state.value.problem in setOf(WalletProblem.RECEIPT, WalletProblem.IDENTITY)) return
        }
    }

    private companion object {
        // The input UI caps this at two decimal places; refuse nonsensical amounts before creating
        // anything. The actual merchant limit remains authoritative on the provider side.
        const val MAX_CUSTOM_AMOUNT_FEN = 99_999_999_99L
    }
}
