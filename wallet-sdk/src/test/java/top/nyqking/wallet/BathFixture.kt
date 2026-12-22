package top.nyqking.wallet

import com.whxinna.kmp.model.ProjectInfo
import com.whxinna.kmp.model.UserInfo
import com.whxinna.kmp.model.WhxinnaSession
import com.whxinna.kmp.network.WhxinnaApi
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.util.concurrent.CopyOnWriteArrayList

/** A closed MockEngine with an allow-list. It cannot make a network connection. */
internal class BathFixture {
    val deviceId = "0000042"
    val ref = checkNotNull(BathReference.parse(" http://zhuli.whxinna.com/#$deviceId"))
    val session = WhxinnaSession("fixture", UserInfo(id = "test-user", staffId = "test-staff", staffGroupId = "group"),
        ProjectInfo(serverAddr = "https://project.invalid", projectId = "campus", serverAppid = "test-app",
            projectName = "示例项目", sessionSecret = "fixture"))
    var saved: WhxinnaSession? = session
    var persist = true
    var onCommit: (() -> Unit)? = null
    val data = mutableMapOf<WalletId, String>()
    val store = object : WhxinnaSessionPersistence {
        override fun read() = saved
        override fun write(session: WhxinnaSession) { saved = session }
        override fun clear() { saved = null }
        override fun readWater(owner: WalletId) = synchronized(data) { data[owner] }
        override fun replaceWater(owner: WalletId, expected: String?, next: String?) = synchronized(data) {
            if (!persist || data[owner] != expected) false else {
                if (next == null) data.remove(owner) else data[owner] = next
                onCommit?.invoke()
                true
            }
        }
    }
    var now = 10_000L
    val calls = CopyOnWriteArrayList<String>()
    val starts get() = calls.count { it == "create_order" }
    val ends get() = calls.count { it == "remote_end_order" }
    var device = """{"device_id":"$deviceId","device_name":"模拟淋浴","project_id":"campus","consume_type":"bath","status":1,"net_type":1,"consume_status":1,"appointment_status":1,"repair_status":0}"""
    var online: String? = null
    var refreshed: String = "{}"
    var showers = "[]"
    var price = """{"id":"rule","device_id":"$deviceId","unit_price_fen":6,"billing_unit":"元/升","pre_deduct_fen":300,"min_balance_fen":200}"""
    var methods = """{"pay_methods":[{"name":"balance","consume_mode":0,"extensions":{"balance":6.25,"is_hidden":false}},{"name":"alipay_withhold","consume_mode":5}]}"""
    var active = "[]"
    var pending = """{"orders":[]}"""
    var history = "[]"
    var create = """{"order_id":"test-order","status":"consuming"}"""
    var end = """{"status":"finished","pay_money_fen":1}"""
    var detail = record("consuming")
    var hook: suspend (String) -> Unit = {}
    var raw: ((String) -> String?)? = null
    val debug = CopyOnWriteArrayList<String>()
    private val clients = mutableListOf<WhxinnaWalletAccess>()

    fun record(status: String, extra: String = "") =
        """{"order_id":"test-order","device_id":"$deviceId","net_type":1,"consume_type":"bath","pay_channel":"balance","status":"$status"$extra}"""

    val api = WhxinnaApi(HttpClient(MockEngine { request ->
        assertEquals("project.invalid", request.url.host)
        assertTrue(request.url.fragment.isEmpty())
        val path = request.url.encodedPath
        assertTrue(path.startsWith("/webapi/v1/"))
        val name = path.substringAfterLast('/')
        val q = request.url.parameters
        calls += name
        assertFalse(q.names().any { it in setOf("card_no", "agreement_no", "url", "mac", "token") })
        if (name in setOf("collect_gprs_device_status", "create_order", "remote_end_order")) {
            assertEquals(deviceId, q["device_id"])
            if (name == "remote_end_order") {
                assertEquals("test-order", q["order_id"])
            } else {
                assertEquals("balance", q["pay_channel"])
                assertEquals("1", q["send_to_device"])
                assertEquals("test-staff", q["staff_id"])
                assertEquals("consume", q["act"])
                assertEquals("1", q["net_type"])
                assertEquals("0", q["port_name"])
            }
            if (name == "create_order") assertEquals("bath", q["type"])
            if (name != "collect_gprs_device_status") assertNotNull(data.values.singleOrNull())
        }
        hook(name)
        val body = when (path.removePrefix("/webapi/v1/")) {
            "device/get_by_id" -> {
                assertEquals(deviceId, q["id"])
                assertEquals(saved?.projectInfo?.serverAppid?.ifBlank { null }, q["pid"])
                assertEquals(saved?.projectInfo?.serverId?.ifBlank { null }, q["appid"])
                device
            }
            "device/list_room_device_by_consume_type" -> {
                assertEquals("bath", q["type"])
                assertEquals("b", q["building_id"])
                assertEquals("f", q["floor_id"])
                assertEquals("r", q["room_id"])
                showers
            }
            "device_chargerule/get" -> {
                assertEquals(deviceId, q["device_id"])
                assertEquals("group", q["staff_groupid"])
                price
            }
            "staff/query_pay_method" -> {
                assertEquals(deviceId, q["device_id"])
                assertEquals("bath", q["consume_type"])
                methods
            }
            "consume/get_staff_consumeing" -> active
            "consume/list_record_by_staffid" -> {
                assertEquals("test-staff", q["staff_id"])
                assertNotNull(q["start"])
                assertNotNull(q["end"])
                history
            }
            "staff/query_pending_order" -> pending
            "device/collect_gprs_device_status" -> online ?: device
            "device/refresh_device_status" -> {
                assertEquals(deviceId, q["device_id"])
                assertNull(q["send_to_device"])
                refreshed
            }
            "consume/create_order" -> create
            "consume/remote_end_order" -> end
            "staff/get_bill_detail_by_id" -> {
                assertEquals("test-order", q["bill_id"])
                assertEquals("consume", q["use_type"])
                detail
            }
            else -> throw AssertionError("unapproved business path")
        }
        respond(raw?.invoke(name) ?: """{"result":true,"data":$body}""",
            headers = headersOf(HttpHeaders.ContentType, "application/json"))
    })).also { it.debugLogger = debug::add }

    fun connect(timeout: Long = 3_000) = WhxinnaWalletAccess("school", api, store,
        now = { now }, requestTimeoutMs = timeout).also { clients += it }
    val access = connect()
    val login = access.login.value as WalletLogin.Connected
    val control = access.waterFor(login)
    val state get() = control.state.value
    fun restored(timeout: Long = 3_000): BathControl {
        val client = connect(timeout)
        return client.waterFor(client.login.value as WalletLogin.Connected)
    }

    suspend fun inspect(controller: BathControl = control): BathPreview {
        controller.inspect(ref)
        return checkNotNull(controller.state.value.preview).also { check(it.ready) }
    }

    suspend fun begin() {
        control.start(inspect()) { true }
    }

    fun close() {
        clients.forEach { it.close() }
    }
}

internal fun bathTest(test: suspend BathFixture.() -> Unit) = runBlocking {
    val fixture = BathFixture()
    try { fixture.test() } finally { fixture.close() }
}
