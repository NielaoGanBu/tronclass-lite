package top.nyqking.wallet

import com.whxinna.kmp.model.WhxinnaSession
import com.whxinna.kmp.network.WhxinnaApi
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WhxinnaWalletAccessTest {
    private class MemoryStore(var session: WhxinnaSession? = null) : WhxinnaSessionPersistence {
        override fun read(): WhxinnaSession? = session
        override fun write(session: WhxinnaSession) { this.session = session }
        override fun clear() { session = null }
    }

    private val connectedData = """
        {"platform_token":"platform-token","user_info":{"id":"u1","phone":"13800138000","name":"同学",
        "staff_id":"s1","identity_code":"ID7788","staff_groupid":"2"},"project_info":{
        "server_addr":"https://school.example","project_id":"p1","projectname":"测试校区",
        "server_appid":"app1","server_id":"sid1","session_secret":"project-secret"}}
    """.trimIndent()

    private fun envelope(data: String) = """{"result":true,"msg":"","data":$data}"""

    private fun api(block: (String, String) -> String): WhxinnaApi {
        return apiDetailed { path, query -> HttpStatusCode.OK to block(path, query) }
    }

    private fun apiDetailed(block: suspend (String, String) -> Pair<HttpStatusCode, String>): WhxinnaApi {
        val engine = MockEngine { request ->
            val path = request.url.encodedPath
            val query = request.url.encodedQuery
            val (status, content) = block(path, query)
            respond(
                content = content,
                status = status,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        return WhxinnaApi(HttpClient(engine))
    }

    private fun walletEnvelope(balance: Int = 1_500) = envelope(
        """{"balance_fen":$balance,"gift_balance_fen":0,"total_balance_fen":$balance}""",
    )

    private val quotaEnvelope = envelope(
        """{"rows":[{"id":"q20","quota":20.0,"gift":1.0,"label":"二十元"}]}""",
    )

    @Test fun bathCodesAreDataNotNavigation() {
        val id = "DEV-123456"
        for (text in listOf(id, "https://zhuli.whxinna.com/?device_id=$id",
            "https://uc-zhuli.whxinna.com/#/bath?deviceId=$id", "https://zhuli.whxinna.com/device/$id",
            """{"deviceId":"$id"}""")) {
            assertEquals(id, BathReference.parse(text)?.value)
        }
        assertEquals("12:34:56:AB:CD:EF", BathReference.parse("https://zhuli.whxinna.com/?mac=123456abcdef")?.value)
        for (invalid in listOf("https://whxinna.com.example/device/$id", "javascript:alert(1)",
            "https://zhuli.whxinna.com/?deviceId=$id&mac=123456abcdef", "https://other.example/?id=123",
            "https://zhuli.whxinna.com/?deviceId=123%0A456", "x".repeat(4096))) {
            assertNull(BathReference.parse(invalid))
        }
    }

    @Test fun deviceLookupOnlyReadsTheExpectedDeviceAndDoesNotForwardOtherFields() = runBlocking {
        val calls = mutableListOf<String>()
        val api = api { path, query ->
            calls += path
            assertFalse(query.contains("not-forwarded"))
            when (path) {
                "/webapi/oauth/login" -> envelope(connectedData)
                "/webapi/v1/device/get_by_id" -> envelope("""{"device_id":"1001","device_name":"示例淋浴","room_name":"01"}""")
                else -> error("unexpected operation")
            }
        }
        val access = WhxinnaWalletAccess("test", api, MemoryStore())
        try {
            access.acceptAuthCode("test")
            val owner = (access.login.value as WalletLogin.Connected).owner
            val ref = checkNotNull(BathReference.parse("https://zhuli.whxinna.com/?deviceId=1001&token=not-forwarded"))
            assertEquals("示例淋浴", access.findBathDevice(owner, ref).name)
            assertTrue(runCatching { access.findBathDevice(owner.copy(project = "wrong"), ref) }.isFailure)
            assertTrue(runCatching { access.findBathDevice(owner, checkNotNull(BathReference.parse("7777"))) }.isFailure)
            assertEquals(listOf("/webapi/oauth/login", "/webapi/v1/device/get_by_id", "/webapi/v1/device/get_by_id"), calls)
        } finally { access.close() }
    }

    @Test fun passwordLoginSupportsChallengeAndRestoresWallet() = runBlocking {
        val store = MemoryStore()
        var attempts = 0
        val api = api { path, _ ->
            when (path) {
                "/webapi/users/login" -> if (++attempts == 1)
                    """{"result":false,"msg":"请填写验证码","err_msg":"captcha"}""" else envelope(connectedData)
                "/webapi/users/get_login_code" -> envelope("""{"code_img":"image-fixture"}""")
                "/webapi/v1/staff/wallet" -> walletEnvelope(3550)
                else -> error("unexpected network request")
            }
        }
        val access = WhxinnaWalletAccess("user", api, store)
        try {
            assertEquals(PasswordResult.REJECTED, access.loginWithPassword("bad", "test", ""))
            assertEquals(0, attempts)
            assertEquals(PasswordResult.CAPTCHA, access.loginWithPassword("13800138000", "test", ""))
            assertEquals(WalletLogin.SignedOut, access.login.value)
            assertNull(store.read())
            assertEquals("image-fixture", access.loginCaptcha("13800138000"))
            assertEquals(PasswordResult.CONNECTED, access.loginWithPassword("13800138000", "test", "example"))
            val owner = (access.login.value as WalletLogin.Connected).owner
            assertEquals(3550L, access.balance(owner).availableFen)
            assertTrue(store.read()?.isLoggedIn == true)
            assertEquals(2, attempts)
        } finally { access.close() }
    }

    @Test fun wrongPasswordIsNotRetriedOrLogged() = runBlocking {
        val store = MemoryStore()
        var attempts = 0
        val api = api { _, _ ->
            attempts++
            """{"result":false,"msg":"wrong test-value","err_msg":"bad_password"}"""
        }
        val log = mutableListOf<String>()
        api.debugLogger = { log.add(it) }
        val access = WhxinnaWalletAccess("user", api, store)
        try {
            assertEquals(PasswordResult.REJECTED, access.loginWithPassword("13800138000", "test-value", ""))
            assertEquals(1, attempts)
            assertTrue(log.isEmpty())
            assertNull(store.read())
            assertEquals(WalletLogin.SignedOut, access.login.value)
        } finally { access.close() }
    }

    @Test fun alipaySessionBalanceFixedOfferCreatePayReceiptAndRestore() = runBlocking {
        var balance = 1_284
        var polls = 0
        val paths = mutableListOf<String>()
        val api = api { path, query ->
            paths += path
            when (path) {
                "/webapi/oauth/login" -> {
                    assertTrue(query.contains("base64_authInfo="))
                    envelope(connectedData)
                }
                "/webapi/v1/staff/wallet" -> {
                    assertTrue(query.contains("user_id=u1"))
                    assertTrue(query.contains("sign="))
                    envelope("""{"balance_fen":$balance,"gift_balance_fen":50,"total_balance_fen":$balance,"frozen_balance_fen":0,"cash_coupon_count":2}""")
                }
                "/webapi/v1/recharge/list_recharge_quota" -> envelope(
                    """{"rows":[{"id":"q20","quota":20.0,"gift":1.0,"label":"二十元"},
                    {"id":"00000000-0000-0000-0000-000000000000","quota":10.0,"is_custom":true}]}"""
                )
                "/webapi/v1/recharge/createorder" -> envelope(
                    """{"order_id":"order-1","out_trade_no":"trade-1","order_content":"INERT-CHECKOUT"}"""
                )
                "/webapi/v1/recharge/get_order_by_out_trade_no" -> {
                    polls++
                    envelope(
                        if (polls == 1) """{"order_id":"order-1","out_trade_no":"trade-1","trade_status":"WAIT_BUYER_PAY"}"""
                        else """{"order_id":"order-1","out_trade_no":"trade-1","trade_status":"TRADE_SUCCESS","recharge_value_fen":2000}"""
                    )
                }
                else -> error("unexpected path $path")
            }
        }
        val store = MemoryStore()
        val access = WhxinnaWalletAccess("school-profile", api, store, now = { 1_000L })
        assertTrue(access.login.value is WalletLogin.SignedOut)
        access.acceptAuthCode("temporary-auth-code")
        val connected = access.login.value as WalletLogin.Connected
        assertEquals("u1", connected.owner.account)
        assertEquals("p1", connected.owner.project)
        assertEquals("测试校区", connected.project.name)
        assertEquals("platform-token", store.session?.platformToken)

        val balanceValue = access.balance(connected.owner)
        assertEquals(1_284L, balanceValue.availableFen)
        assertEquals(50L, balanceValue.details.giftBalanceFen)
        assertEquals(2, balanceValue.details.cashCouponCount)
        val options = access.rechargeOptions(connected.owner, null)!!
        assertEquals(listOf(2_000L, 1_000L), options.quotas.map { it.quotaFen })
        assertTrue(options.quotas.last().isCustom)

        val controller = WalletController(connected.owner, access) { connected.owner }
        var launched: Checkout? = null
        val cashier = Cashier { launched = it; ClientResult.SUBMITTED }
        controller.refresh()
        assertEquals(1_284L, controller.state.value.balance?.availableFen)
        assertEquals(listOf("q20"), controller.state.value.offers.map { it.id })
        controller.pay(controller.state.value.offers.single(), cashier)
        assertEquals("INERT-CHECKOUT", launched?.signedPayload)
        assertEquals(Settlement.PENDING, controller.state.value.settlement)
        balance = 3_284
        controller.checkOrder()
        assertEquals(Settlement.PENDING, controller.state.value.settlement)
        controller.checkOrder()
        assertEquals(Settlement.CREDITED, controller.state.value.settlement)
        assertEquals(3_284L, controller.state.value.balance?.availableFen)
        assertEquals(2, polls)
        assertEquals(1, paths.count { it == "/webapi/v1/recharge/createorder" })

        val restored = WhxinnaWalletAccess("school-profile", api, store, now = { 2_000L })
        assertTrue(restored.login.value is WalletLogin.Connected)
        restored.disconnect()
        assertTrue(restored.login.value is WalletLogin.SignedOut)
        assertNull(store.session)
        api.close()
        restored.close()
    }

    @Test fun firstAlipayLoginCanBindPhoneBySmsThenFinish() = runBlocking {
        var oauth = 0
        val paths = mutableListOf<String>()
        val api = api { path, query ->
            paths += path
            when (path) {
                "/webapi/oauth/login" -> {
                    oauth++
                    if (oauth == 1) """{"result":false,"msg":"授权信息未找到","err_msg":"not_found"}"""
                    else envelope(connectedData)
                }
                "/webapi/oauth/get_auth_code" -> {
                    assertTrue(query.contains("auth_code=temporary-auth-code"))
                    assertTrue(query.contains("phone=13800138000"))
                    envelope("{}")
                }
                "/webapi/oauth/auth_by_code" -> envelope("{}")
                else -> error("unexpected path $path")
            }
        }
        val access = WhxinnaWalletAccess("school-profile", api, MemoryStore())
        access.acceptAuthCode("temporary-auth-code")
        assertEquals(WalletLogin.VerifyPhone, access.login.value)
        access.sendBindCode("13800138000")
        access.bindPhoneByCode("13800138000", "123456", "")
        assertTrue(access.login.value is WalletLogin.Connected)
        assertEquals(2, paths.count { it == "/webapi/oauth/login" })
        assertEquals(listOf("/webapi/oauth/auth_by_code"), paths.filter { it.contains("auth_by") })
        api.close()
    }

    @Test fun firstAlipayLoginCanBindPhoneByPasswordAndDisconnectBeforeFinish() = runBlocking {
        var oauth = 0
        val api = api { path, _ ->
            when (path) {
                "/webapi/oauth/login" -> {
                    oauth++
                    if (oauth == 1) """{"result":false,"msg":"账号未绑定"}""" else envelope(connectedData)
                }
                "/webapi/oauth/auth_by_password" -> envelope("{}")
                else -> error("unexpected path $path")
            }
        }
        val store = MemoryStore()
        val access = WhxinnaWalletAccess("school-profile", api, store)
        access.acceptAuthCode("temporary-auth-code")
        assertEquals(WalletLogin.VerifyPhone, access.login.value)
        access.bindPhoneByPassword("13800138000", "123456")
        assertTrue(access.login.value is WalletLogin.Connected)
        assertTrue(store.session?.isLoggedIn == true)
        access.disconnect()
        assertFalse(store.session?.isLoggedIn == true)
        api.close()
    }

    @Test fun explicitCreateRejectionIsRetryableWithoutOpeningCashier() = runBlocking {
        var creates = 0
        val api = apiDetailed { path, _ ->
            val body = when (path) {
                "/webapi/oauth/login" -> envelope(connectedData)
                "/webapi/v1/staff/wallet" -> walletEnvelope()
                "/webapi/v1/recharge/list_recharge_quota" -> quotaEnvelope
                "/webapi/v1/recharge/createorder" -> {
                    creates++
                    if (creates == 1) {
                        """{"result":false,"msg":"该充值档位暂不可用","err_msg":"quota_unavailable"}"""
                    } else {
                        envelope("""{"order_id":"order-1","out_trade_no":"trade-1","order_content":"INERT-CHECKOUT"}""")
                    }
                }
                else -> error("unexpected path $path")
            }
            HttpStatusCode.OK to body
        }
        val access = WhxinnaWalletAccess("school-profile", api, MemoryStore())
        access.acceptAuthCode("temporary-auth-code")
        val owner = (access.login.value as WalletLogin.Connected).owner
        val controller = WalletController(owner, access) { owner }
        var launches = 0
        val cashier = Cashier { launches++; ClientResult.SUBMITTED }
        controller.refresh()
        val offer = controller.state.value.offers.single()
        controller.pay(offer, cashier)
        assertFalse(controller.state.value.awaitingOrder)
        assertFalse(controller.state.value.unresolved)
        assertEquals(WalletProblem.CREATE, controller.state.value.problem)
        assertEquals(0, launches)

        controller.pay(offer, cashier)
        assertEquals(2, creates)
        assertEquals(1, launches)
        assertEquals(Settlement.PENDING, controller.state.value.settlement)
        assertTrue(controller.state.value.unresolved)
        access.close()
    }

    @Test fun ambiguousHttpCreateFailureKeepsPurchaseOutstandingAndBlocksResubmit() = runBlocking {
        var creates = 0
        val api = apiDetailed { path, _ ->
            when (path) {
                "/webapi/oauth/login" -> HttpStatusCode.OK to envelope(connectedData)
                "/webapi/v1/staff/wallet" -> HttpStatusCode.OK to walletEnvelope()
                "/webapi/v1/recharge/list_recharge_quota" -> HttpStatusCode.OK to quotaEnvelope
                "/webapi/v1/recharge/createorder" -> {
                    creates++
                    // A gateway may return 500 after the merchant accepted the order.
                    HttpStatusCode.InternalServerError to "upstream error"
                }
                else -> error("unexpected path $path")
            }
        }
        val access = WhxinnaWalletAccess("school-profile", api, MemoryStore())
        access.acceptAuthCode("temporary-auth-code")
        val owner = (access.login.value as WalletLogin.Connected).owner
        val controller = WalletController(owner, access) { owner }
        var launches = 0
        val cashier = Cashier { launches++; ClientResult.SUBMITTED }
        controller.refresh()
        val offer = controller.state.value.offers.single()
        controller.pay(offer, cashier)
        assertEquals(1, creates)
        assertEquals(0, launches)
        assertTrue(controller.state.value.awaitingOrder)
        assertTrue(controller.state.value.unresolved)
        assertEquals(WalletProblem.CREATE, controller.state.value.problem)

        controller.pay(offer, cashier)
        controller.checkOrder()
        assertEquals("an ambiguous order must never be resubmitted", 1, creates)
        assertEquals(0, launches)
        assertTrue(controller.state.value.awaitingOrder)
        assertTrue(controller.state.value.unresolved)
        access.close()
    }

    @Test fun timedOutCreateAlsoRemainsOutstanding() = runBlocking {
        var creates = 0
        val api = apiDetailed { path, _ ->
            when (path) {
                "/webapi/oauth/login" -> HttpStatusCode.OK to envelope(connectedData)
                "/webapi/v1/staff/wallet" -> HttpStatusCode.OK to walletEnvelope()
                "/webapi/v1/recharge/list_recharge_quota" -> HttpStatusCode.OK to quotaEnvelope
                "/webapi/v1/recharge/createorder" -> {
                    creates++
                    delay(2_000)
                    HttpStatusCode.OK to envelope(
                        """{"order_id":"late-order","out_trade_no":"late-trade","order_content":"INERT-CHECKOUT"}""",
                    )
                }
                else -> error("unexpected path $path")
            }
        }
        val access = WhxinnaWalletAccess(
            "school-profile", api, MemoryStore(), requestTimeoutMs = 500,
        )
        access.acceptAuthCode("temporary-auth-code")
        val owner = (access.login.value as WalletLogin.Connected).owner
        val controller = WalletController(owner, access) { owner }
        var launches = 0
        val cashier = Cashier { launches++; ClientResult.SUBMITTED }
        controller.refresh()
        val offer = controller.state.value.offers.single()
        controller.pay(offer, cashier)
        assertEquals(1, creates)
        assertEquals(0, launches)
        assertTrue(controller.state.value.awaitingOrder)
        assertTrue(controller.state.value.unresolved)

        controller.pay(offer, cashier)
        assertEquals("a timed-out order must never be resubmitted", 1, creates)
        assertEquals(0, launches)
        access.close()
    }

    @Test fun zeroWalletUsesRelatedAccountBalanceInUpstreamOrder() = runBlocking {
        val paths = mutableListOf<String>()
        val api = apiDetailed { path, query ->
            paths += path
            when (path) {
                "/webapi/oauth/login" -> HttpStatusCode.OK to envelope(connectedData)
                "/webapi/v1/staff/wallet" -> HttpStatusCode.OK to walletEnvelope(balance = 0)
                "/webapi/v1/staff/get_user_related_details" -> {
                    assertTrue(query.contains("id=s1"))
                    HttpStatusCode.OK to envelope("""{"balance_fen":8765,"cash_coupon_count":4}""")
                }
                "/webapi/v1/recharge/list_recharge_quota" -> HttpStatusCode.OK to quotaEnvelope
                else -> error("unexpected balance fallback path $path")
            }
        }
        val access = WhxinnaWalletAccess("school-profile", api, MemoryStore())
        access.acceptAuthCode("temporary-auth-code")
        val owner = (access.login.value as WalletLogin.Connected).owner
        paths.clear()

        val result = access.balance(owner)
        assertEquals(8_765L, result.availableFen)
        assertEquals(8_765L, result.details.balanceFen)
        assertEquals(8_765L, result.details.totalBalanceFen)
        assertEquals(4, result.details.cashCouponCount)
        assertEquals(listOf("/webapi/v1/staff/wallet", "/webapi/v1/staff/get_user_related_details"), paths)
        val controller = WalletController(owner, access) { owner }
        controller.refresh()
        assertEquals(8_765L, controller.state.value.balance?.availableFen)
        assertNull(controller.state.value.problem)
        access.close()
    }

    @Test fun zeroWalletAndRelatedBalanceUseBalancePayMethodBeforeSession() = runBlocking {
        val paths = mutableListOf<String>()
        val api = apiDetailed { path, query ->
            paths += path
            when (path) {
                "/webapi/oauth/login" -> HttpStatusCode.OK to envelope(connectedData)
                "/webapi/v1/staff/wallet" -> HttpStatusCode.OK to walletEnvelope(balance = 0)
                "/webapi/v1/staff/get_user_related_details" ->
                    HttpStatusCode.OK to envelope("""{"balance_fen":0,"cash_coupon_count":0}""")
                "/webapi/v1/staff/query_pay_method" -> {
                    assertTrue(query.contains("source=1"))
                    assertTrue(query.contains("staff_id=s1"))
                    HttpStatusCode.OK to envelope(
                        """{"pay_methods":[{"name":"alipay","pay_channel":2,"balance_fen":9999},
                        {"name":"balance","pay_channel":1,"balance_fen":4321}]}""",
                    )
                }
                else -> error("unexpected balance fallback path $path")
            }
        }
        val access = WhxinnaWalletAccess("school-profile", api, MemoryStore())
        access.acceptAuthCode("temporary-auth-code")
        val owner = (access.login.value as WalletLogin.Connected).owner
        paths.clear()

        val result = access.balance(owner)
        assertEquals(4_321L, result.availableFen)
        assertEquals(
            listOf(
                "/webapi/v1/staff/wallet",
                "/webapi/v1/staff/get_user_related_details",
                "/webapi/v1/staff/query_pay_method",
            ),
            paths,
        )
        access.close()
    }

    @Test fun offlineSessionBalanceIsNotAFreshReading() = runBlocking {
        val session = connectedData.replace("\"staff_id\":\"s1\"", "\"staff_id\":\"s1\",\"balance_fen\":7654")
        val api = apiDetailed { path, _ ->
            if (path == "/webapi/oauth/login") HttpStatusCode.OK to envelope(session)
            else HttpStatusCode.ServiceUnavailable to "offline"
        }
        val access = WhxinnaWalletAccess("school-profile", api, MemoryStore())
        try {
            access.acceptAuthCode("temporary-auth-code")
            val owner = (access.login.value as WalletLogin.Connected).owner
            assertTrue(runCatching { access.balance(owner) }.isFailure)
        } finally { access.close() }
    }

    @Test fun zeroWalletSourcesUsePositiveSessionBalanceAndCouponCount() = runBlocking {
        val paths = mutableListOf<String>()
        val sessionWithBalance = connectedData.replace(
            "\"staff_id\":\"s1\"",
            "\"staff_id\":\"s1\",\"balance_fen\":7654,\"cash_coupon_count\":3",
        )
        val api = apiDetailed { path, _ ->
            paths += path
            when (path) {
                "/webapi/oauth/login" -> HttpStatusCode.OK to envelope(sessionWithBalance)
                "/webapi/v1/staff/wallet" -> HttpStatusCode.OK to walletEnvelope(balance = 0)
                "/webapi/v1/staff/get_user_related_details" ->
                    HttpStatusCode.OK to envelope("""{"balance_fen":0}""")
                "/webapi/v1/staff/query_pay_method" -> HttpStatusCode.OK to envelope("""{"pay_methods":[]}""")
                else -> error("unexpected balance fallback path $path")
            }
        }
        val access = WhxinnaWalletAccess("school-profile", api, MemoryStore())
        access.acceptAuthCode("temporary-auth-code")
        val owner = (access.login.value as WalletLogin.Connected).owner
        paths.clear()

        val result = access.balance(owner)
        assertEquals(7_654L, result.availableFen)
        assertEquals(3, result.details.cashCouponCount)
        assertEquals(
            listOf(
                "/webapi/v1/staff/wallet",
                "/webapi/v1/staff/get_user_related_details",
                "/webapi/v1/staff/query_pay_method",
            ),
            paths,
        )
        access.close()
    }

    @Test fun failedWalletStillUsesPositiveRelatedFallback() = runBlocking {
        val api = apiDetailed { path, _ ->
            when (path) {
                "/webapi/oauth/login" -> HttpStatusCode.OK to envelope(connectedData)
                "/webapi/v1/staff/wallet" -> HttpStatusCode.InternalServerError to "upstream error"
                "/webapi/v1/staff/get_user_related_details" ->
                    HttpStatusCode.OK to envelope("""{"balance_fen":2222}""")
                else -> error("unexpected balance fallback path $path")
            }
        }
        val access = WhxinnaWalletAccess("school-profile", api, MemoryStore())
        access.acceptAuthCode("temporary-auth-code")
        val owner = (access.login.value as WalletLogin.Connected).owner

        assertEquals(2_222L, access.balance(owner).availableFen)
        access.close()
    }

    @Test fun explicitZeroFromEverySourceStaysConfirmedZero() = runBlocking {
        val api = apiDetailed { path, _ ->
            when (path) {
                "/webapi/oauth/login" -> HttpStatusCode.OK to envelope(connectedData)
                "/webapi/v1/staff/wallet" -> HttpStatusCode.OK to walletEnvelope(balance = 0)
                "/webapi/v1/staff/get_user_related_details" ->
                    HttpStatusCode.OK to envelope("""{"balance_fen":0}""")
                "/webapi/v1/staff/query_pay_method" -> HttpStatusCode.OK to envelope(
                    """{"pay_methods":[{"name":"balance","pay_channel":1,"balance_fen":0}]}""",
                )
                else -> error("unexpected balance fallback path $path")
            }
        }
        val access = WhxinnaWalletAccess("school-profile", api, MemoryStore())
        access.acceptAuthCode("temporary-auth-code")
        val owner = (access.login.value as WalletLogin.Connected).owner

        assertEquals(0L, access.balance(owner).availableFen)
        access.close()
    }

    @Test fun failedPrimaryAndFailedFallbacksRemainUnavailableInsteadOfZero() = runBlocking {
        val api = apiDetailed { path, _ ->
            when (path) {
                "/webapi/oauth/login" -> HttpStatusCode.OK to envelope(connectedData)
                "/webapi/v1/staff/wallet",
                "/webapi/v1/staff/get_user_related_details",
                "/webapi/v1/staff/query_pay_method" -> HttpStatusCode.InternalServerError to "upstream error"
                "/webapi/v1/recharge/list_recharge_quota" -> HttpStatusCode.OK to quotaEnvelope
                else -> error("unexpected balance fallback path $path")
            }
        }
        val access = WhxinnaWalletAccess("school-profile", api, MemoryStore())
        access.acceptAuthCode("temporary-auth-code")
        val owner = (access.login.value as WalletLogin.Connected).owner

        assertTrue(runCatching { access.balance(owner) }.isFailure)
        val controller = WalletController(owner, access) { owner }
        controller.refresh()
        assertNull(controller.state.value.balance)
        assertEquals(WalletProblem.BALANCE, controller.state.value.problem)
        access.close()
    }
}
