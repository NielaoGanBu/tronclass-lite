package top.nyqking.wallet

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class BathGuardTest {
    private suspend fun BathFixture.blocked() {
        control.inspect(ref)
        val preview = state.preview
        assertFalse(preview?.ready == true)
        if (preview != null) control.start(preview) { true }
        assertEquals(0, starts)
        assertEquals(0, ends)
        assertFalse("collect_gprs_device_status" in calls)
    }

    @Test fun requireSpecificDeviceTypeScopeAndExplicitAvailability() = bathTest {
        val good = device
        for (bad in listOf(
            good.replace(deviceId, "other1"),
            good.replace("campus", "other"),
            good.replace(""""project_id":"campus",""", ""),
            good.replace("bath", "washer"),
            good.replace(""""status":1""", """"status":3"""),
            good.replace(""""status":1""", """"status":6"""),
            good.replace(""""status":1""", """"status":0"""),
            good.replace(""""consume_status":1""", """"consume_status":2"""),
            good.replace(""""appointment_status":1""", """"appointment_status":2"""),
            good.replace(""""repair_status":0""", """"repair_status":2"""),
            good.replace(""""appointment_status":1,""", ""),
            good.replace(""""repair_status":0""", """"repair_status":false"""),
            good.replace(""""net_type":1""", """"net_type":4"""),
            good.replace(""""net_type":1""", """"net_type":99"""),
            good.replace(""""net_type":1""", """"net_type":1,"primary_consume_net_type":4"""),
            good.replace(""""net_type":1,""", ""),
        )) {
            device = bad
            blocked()
        }
        assertFalse("get" in calls)
    }

    @Test fun unverifiableOrAmbiguousTariffsNeverBecomeFreeOrImplicit() = bathTest {
        val good = price
        for (bad in listOf(
            good.replace(deviceId, "different1"), "[$good,$good]", "{}",
            good.replace("元/升", ""), good.replace("元/升", "未知"),
            good.replace(":6,", ":-1,"), good.replace(":6,", ":0,"), good.replace(":6,", ":0.7,"),
            good.replace(""""pre_deduct_fen":300,""", ""), good.replace(":200}", ":null}"),
            good.replace(""""unit_price_fen":6""", """"unit_price_fen":6,"price":15"""),
        )) {
            price = bad
            blocked()
        }
        assertFalse("query_pay_method" in calls)
    }

    @Test fun dualModeNeedsAnExplicitNonBluetoothNetwork() = bathTest {
        device = device.replace(""""net_type":1""",
            """"net_type":4,"primary_consume_net_type":4,"net_module":"4,1"""")
        begin()
        assertEquals(1, starts)
        assertTrue(state.use!!.canEnd)
        assertTrue(calls.none { it.contains("ble") })
    }

    @Test fun noImplicitCardWithholdHiddenOrStaleBalancePayments() = bathTest {
        val good = methods
        for (bad in listOf(
            good.replace("balance", "card"), good.replace(""""is_hidden":false""", """"is_hidden":true"""),
            good.replace("6.25", "0"), good.replace("6.25", "2.99"),
            good.replace("6.25", "1.234"), good.replace("6.25", "null"),
            good.replace(""""consume_mode":0,""", ""),
            good.replace(""""consume_mode":0""", """"consume_mode":5"""),
            good.replace(""""consume_mode":0""", """"consume_mode":0,"enabled":0"""),
            good.replace(""""consume_mode":0""", """"consume_mode":0,"balance_fen":999"""),
            good.replace(""""consume_mode":0""", """"consume_mode":0,"is_hidden":1"""),
            good.replace(""""balance":6.25""", """"balance":6.25,"enabled":false"""),
            good.replace(""""consume_mode":0""", """"consume_mode":0,"pay_channel":2"""),
            good.replace(""""consume_mode":0""", """"consume_mode":0,"card_no":"example""""),
            good.replace(""""consume_mode":0""", """"consume_mode":0,"device_id":"different1""""),
            """[{"name":"balance","balance_fen":900,"consume_mode":0},{"name":"balance","balance_fen":900,"consume_mode":0}]""",
        )) {
            methods = bad
            blocked()
        }
        methods = good
        pending = """{"orders":[{"order_id":"pending"}]}"""
        blocked()
        assertEquals(BathProblem.PENDING_PAY, state.preview?.block)
    }

    @Test fun activeAndPendingQueriesMustReturnRecognisedSuccess() = bathTest {
        for (broken in listOf("{}", "null", """{"rows":null}""", """{"rows":[],"orders":[]}""",
            "[null]", "[{}]", """{"result":true}""", """{"list":[42]}""", """{"order_id":""}""",
            """{"total":1,"orders":[]}""", """{"count":"invalid","rows":[]}""")) {
            active = broken
            blocked()
            active = "[]"
            pending = broken
            blocked()
            pending = "[]"
        }
        for (broken in listOf("no response", "{}", """{"result":false,"data":[]}""", """{"data":[]}""",
            """{"result":true}""", """{"result":true,"data":null}""")) {
            raw = { if (it == "get_staff_consumeing") broken else null }
            blocked()
        }
    }

    @Test fun otherOrdersAndMultipleOrdersNeverYieldAStopOrNewStart() = bathTest {
        for (bad in listOf("[$detail,$detail]", "[${detail.replace("bath", "laundry")}]",
            """[{"order_id":"unknown"}]""", "[${detail.replace(""""net_type":1""", """"net_type":4""")}]")) {
            active = bad
            blocked()
            assertEquals(BathStage.OTHER, state.use?.stage)
            assertFalse(state.use!!.canEnd)
        }
    }

    @Test fun changesOrExpiryAlwaysRequireANewUserDecision() = bathTest {
        val first = inspect()
        price = price.replace(":6,", ":8,")
        control.start(first) { true }
        assertEquals(BathProblem.CHANGED, state.problem)
        assertEquals(8, state.preview?.terms?.unitPriceFen)
        val refreshed = state.preview!!
        control.start(first) { true }
        now += 100_000
        control.start(refreshed) { true }
        assertEquals(BathProblem.CHANGED, state.problem)
        control.start(BathPreview(refreshed.device, refreshed.terms)) { true }
        assertEquals(0, starts)
        assertFalse("collect_gprs_device_status" in calls)
        val current = state.preview!!
        methods = methods.replace("6.25", "7.50")
        control.start(current) { true }
        assertEquals(0, starts)
        assertEquals(BathProblem.CHANGED, state.problem)
        assertEquals(750, state.preview?.terms?.balanceFen)
    }

    @Test fun closingPreviewAndBackgroundingBeforeOrDuringDispatchInvalidateClicks() = bathTest {
        val first = inspect()
        control.leave()
        control.start(first) { true }
        assertEquals(0, starts)
        val second = inspect()
        control.start(second) { false }
        assertFalse("collect_gprs_device_status" in calls)
        var front = true
        hook = { if (it == "collect_gprs_device_status") front = false }
        control.start(second) { front }
        front = true
        control.checkOrder()
        assertEquals(0, starts)
        assertTrue(data.isEmpty())
        hook = { if (it == "collect_gprs_device_status") control.leave() }
        begin()
        assertEquals(0, starts)
    }

    @Test fun switchesAndReauthorizationsCannotUseAnOldQuote() = bathTest {
        val first = inspect()
        access.disconnect()
        control.start(first) { true }
        assertFalse("collect_gprs_device_status" in calls)
        saved = session
        val fresh = restored()
        fresh.start(first) { true }
        assertEquals(0, starts)
        val preview = inspect(fresh)
        api.updateSession(session.copy(userInfo = session.userInfo.copy(id = "other-user")))
        fresh.start(preview) { true }
        assertEquals(0, starts)
    }

    @Test fun leavingDuringDurableWriteRollsBackOnlyAnUnsentAction() = bathTest {
        val foreground = java.util.concurrent.atomic.AtomicBoolean(true)
        onCommit = { foreground.set(false) }
        control.start(inspect()) { foreground.get() }
        assertEquals(0, starts)
        assertTrue(data.isEmpty())
        assertFalse(state.unresolved)
        onCommit = null
        begin()
        val stored = data[login.owner]
        active = "[$detail]"
        foreground.set(true)
        onCommit = { foreground.set(false) }
        control.end(state.use!!) { foreground.get() }
        assertEquals(0, ends)
        assertEquals(stored, data[login.owner])
        control.checkOrder()
        assertTrue(state.use!!.canEnd)
    }

    @Test fun storageFailureAndUnreadableCheckpointAreNeverAnEmptyJournal() = bathTest {
        persist = false
        begin()
        assertEquals(0, starts)
        assertEquals(BathProblem.STORAGE, state.problem)
        data[login.owner] = "damaged"
        control.inspect(ref)
        assertEquals(BathProblem.STORAGE, state.problem)
        assertNull(state.preview)
        assertEquals(0, starts)
    }

    @Test fun failedProbeOrMismatchedLiveDeviceNeverSubmits() = bathTest {
        for (bad in listOf("{}", device.replace(deviceId, "other1"),
            device.replace(""""status":1""", """"status":3"""),
            device.replace(""""consume_status":1""", """"consume_status":2"""),
            device.replace(""""net_type":1""", """"net_type":4"""))) {
            online = bad
            begin()
            assertEquals(0, starts)
        }
        hook = { if (it == "collect_gprs_device_status") throw IOException("offline") }
        begin()
        assertEquals(0, starts)
        assertEquals(0, ends)
        assertTrue(data.isEmpty())
    }

    @Test fun sessionAndProjectMustBeUsableWithoutTransportDowngrade() = bathTest {
        for (project in listOf(
            session.projectInfo.copy(serverAddr = "http://project.invalid"),
            session.projectInfo.copy(serverAddr = "https://else@project.invalid"),
            session.projectInfo.copy(sessionSecret = ""),
        )) {
            saved = session.copy(projectInfo = project)
            val other = restored()
            other.inspect(ref)
            assertNull(other.state.value.preview)
        }
        assertTrue(calls.isEmpty())
    }

    @Test fun unidentifiableCreateDoesNotClearOnRecoveryOrPermitAutomaticRetry() = bathTest {
        create = """{"status":"consuming","order_id":"test-order","device_id":"other1"}"""
        begin()
        assertEquals(BathStage.START_UNKNOWN, state.use?.stage)
        control.checkOrder(manual = true)
        control.inspect(ref)
        assertEquals(1, starts)
        assertTrue(data.isNotEmpty())
        assertFalse("get_bill_detail_by_id" in calls)
        assertNull(state.preview)
        assertTrue(state.unresolved)
    }
}
