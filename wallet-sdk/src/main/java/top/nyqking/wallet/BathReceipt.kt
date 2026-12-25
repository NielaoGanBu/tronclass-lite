package top.nyqking.wallet

import com.whxinna.kmp.model.ConsumeOrder
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

internal fun ConsumeOrder.recognized() = orderId.matches(waterOrderId) &&
    deviceId.matches(Regex("[A-Za-z0-9_-]{1,64}")) && reportedType == "bath" &&
    netType in waterNetworks && bleStartCmd.isBlank()

internal fun ConsumeOrder.matches(mark: WaterMark) = recognized() && orderId == mark.order &&
    deviceId == mark.device && netType == mark.network

internal class RelatedReceipt(val order: String, val time: String, val fee: Long) {
    fun sameAs(other: RelatedReceipt) = order == other.order && time == other.time && fee == other.fee
}

private val billTime = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", Locale.ROOT)
    .withZone(ZoneOffset.ofHours(8))

/**
 * An unidentified create cannot be correlated by the active list after the shower has ended.
 * A dated record is a candidate for human review only. Never settle by timestamp alone.
 */
internal suspend fun WhxinnaWalletAccess.relatedReceipt(
    login: WalletLogin.Connected, mark: WaterMark, now: Long,
): RelatedReceipt? {
    if (mark.order.isNotEmpty() || mark.requestedAt <= 0 || now - mark.requestedAt < 60_000L) return null
    val start = Instant.ofEpochMilli(mark.requestedAt)
    val from = billTime.format(start)
    val to = billTime.format(start.plusSeconds(30))
    val rows = waterCall(login, BathStep.BILL) { listConsumeRecords(start = from, end = to) }
    val row = rows.singleOrNull() ?: return null
    if (!row.recognized() || row.deviceId != mark.device || row.netType != mark.network ||
        row.reportedChannel !in setOf("1", "balance") || row.status != "finished") return null
    val recorded = row.effectiveCreateAt
    if (recorded !in from..to || recorded.length != from.length ||
        runCatching { billTime.parse(recorded) }.isFailure) return null
    val amount = row.reportedPayFen ?: return null
    val confirmed = waterCall(login, BathStep.BILL) { getConsumeRecordById(row.orderId) }
    if (!confirmed.matches(mark.copy(order = row.orderId)) || confirmed.status != "finished" ||
        confirmed.reportedChannel !in setOf("1", "balance") || confirmed.effectiveCreateAt != recorded ||
        confirmed.reportedPayFen != amount) return null
    return RelatedReceipt(row.orderId, recorded, amount)
}
