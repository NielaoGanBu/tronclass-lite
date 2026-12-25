package top.nyqking.wallet

import kotlinx.coroutines.flow.StateFlow

/** A separate capability. Providers offering just device lookup remain read-only. */
interface BathWaterAccess : BathDeviceAccess {
    fun waterFor(login: WalletLogin.Connected): BathControl
}

interface BathControl {
    val state: StateFlow<BathState>
    suspend fun inspect(reference: BathReference)
    suspend fun checkOrder(manual: Boolean = false)
    suspend fun confirmReceipt(use: BathUse)
    suspend fun start(preview: BathPreview, foreground: () -> Boolean)
    suspend fun end(use: BathUse, foreground: () -> Boolean)
    fun leave(dismissReceipt: Boolean = false)
}

data class BathTerms(
    val unitPriceFen: Int,
    val unit: String,
    val preDeductFen: Int,
    val minimumFen: Int,
    val balanceFen: Int,
)

// Identity is deliberate. A click captured on an older sheet cannot spend a newly fetched quote.
class BathPreview(
    val device: BathDevice,
    val terms: BathTerms? = null,
    val block: BathProblem? = null,
) {
    val ready get() = terms != null && block == null
}

enum class BathWork { CHECKING, INSPECTING, STARTING, ENDING }
enum class BathProblem {
    NETWORK, IDENTITY, STORAGE, DEVICE, PROJECT, UNSUPPORTED, UNAVAILABLE, PRICE, PAYMENT,
    BUSY, RESERVED, OFFLINE, MAINTENANCE, REPAIR, INCOMPLETE_STATUS,
    INSUFFICIENT, PENDING_PAY, CHANGED, OTHER_ORDER, UNCONFIRMED,
    TIMEOUT, SERVICE, REJECTED,
}

enum class BathStage {
    START_UNKNOWN, WAITING_START, ACTIVE, END_UNKNOWN, NEED_PAY, SETTLING, FINISHED, CANCELLED, REFUND,
    OTHER, REVIEW_RECEIPT,
}

class BathUse(
    val deviceId: String,
    val stage: BathStage,
    val feeFen: Long? = null,
    val walletPayment: Boolean = false,
    val createdAt: String? = null,
) {
    val terminal get() = stage in setOf(BathStage.FINISHED, BathStage.CANCELLED, BathStage.REFUND)
    val canEnd get() = stage == BathStage.ACTIVE
}

data class BathState(
    val preview: BathPreview? = null,
    val use: BathUse? = null,
    val work: BathWork? = null,
    val problem: BathProblem? = null,
    val fault: BathFault? = null,
) {
    val busy get() = work != null
    val unresolved get() = use?.terminal == false
}
