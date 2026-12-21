package top.nyqking.wallet

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val waterNetworks = setOf(1, 5, 6, 16, 32, 64, 80)
internal val waterOrderId = Regex("[A-Za-z0-9._-]{1,128}")

/** A recovery reference, never a replayable request. No code, address, credential or payment data. */
internal data class WaterMark(
    val device: String,
    val network: Int,
    val order: String = "",
    val stops: Int = 0,
    val requestedAt: Long = 0,
) {
    init {
        require(device.matches(Regex("[A-Za-z0-9_-]{1,64}")) && network in waterNetworks)
        require(order.isEmpty() || order.matches(waterOrderId))
        require(stops >= 0 && (stops == 0 || order.isNotEmpty()) && requestedAt >= 0)
    }

    val ending get() = stops > 0
    fun encode() = listOf("1", device, network, order, stops, requestedAt).joinToString("|")
    override fun toString() = "WaterMark(redacted)"

    companion object {
        fun decode(value: String): WaterMark {
            val fields = value.split('|')
            require(fields.size == 6 && fields[0] == "1")
            return WaterMark(fields[1], fields[2].toInt(), fields[3], fields[4].toInt(), fields[5].toLong())
        }
    }
}

internal class WaterStorageFailure : Exception()

internal class BathJournal(private val store: WhxinnaSessionPersistence, private val owner: WalletId) {
    suspend fun read(): WaterMark? = disk { store.readWater(owner)?.let(WaterMark::decode) }

    suspend fun replace(old: WaterMark?, new: WaterMark?) = disk {
        // Also guards against overlapping wallet instances during activity recreation.
        check(store.replaceWater(owner, old?.encode(), new?.encode()))
    }

    private suspend fun <T> disk(block: () -> T): T = try {
        withContext(Dispatchers.IO) { block() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        throw WaterStorageFailure()
    }
}
