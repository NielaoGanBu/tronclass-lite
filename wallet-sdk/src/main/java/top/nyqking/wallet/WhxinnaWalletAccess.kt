/*
 * The real Whxinna (住理) account, balance and recharge protocol is adapted from
 * KazemiyaMione/whxinna-kmp @ 03050abd (MIT, Copyright (c) 2026 KazemiyaMione).
 * See assets/whxinna-kmp-LICENSE.txt and assets/whxinna-kmp-DISCLAIMER.md.
 */
package top.nyqking.wallet

import android.app.Activity
import android.content.Context
import android.os.Build
import com.whxinna.kmp.model.DeviceInfo
import com.whxinna.kmp.model.PayMethodItem
import com.whxinna.kmp.model.ProjectInfo
import com.whxinna.kmp.model.UserRelatedDetails
import com.whxinna.kmp.model.WhxinnaApiException
import com.whxinna.kmp.model.WhxinnaSession
import com.whxinna.kmp.network.WhxinnaApi
import java.util.Locale
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeout

/**
 * In-app Whxinna provider. It owns the upstream signed protocol and presents it through the same
 * WalletAccess boundary as the rest of the campus UI. Nothing is sent to a new third-party server:
 * requests go directly to pm.whxinna.com and the project server returned by that platform.
 */
class WhxinnaWalletAccess internal constructor(
    override val profile: String,
    private val createApi: () -> WhxinnaApi,
    private val store: WhxinnaSessionPersistence,
    private val authorize: AuthorizationLauncher = AuthorizationLauncher { _, _ -> error("未配置支付宝授权") },
    private val deviceModel: String = "Android",
    private val systemVersion: String = "14",
    private val now: () -> Long = System::currentTimeMillis,
    private val requestTimeoutMs: Long = REQUEST_TIMEOUT_MS,
    private val deviceTimeoutMs: Long = DEVICE_TIMEOUT_MS,
) : WalletAccess, PhoneBindingAccess, PasswordLoginAccess, BathWaterAccess {
    private var water: WhxinnaBathControl? = null
    private var apiInstance: WhxinnaApi? = null
    private val api: WhxinnaApi get() = apiInstance ?: createApi().also { apiInstance = it }

    constructor(context: Context, profile: String) : this(
        profile = profile,
        createApi = { WhxinnaApi() },
        store = WhxinnaSessionStore(context.applicationContext, profile),
        authorize = AlipayAuthorizer,
        deviceModel = Build.MODEL ?: "Android",
        systemVersion = Build.VERSION.RELEASE ?: "14",
        now = System::currentTimeMillis,
    )

    internal constructor(
        profile: String,
        api: WhxinnaApi,
        store: WhxinnaSessionPersistence,
        authorize: AuthorizationLauncher = AuthorizationLauncher { _, _ -> error("未配置支付宝授权") },
        deviceModel: String = "Android",
        systemVersion: String = "14",
        now: () -> Long = System::currentTimeMillis,
        requestTimeoutMs: Long = REQUEST_TIMEOUT_MS,
    ) : this(profile, { api }, store, authorize, deviceModel, systemVersion, now, requestTimeoutMs, requestTimeoutMs)

    private val _login = MutableStateFlow<WalletLogin>(WalletLogin.SignedOut)
    override val login: StateFlow<WalletLogin> = _login.asStateFlow()
    override val supportsInAppRecharge: Boolean = true
    private var pendingAuthCode: String = ""

    init {
        val saved = store.read()
        if (saved?.isLoggedIn == true && saved.hasProject) {
            api.updateSession(saved)
            connected(saved)
        } else if (saved != null) {
            store.clear()
        }
    }

    fun close() {
        water?.leave()
        water = null
        apiInstance?.close()
        apiInstance = null
    }

    /** Exchange a temporary Alipay auth_code with the Whxinna platform and enter the next step. */
    internal suspend fun acceptAuthCode(authCode: String) {
        try {
            val session = call {
                oauthLogin(
                    authCode = authCode,
                    oauthType = "alipay_app",
                    deviceModel = deviceModel,
                    systemVersion = systemVersion,
                )
            }
            pendingAuthCode = ""
            adopt(session)
        } catch (e: WhxinnaApiException) {
            if (isUnboundAccount(e)) {
                pendingAuthCode = authCode
                _login.value = WalletLogin.VerifyPhone
                return
            }
            throw e
        }
    }

    override suspend fun loginWithPassword(
        phone: String, password: String, captcha: String,
    ): PasswordResult {
        check(_login.value == WalletLogin.SignedOut)
        val number = phone.trim()
        if (!number.matches(Regex("1[0-9]{10}")) || password.isBlank()) return PasswordResult.REJECTED
        pendingAuthCode = ""
        return try {
            val result = call {
                login(number, password, captcha.trim(), deviceModel, systemVersion)
            }
            currentCoroutineContext().ensureActive()
            check(_login.value == WalletLogin.SignedOut)
            adopt(result)
            PasswordResult.CONNECTED
        } catch (e: WhxinnaApiException) {
            val reason = e.errMsg + " " + e.message
            when {
                e.httpStatus >= 500 -> PasswordResult.NETWORK
                reason.contains("验证码") || reason.contains("图形验证") ||
                    reason.contains("captcha", true) || reason.contains("verify_code", true) ||
                    reason.contains("login_code", true) || reason.contains("验证码错误") -> PasswordResult.CAPTCHA
                else -> PasswordResult.REJECTED
            }
        } catch (_: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            PasswordResult.NETWORK
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            PasswordResult.NETWORK
        }
    }

    override suspend fun loginCaptcha(phone: String): String {
        check(_login.value == WalletLogin.SignedOut)
        require(phone.matches(Regex("1[0-9]{10}")))
        return call { getLoginCode(phone) }
    }

    override suspend fun signIn(activity: Activity) {
        val authInfo = call { getAlipayAuthInfo() }
        check(authInfo.isNotBlank()) { "服务器未返回支付宝授权参数" }
        val result = authorize.authorize(activity, authInfo)
        check(result.success && result.authCode.isNotBlank()) {
            result.memo.ifBlank { "支付宝授权取消或失败" }
        }
        acceptAuthCode(result.authCode)
    }

    /** Phone binding is rendered inside the campus sheet; the legacy Activity entry stays unused. */
    override suspend fun verifyPhone(activity: Activity) {
        error("请填写手机号和验证码完成住理绑定")
    }

    override suspend fun sendBindCode(phone: String) {
        val code = pendingAuthCode
        check(code.isNotBlank()) { "支付宝授权已失效，请重新登录" }
        call { getOauthBindCode(phone = phone.trim(), authCode = code, oauthType = "alipay_app") }
    }

    override suspend fun bindPhoneByCode(phone: String, smsCode: String, password: String) {
        val code = pendingAuthCode
        check(code.isNotBlank()) { "支付宝授权已失效，请重新登录" }
        call {
            authBindPhoneByCode(
                phone = phone.trim(),
                smsCode = smsCode.trim(),
                authCode = code,
                password = password.trim(),
                oauthType = "alipay_app",
                deviceModel = deviceModel,
                systemVersion = systemVersion,
            )
        }
        acceptAuthCode(code)
    }

    override suspend fun bindPhoneByPassword(phone: String, password: String) {
        val code = pendingAuthCode
        check(code.isNotBlank()) { "支付宝授权已失效，请重新登录" }
        call {
            authBindPhoneByPassword(
                phone = phone.trim(),
                password = password.trim(),
                authCode = code,
                oauthType = "alipay_app",
                deviceModel = deviceModel,
                systemVersion = systemVersion,
            )
        }
        acceptAuthCode(code)
    }

    override suspend fun bindProject(projectId: String) {
        val current = api.currentSession() ?: error("住理登录已失效，请重新登录")
        val choice = (_login.value as? WalletLogin.ChooseProject)?.choices?.firstOrNull { it.id == projectId }
        val updated = call { bindProject(phone = current.userInfo.phone, projectId = projectId) }
        pair(updated, choice)
    }

    override fun waterFor(login: WalletLogin.Connected): BathControl {
        return water?.takeIf { it.login === login } ?: WhxinnaBathControl(
            this, login, store, now,
        ).also { water = it }
    }

    internal fun connectedTo(login: WalletLogin.Connected): Boolean =
        _login.value === login && apiInstance != null && currentOwner() == login.owner

    /** The stage of the latest water request. The controller serializes its requests. */
    @Volatile internal var waterStep: BathStep? = null

    internal suspend fun <T> waterCall(
        login: WalletLogin.Connected, step: BathStep, request: suspend WhxinnaApi.() -> T,
    ): T {
        currentCoroutineContext().ensureActive()
        if (!connectedTo(login)) throw WalletOwnerMismatch()
        waterStep = step
        // These three wait for the shower controller itself, not just for the service.
        val device = step == BathStep.PROBE || step == BathStep.CREATE || step == BathStep.END
        val result = call(if (device) deviceTimeoutMs else requestTimeoutMs, request)
        currentCoroutineContext().ensureActive()
        if (!connectedTo(login)) throw WalletOwnerMismatch()
        return result
    }

    internal suspend fun lookupWaterDevice(login: WalletLogin.Connected, reference: BathReference): DeviceInfo {
        val device = waterCall(login, BathStep.DEVICE) {
            if (reference.mac) getDeviceByMac(reference.value) else getDeviceById(reference.value)
        }
        require(device.deviceId.matches(Regex("[A-Za-z0-9_-]{1,64}")))
        if (reference.mac) {
            require(device.bleMac.replace(":", "").replace("-", "").equals(reference.value.replace(":", ""), true))
        } else require(device.deviceId == reference.value)
        return device
    }

    override suspend fun findBathDevice(owner: WalletId, reference: BathReference): BathDevice {
        val login = _login.value as? WalletLogin.Connected ?: throw WalletOwnerMismatch()
        if (login.owner != owner) throw WalletOwnerMismatch()
        return describe(lookupWaterDevice(login, reference))
    }

    internal fun describe(device: DeviceInfo): BathDevice {
        fun clean(value: String) = value.filterNot(Char::isISOControl).trim().take(80)
        return BathDevice(device.deviceId, clean(device.deviceName).ifBlank { "水控设备" },
            listOf(device.buildingName, device.floorName, device.roomName)
                .map(::clean).filter(String::isNotBlank).joinToString(" · "),
            when (device.waterProblem()) {
                BathProblem.BUSY -> "上次显示繁忙，确认时重查"
                BathProblem.OFFLINE -> "上次显示离线，确认时重查"
                BathProblem.INCOMPLETE_STATUS -> "确认时查询实时状态"
                BathProblem.UNAVAILABLE -> "状态异常"
                BathProblem.REPAIR -> "维修"
                else -> device.statusText
            })
    }

    override fun savedBathId(owner: WalletId): String? {
        if (currentOwner() != owner) return null
        return store.readDevice(owner)
    }

    override fun saveBathDevice(owner: WalletId, device: BathDevice?) {
        verifyOwner(owner)
        store.writeDevice(owner, device?.id)
    }

    override suspend fun disconnect() {
        invalidate()
    }

    override suspend fun balance(owner: WalletId): Balance {
        verifyOwner(owner)
        var failure: Throwable? = null
        val wallet = try {
            call { queryStaffWallet() }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            failure = e
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e
            null
        }

        // The upstream account summary does not trust staff/wallet alone. On real accounts that
        // endpoint may return an all-zero WalletInfo while a related account view carries the
        // spendable balance. Keep the upstream effectiveBalanceFen fallback order and only stop
        // when a positive amount is found; an explicit zero from every successful source stays 0.
        var available = wallet?.effectiveTotalFen?.toLong()?.takeIf { it > 0L }
        var related: UserRelatedDetails? = null
        var methods: List<PayMethodItem> = emptyList()
        if (available == null) {
            related = bestEffort { call { getUserRelatedDetails() } }
            available = related?.balanceFen?.toLong()?.takeIf { it > 0L }
        }
        if (available == null) {
            methods = bestEffort {
                call { queryPayMethods(deviceId = "", consumeType = "bath") }
            }.orEmpty()
            available = methods.firstOrNull { it.effectivePayChannel == "balance" }
                ?.balanceFen?.toLong()?.takeIf { it > 0L }
        }
        val session = api.currentSession()
        // Never timestamp the login snapshot as fresh if all live reads failed.
        if (available == null && (wallet != null || related != null || methods.isNotEmpty())) {
            available = session?.userInfo?.balanceFen?.toLong()?.takeIf { it > 0L }
        }
        if (available == null && wallet == null) {
            // A failed primary query with no positive fallback is an error, not a confirmed zero.
            throw failure ?: IllegalStateException("未取得住理余额")
        }
        val effective = available ?: 0L
        val couponCount = listOfNotNull(
            wallet?.cashCouponCount?.takeIf { it > 0 },
            related?.cashCouponCount?.takeIf { it > 0 },
            session?.userInfo?.cashCouponCount?.takeIf { it > 0 },
        ).firstOrNull() ?: wallet?.cashCouponCount ?: related?.cashCouponCount
            ?: session?.userInfo?.cashCouponCount ?: 0
        return Balance(
            owner = owner,
            // Gift, frozen and coupon values stay separate from the spendable balance.
            availableFen = effective,
            details = WalletInfo(
                balanceFen = effective,
                giftBalanceFen = wallet?.giftBalanceFen?.toLong(),
                totalBalanceFen = effective,
                frozenBalanceFen = wallet?.frozenBalanceFen?.toLong(),
                cashCouponCount = couponCount,
            ),
            observedAtMillis = now(),
        )
    }

    override suspend fun rechargeOptions(owner: WalletId, requestId: String?): RechargeOptions? {
        verifyOwner(owner)
        val raw = call { listRechargeQuotas() }
        return RechargeOptions(
            owner = owner,
            quotas = raw.map { quota ->
                RechargeQuotaItem(
                    id = quota.id,
                    quotaFen = yuanToFen(quota.quotaYuan),
                    giftFen = yuanToFen(quota.giftYuan),
                    label = quota.label,
                    isCustom = quota.isCustom,
                )
            },
            // Whxinna has no idempotent create or recharge-order recovery endpoint. A checkout can
            // only become pending after the server returned its out_trade_no in this process.
            pending = null,
        )
    }

    override suspend fun create(purchase: Purchase): Checkout {
        verifyOwner(purchase.owner)
        val result = try {
            call {
                createRechargeOrder(
                    moneyYuan = purchase.amountFen / 100.0,
                    rechargeMethod = "alipay",
                    quotaId = purchase.quotaId,
                    staffId = api.currentSession()?.userInfo?.effectiveStaffId.orEmpty(),
                )
            }
        } catch (e: WhxinnaApiException) {
            // Only an explicit business rejection proves that no order was created. HTTP errors,
            // signed-envelope failures, malformed responses, transport failures and timeouts are
            // ambiguous: keep the purchase outstanding and require reconciliation before retrying.
            if (e.httpStatus == 200 && !e.requiresLogout) {
                throw CheckoutUnavailable(e.message, e)
            }
            throw e
        }
        // Once createorder returned an identifiable result, a blank or malformed payload is not
        // proof that no order exists. These ordinary failures therefore keep the purchase
        // outstanding in Wallet instead of becoming a retryable CheckoutUnavailable.
        check(result.orderContent.isNotBlank()) { "服务器未返回支付宝支付参数" }
        val id = result.orderId.ifBlank { result.outTradeNo }
        val tradeNo = result.outTradeNo.ifBlank { result.orderId }
        if (id.isBlank() || tradeNo.isBlank()) throw CheckoutUnavailable("服务器未返回充值订单号")
        return Checkout(Order(purchase, id, tradeNo, "CNY"), result.orderContent)
    }

    override suspend fun receipt(order: Order): Receipt {
        verifyOwner(order.purchase.owner)
        val status = try {
            call {
                getRechargeOrderByOutTradeNo(
                    outTradeNo = order.tradeNo,
                    staffId = api.currentSession()?.userInfo?.effectiveStaffId.orEmpty(),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The upstream page keeps polling after a read failure. A network glitch is not a
            // payment result; a later poll or the manual "核对订单" action queries the same order.
            return Receipt(order, Settlement.PENDING)
        }
        if (status.outTradeNo.isNotBlank() && status.outTradeNo != order.tradeNo) {
            return Receipt(order, Settlement.PENDING)
        }
        val state = when (status.tradeStatus.trim().lowercase(Locale.ROOT)) {
            "trade_success", "payed" -> {
                if (status.rechargeValueFen > 0 && status.rechargeValueFen.toLong() != order.purchase.amountFen) {
                    return Receipt(order, Settlement.PENDING)
                }
                return Receipt(order, Settlement.CREDITED, ledgerId = "alipay:${order.tradeNo}")
            }
            "trade_closed" -> Settlement.CLOSED
            else -> Settlement.PENDING
        }
        return Receipt(order, state)
    }

    private suspend fun adopt(session: WhxinnaSession) {
        check(session.isLoggedIn) { "住理登录未返回令牌" }
        if (session.hasProject) {
            pair(session, null)
            return
        }
        val projects = call { listProjects() }.map {
            ProjectItem(
                id = it.id,
                name = it.name.ifBlank { it.address }.ifBlank { "项目 ${it.id}" },
                address = it.address,
                areaName = it.areaName,
            )
        }
        _login.value = WalletLogin.ChooseProject(projects)
    }

    private fun pair(session: WhxinnaSession, choice: ProjectItem?) {
        val project = projectOf(session).let { determined ->
            if (choice != null && choice.id == determined.id && determined.name == FALLBACK_PROJECT) choice else determined
        }
        store.write(session)
        _login.value = WalletLogin.Connected(ownerOf(session, project), project)
    }

    private fun connected(session: WhxinnaSession) {
        val project = projectOf(session)
        _login.value = WalletLogin.Connected(ownerOf(session, project), project)
    }

    private fun projectOf(session: WhxinnaSession): ProjectItem {
        val info = session.projectInfo
        val id = info.projectId.ifBlank { info.serverId }.ifBlank { info.serverAppid }
            .ifBlank { info.effectiveServerAddr }.ifBlank { "zhuli-project" }
        return ProjectItem(
            id = id,
            name = info.projectName.ifBlank { FALLBACK_PROJECT },
            address = info.address,
        )
    }

    private fun ownerOf(session: WhxinnaSession, project: ProjectItem) = WalletId(
        account = session.userInfo.id.ifBlank { session.userInfo.effectiveStaffId }.ifBlank { "whxinna-account" },
        project = project.id,
        wallet = session.userInfo.effectiveStaffId.ifBlank { session.userInfo.id }.ifBlank { "whxinna-wallet" },
        merchant = session.projectInfo.serverAppid.ifBlank { session.projectInfo.serverId }.ifBlank { "whxinna-merchant" },
    )

    private fun currentOwner(): WalletId? = api.currentSession()?.takeIf { it.isLoggedIn && it.hasProject }?.let {
        ownerOf(it, projectOf(it))
    }

    private fun verifyOwner(owner: WalletId) {
        if (currentOwner() != owner) throw WalletOwnerMismatch()
    }

    private suspend fun <T> call(block: suspend WhxinnaApi.() -> T): T = call(requestTimeoutMs, block)

    private suspend fun <T> call(timeoutMs: Long, block: suspend WhxinnaApi.() -> T): T {
        val active = api.currentSession()
        try {
            return withTimeout(timeoutMs) { api.block() }
        } catch (e: WhxinnaApiException) {
            if (e.requiresLogout && apiInstance?.currentSession() === active) invalidate()
            throw e
        }
    }

    private suspend fun <T> bestEffort(block: suspend () -> T): T? = try {
        block()
    } catch (e: TimeoutCancellationException) {
        currentCoroutineContext().ensureActive()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun invalidate() {
        water?.leave()
        water = null
        pendingAuthCode = ""
        store.clear()
        api.updateSession(null)
        _login.value = WalletLogin.SignedOut
    }

    private fun isUnboundAccount(e: WhxinnaApiException): Boolean {
        val msg = e.message
        val err = e.errMsg
        return msg.contains("授权信息未找到") ||
            msg.contains("openid错误", ignoreCase = true) ||
            msg.contains("未绑定") ||
            err.contains("not_found", ignoreCase = true) ||
            err.contains("openid", ignoreCase = true) ||
            err.contains("unbind", ignoreCase = true)
    }

    private fun yuanToFen(value: Double): Long {
        if (!value.isFinite() || value < 0.0 || value > 9_999_999.99) return -1L
        return (value * 100.0).roundToLong()
    }

    private companion object {
        private const val REQUEST_TIMEOUT_MS = 15_000L
        private const val DEVICE_TIMEOUT_MS = 30_000L
        const val FALLBACK_PROJECT = "住理生活"
    }
}
