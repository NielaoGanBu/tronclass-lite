/*
 * Uses the network bath calls already in the bundled whxinna-kmp @ 03050abd (MIT).
 * Only the signed-in user's balance is selectable. A mutation response is never a receipt.
 */
package top.nyqking.wallet

import com.whxinna.kmp.model.WhxinnaApiException
import com.whxinna.kmp.network.WhxinnaApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * One controller per authorization. All durable state lives in the account-bound journal.
 * Only start() and end() may contact a device, both from a live, single-use UI decision.
 */
internal class WhxinnaBathControl(
    private val access: WhxinnaWalletAccess,
    val login: WalletLogin.Connected,
    store: WhxinnaSessionPersistence,
    private val now: () -> Long,
) : BathControl {
    private val journal = BathJournal(store, login.owner)
    private val mutex = Mutex()
    private val mutable = MutableStateFlow(BathState())
    override val state = mutable.asStateFlow()
    private var quote: BathQuote? = null
    private var quotedAt = 0L
    private var generation = 0L
    private var shown: WaterMark? = null
    private var receipt: RelatedReceipt? = null

    override fun leave(dismissReceipt: Boolean) {
        generation++
        quote = null
        val state = mutable.value
        mutable.value = state.copy(
            preview = null,
            use = state.use?.takeUnless { dismissReceipt && it.terminal },
            problem = state.problem.takeIf { state.unresolved },
            fault = state.fault.takeIf { state.unresolved },
        )
    }

    private suspend fun <T> read(step: BathStep, block: suspend WhxinnaApi.() -> T): T =
        access.waterCall(login, step, block)

    private fun show(use: BathUse?, mark: WaterMark? = null, problem: BathProblem? = null) {
        quote = null
        shown = mark
        receipt = null
        mutable.value = BathState(use = use, work = mutable.value.work, problem = problem)
    }

    private fun present(fresh: BathQuote, problem: BathProblem? = null) {
        shown = null
        receipt = null
        quote = fresh
        quotedAt = now()
        mutable.value = BathState(preview = fresh.preview, work = mutable.value.work, problem = problem)
    }

    private fun failed(problem: BathProblem, fault: BathFault? = null) {
        quote = null
        mutable.value = mutable.value.copy(preview = null, problem = problem, fault = fault)
    }

    private suspend fun operation(work: BathWork, block: suspend () -> Unit) {
        mutable.value = mutable.value.copy(work = work, problem = null, fault = null)
        access.waterStep = null
        try {
            if (!access.connectedTo(login)) throw WalletOwnerMismatch()
            block()
        } catch (_: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            failed(BathProblem.TIMEOUT, BathFault(listOfNotNull(access.waterStep?.code, "TIMEOUT").joinToString("-")))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: WalletOwnerMismatch) {
            shown = null
            mutable.value = BathState(problem = BathProblem.IDENTITY)
        } catch (_: WaterStorageFailure) {
            failed(BathProblem.STORAGE)
        } catch (_: IllegalArgumentException) {
            failed(if (mutable.value.unresolved) BathProblem.UNCONFIRMED else BathProblem.DEVICE)
        } catch (error: Exception) {
            failed(error.bathProblem(), error.bathFault(access.waterStep))
        } finally {
            mutable.value = mutable.value.copy(work = null)
        }
    }

    override suspend fun inspect(reference: BathReference) {
        val ticket = generation
        mutex.withLock {
            if (ticket != generation) return
            operation(BathWork.INSPECTING) {
                quote = null
                mutable.value = mutable.value.copy(preview = null)
                if (recover() || ticket != generation) return@operation
                show(null)
                val fresh = access.quote(login, reference)
                if (ticket == generation) present(fresh)
            }
        }
    }

    override suspend fun checkOrder(manual: Boolean) {
        if (!mutex.tryLock()) return
        try {
            operation(BathWork.CHECKING) {
                if (!recover(manual) && mutable.value.unresolved) show(null)
            }
            // A passive lookup failure is not evidence of a start/stop. Keep faults on
            // explicit checks and on every unresolved mark, including an unreadable journal.
            val checked = mutable.value
            if (!manual && !checked.unresolved && checked.problem in setOf(
                    BathProblem.NETWORK, BathProblem.UNCONFIRMED, BathProblem.DEVICE,
                    BathProblem.TIMEOUT, BathProblem.SERVICE, BathProblem.REJECTED,
                )) mutable.value = checked.copy(problem = null, fault = null)
        } finally { mutex.unlock() }
    }

    private fun unknown(mark: WaterMark) {
        show(BathUse(mark.device, if (mark.ending) BathStage.END_UNKNOWN else BathStage.START_UNKNOWN), mark)
    }

    private fun conflict() = show(BathUse("", BathStage.OTHER), problem = BathProblem.OTHER_ORDER)

    /** Even an empty active list cannot clear a timed-out create or prove that a valve closed. */
    private suspend fun recover(manual: Boolean = false): Boolean {
        val mark = journal.read()
        if (mark != null) {
            if (shown != mark || mutable.value.use == null) unknown(mark)
            if (mark.order.isNotEmpty()) {
                bill(mark, manual)
                return true
            }
        }
        val current = read(BathStep.ORDERS) { getStaffConsuming() }
        // Some project responses also contain completed history. Never use it
        // to settle a local request or to authorize a new transaction.
        if (mark == null && mutable.value.work == BathWork.CHECKING && current.isNotEmpty() &&
            current.all { it.recognized() && (it.isTerminal || it.status == "cancelled") }
        ) return false
        if (current.isEmpty()) {
            if (mark != null && manual) {
                unknown(mark)
                val candidate = access.relatedReceipt(login, mark, now())
                if (candidate != null) {
                    show(BathUse(mark.device, BathStage.REVIEW_RECEIPT, candidate.fee, true, candidate.time), mark)
                    receipt = candidate
                }
            }
            return mark != null
        }
        val item = current.singleOrNull()
        if (item == null || !item.recognized() || item.isTerminal ||
            (mark != null && (mark.device != item.deviceId || mark.network != item.netType))) {
            conflict()
            return true
        }
        val recovered = WaterMark(item.deviceId, item.netType, item.orderId)
        journal.replace(mark, recovered)
        unknown(recovered)
        bill(recovered, manual)
        return true
    }

    override suspend fun confirmReceipt(use: BathUse) {
        if (!mutex.tryLock()) return
        try {
            val candidate = receipt ?: return
            val mark = shown ?: return
            val ticket = generation
            if (use !== mutable.value.use || use.stage != BathStage.REVIEW_RECEIPT) return
            operation(BathWork.CHECKING) {
                check(mark == journal.read())
                unknown(mark)
                val fresh = access.relatedReceipt(login, mark, now())
                check(fresh != null && fresh.sameAs(candidate))
                check(read(BathStep.ORDERS) { getStaffConsuming() }.isEmpty() && read(BathStep.PENDING) { queryPendingOrders() }.isEmpty())
                if (generation != ticket || !access.connectedTo(login)) return@operation
                journal.replace(mark, null)
                show(BathUse(mark.device, BathStage.FINISHED, fresh.fee, true))
            }
        } finally { mutex.unlock() }
    }

    private suspend fun bill(mark: WaterMark, manual: Boolean = false): BathUse {
        val detail = read(BathStep.BILL) { getConsumeRecordById(mark.order) }
        if (!detail.matches(mark)) {
            unknown(mark)
            error("账单归属待核对")
        }
        val phase = when (detail.status) {
            "consuming" -> if (mark.ending && !manual && mutable.value.use?.canEnd != true) {
                BathStage.END_UNKNOWN
            } else BathStage.ACTIVE
            "waiting_start", "created" -> if (mark.ending) BathStage.END_UNKNOWN else BathStage.WAITING_START
            "prepare_pay", "waiting_pay" -> BathStage.NEED_PAY
            "finished" -> if (detail.reportedPayFen != null) BathStage.FINISHED else BathStage.SETTLING
            "cancled", "cancelled" -> BathStage.CANCELLED
            "refund" -> BathStage.REFUND
            else -> if (mark.ending) BathStage.END_UNKNOWN else BathStage.START_UNKNOWN
        }
        val use = BathUse(mark.device, phase, detail.reportedPayFen,
            walletPayment = detail.reportedChannel in setOf("balance", "1"))
        if (use.terminal) journal.replace(mark, null)
        show(use, mark.takeUnless { use.terminal })
        return use
    }

    private suspend fun permitted(ticket: Long, foreground: () -> Boolean): Boolean {
        currentCoroutineContext().ensureActive()
        return ticket == generation && foreground() && access.connectedTo(login)
    }

    /** If the foreground disappears during disk I/O, roll back only a provably unsent request. */
    private suspend fun <T : Any> dispatch(
        step: BathStep, previous: WaterMark?, next: WaterMark, ticket: Long, allowed: () -> Boolean,
        request: suspend WhxinnaApi.() -> T,
    ): T? {
        var dispatched = false
        withContext(NonCancellable) { journal.replace(previous, next) }
        try {
            unknown(next)
            if (!permitted(ticket, allowed)) return null
            return access.waterCall(login, step) {
                dispatched = true
                request()
            }
        } finally {
            if (!dispatched) {
                withContext(NonCancellable) { journal.replace(next, previous) }
                if (previous == null) show(null, problem = BathProblem.CHANGED) else unknown(previous)
            }
        }
    }

    /**
     * A signed refusal says that no order was made. Keeping its marker would block every later
     * shower, so drop it, but only after the service also reports no order in progress.
     */
    private suspend fun forgetRefusedStart(mark: WaterMark) {
        if (read(BathStep.ORDERS) { getStaffConsuming() }.isEmpty()) {
            withContext(NonCancellable) { journal.replace(mark, null) }
            show(null)
        }
        access.waterStep = BathStep.CREATE
    }

    override suspend fun start(preview: BathPreview, foreground: () -> Boolean) {
        if (!mutex.tryLock()) return
        try {
            val ticket = generation
            val accepted = quote ?: return
            if (preview !== accepted.preview || !preview.ready || !permitted(ticket, foreground)) return
            val originalTime = quotedAt
            quote = null
            operation(BathWork.STARTING) {
                mutable.value = mutable.value.copy(preview = null)
                if (recover() || !permitted(ticket, foreground)) return@operation
                val device = preview.device.id
                val fresh = access.quote(login, checkNotNull(BathReference.parse(device)))
                if (!permitted(ticket, foreground)) return@operation
                if (fresh.preview.block != null) {
                    present(fresh)
                    return@operation
                }
                if (!accepted.unchanged(fresh) || now() - originalTime !in 0..QUOTE_TTL) {
                    present(fresh, BathProblem.CHANGED)
                    return@operation
                }
                // This is the first device-facing request. Never probe a valve while scanning.
                val network = accepted.network
                val online = access.waterCall(login, BathStep.PROBE) {
                    collectGprsDeviceStatus(device, login.owner.wallet, network, mapOf("pay_channel" to "balance"))
                }
                if (!permitted(ticket, foreground)) return@operation
                var problem = online.liveProblem(device, network)
                if (problem == BathProblem.INCOMPLETE_STATUS) {
                    // A partial response for this exact device permits one read,
                    // never a second device command or an order retry.
                    val refreshed = access.waterCall(login, BathStep.REFRESH) { refreshDeviceStatus(device) }
                    if (!permitted(ticket, foreground)) return@operation
                    problem = refreshed.liveProblem(device, network)
                }
                if (problem != null) {
                    failed(problem)
                    return@operation
                }
                if (recover() || !permitted(ticket, foreground)) return@operation
                val mark = WaterMark(device, network, requestedAt = now())
                val timely = { foreground() && now() - originalTime in 0..QUOTE_TTL }
                val created = try {
                    dispatch(BathStep.CREATE, null, mark, ticket, timely) {
                        createConsumeOrder(mapOf(
                            "device_id" to device, "send_to_device" to 1, "staff_id" to login.owner.wallet,
                            "act" to "consume", "net_type" to network, "port_name" to 0,
                            "type" to "bath", "pay_channel" to "balance",
                        ))
                    } ?: return@operation
                } catch (refusal: WhxinnaApiException) {
                    if (refusal.refused) forgetRefusedStart(mark)
                    throw refusal
                }
                // A minimal create response supplies only a lookup key. No inferred status.
                check(created.orderId.matches(waterOrderId) && created.deviceId == device &&
                    created.netType == network && created.reportedType in setOf("", "bath") &&
                    created.bleStartCmd.isBlank())
                val identified = mark.copy(order = created.orderId)
                withContext(NonCancellable) { journal.replace(mark, identified) }
                unknown(identified)
                bill(identified)
            }
        } finally { mutex.unlock() }
    }

    override suspend fun end(use: BathUse, foreground: () -> Boolean) {
        if (!mutex.tryLock()) return
        try {
            val ticket = generation
            val mark = shown ?: return
            if (!use.canEnd || mutable.value.use !== use || !permitted(ticket, foreground)) return
            operation(BathWork.ENDING) {
                check(journal.read() == mark && mark.order.isNotEmpty() && use.deviceId == mark.device)
                if (!bill(mark, manual = true).canEnd || !permitted(ticket, foreground)) return@operation
                val active = read(BathStep.ORDERS) { getStaffConsuming() }.singleOrNull()
                if (active == null || !active.matches(mark) || !active.isConsuming) {
                    unknown(mark)
                    failed(BathProblem.UNCONFIRMED)
                    return@operation
                }
                if (!permitted(ticket, foreground)) return@operation
                val stopping = mark.copy(stops = mark.stops + 1)
                try {
                    dispatch(BathStep.END, mark, stopping, ticket, foreground) {
                        remoteEndConsumeOrder(mark.order, mark.device)
                    } ?: return@operation
                } catch (refusal: WhxinnaApiException) {
                    if (refusal.refused) {
                        // The water is still running and still billed. Offer the stop button again.
                        withContext(NonCancellable) { journal.replace(stopping, mark) }
                        bill(mark, manual = true)
                        access.waterStep = BathStep.END
                    }
                    throw refusal
                }
                // Never treat the end acknowledgement, or an empty active list, as settlement.
                bill(stopping)
            }
        } finally { mutex.unlock() }
    }

    private companion object { const val QUOTE_TTL = 90_000L }
}
