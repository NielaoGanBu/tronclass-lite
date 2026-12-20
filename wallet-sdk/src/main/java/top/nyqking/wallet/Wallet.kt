package top.nyqking.wallet

import android.app.Activity
import com.alipay.sdk.app.PayTask
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

data class WalletId(val account: String, val project: String, val wallet: String, val merchant: String) {
    init { require(listOf(account, project, wallet, merchant).none(String::isBlank)) }
}

internal class WalletOwnerMismatch : IllegalStateException("Wallet owner mismatch")

data class Balance(
    val owner: WalletId,
    val availableFen: Long?,
    val details: WalletInfo = WalletInfo(),
    val observedAtMillis: Long? = null,
)
data class Purchase(val owner: WalletId, val requestId: String, val amountFen: Long, val quotaId: String? = null) {
    init { require(requestId.isNotBlank() && amountFen > 0 && quotaId?.isBlank() != true) }
}

data class Order(val purchase: Purchase, val id: String, val tradeNo: String, val currency: String)

// Never log, persist or accept the checkout payload from an external Intent.
class Checkout(val order: Order, val signedPayload: String)
enum class Settlement { PENDING, PAID, CREDITED, CLOSED }
data class Receipt(
    val order: Order,
    val state: Settlement,
    val ledgerId: String? = null,
    val creditedAtMillis: Long? = null,
)

/** Implement with an authorized service. create must be idempotent by requestId. */
interface WalletService {
    suspend fun balance(owner: WalletId): Balance
    /**
     * Return null for a read-only service. Recover any in-flight order before allowing a new one,
     * including after recreation. A non-null requestId asks about an uncertain create.
     */
    suspend fun rechargeOptions(owner: WalletId, requestId: String?): RechargeOptions? = null
    suspend fun create(purchase: Purchase): Checkout
    suspend fun receipt(order: Order): Receipt?
}

enum class ClientResult { SUBMITTED, CANCELLED, UNKNOWN }
fun interface Cashier {
    suspend fun open(checkout: Checkout): ClientResult
}

class AlipayCashier(private val activity: Activity) : Cashier {
    override suspend fun open(checkout: Checkout): ClientResult {
        check(!activity.isFinishing && !activity.isDestroyed)
        return withContext(Dispatchers.IO) {
            val status = PayTask(activity).payV2(checkout.signedPayload, true)?.get("resultStatus")
            when (status) {
                "9000" -> ClientResult.SUBMITTED
                "6001" -> ClientResult.CANCELLED
                else -> ClientResult.UNKNOWN
            }
        }
    }
}

/** One coordinator per wallet. Keep the pending reference until the service resolves it. */
class CheckoutUnavailable(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

/** One coordinator per wallet. Keep the pending reference until the service resolves it. */
class Wallet(
    private val owner: WalletId,
    private val service: WalletService,
    private val active: () -> WalletId?,
) {
    private val lock = Mutex()
    var pending: Order? = null
        private set
    private var outstanding: Purchase? = null
    val awaitingOrder: Boolean get() = outstanding != null && pending == null
    private var offers: List<RechargeQuotaItem> = emptyList()
    private var lastCreditedAt: Long? = null
    private var lastSettledRequest: String? = null

    private suspend fun checkOwner() {
        currentCoroutineContext().ensureActive()
        check(active() == owner)
    }

    // Bound provider I/O only. The time a user spends in the cashier is never a payment result.
    private suspend fun <T> request(block: suspend () -> T): T {
        checkOwner()
        val result = try {
            withTimeout(15_000) { block() }
        } catch (_: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            error("Wallet request timed out")
        }
        checkOwner()
        return result
    }

    suspend fun balance(): Long? = snapshot().availableFen

    suspend fun snapshot(): Balance {
        val result = request { service.balance(owner) }
        if (result.owner != owner) throw WalletOwnerMismatch()
        check(result.availableFen == null || result.availableFen >= 0L)
        check(result.observedAtMillis == null || result.observedAtMillis > 0L)
        with(result.details) {
            check(listOfNotNull(balanceFen, giftBalanceFen, frozenBalanceFen, totalBalanceFen).all { it >= 0L })
            check(cashCouponCount == null || cashCouponCount >= 0)
        }
        lastCreditedAt?.let { check(result.observedAtMillis != null && result.observedAtMillis >= it) }
        return result
    }

    private fun validateOrder(order: Order) {
        check(order.purchase.owner == owner && order.currency == "CNY")
        check(order.id.isNotBlank() && order.tradeNo.isNotBlank())
    }

    /** Load fresh offers or recover the pending order. Never resubmit an uncertain purchase. */
    suspend fun rechargeOptions(): List<RechargeQuotaItem> {
        check(lock.tryLock()) { "Wallet busy" }
        try {
            checkOwner()
            offers = emptyList()
            if (pending != null) return emptyList()
            val result = request { service.rechargeOptions(owner, outstanding?.requestId) }
            if (result == null) return emptyList()
            check(result.owner == owner)
            result.pending?.let { order ->
                validateOrder(order)
                check(outstanding == null || outstanding == order.purchase)
                check(order.purchase.requestId != lastSettledRequest)
                outstanding = order.purchase
                pending = order
            }
            if (outstanding != null) return emptyList()
            offers = result.quotas.distinctChoices(RechargeQuotaItem::id).filter {
                !it.isCustom && it.quotaFen > 0L && it.giftFen >= 0L
            }
            return offers.toList()
        } finally {
            lock.unlock()
        }
    }

    suspend fun pay(purchase: Purchase, cashier: Cashier): ClientResult {
        check(lock.tryLock()) { "Wallet busy" }
        try {
            checkOwner()
            check(purchase.owner == owner && pending == null && purchase.requestId != lastSettledRequest)
            check(outstanding == null)
            if (purchase.quotaId != null) {
                check(offers.any { it.id == purchase.quotaId && it.quotaFen == purchase.amountFen })
            }
            outstanding = purchase
            val checkout = try {
                request { service.create(purchase) }
            } catch (e: CheckoutUnavailable) {
                // The provider could not obtain a signed checkout. No cashier was opened, so this
                // is not an unresolved payment and the user may try again.
                outstanding = null
                throw e
            }
            val order = checkout.order
            validateOrder(order)
            check(order.purchase == purchase && checkout.signedPayload.isNotBlank())
            pending = order
            return cashier.open(checkout).also { checkOwner() }
        } finally {
            lock.unlock()
        }
    }

    suspend fun reconcile(): Settlement {
        check(lock.tryLock()) { "Wallet busy" }
        try {
            val expected = checkNotNull(pending)
            val receipt = request { service.receipt(expected) }
            if (receipt == null) return Settlement.PENDING
            check(receipt.order == expected)
            if (receipt.state == Settlement.CREDITED) {
                check(!receipt.ledgerId.isNullOrBlank())
                receipt.creditedAtMillis?.let {
                    check(it > 0L)
                    lastCreditedAt = maxOf(it, lastCreditedAt ?: 0L)
                }
            }
            if (receipt.state == Settlement.CREDITED || receipt.state == Settlement.CLOSED) {
                lastSettledRequest = expected.purchase.requestId
                pending = null
                outstanding = null
                offers = emptyList()
            }
            return receipt.state
        } finally {
            lock.unlock()
        }
    }
}
