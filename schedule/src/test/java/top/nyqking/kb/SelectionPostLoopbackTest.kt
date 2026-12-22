package top.nyqking.kb

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** HTTP 只绑定并访问 127.0.0.1，不解析教务域名，不使用 WebView 或任何账号 Cookie。 */
class SelectionPostLoopbackTest {
    private fun exercise(code: Int) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val calls = AtomicInteger()
        val address = "http://127.0.0.1:${server.address.port}/fixture"
        val payload = "kch_id=demo&jxb_ids=synthetic%2B1"
        var received = ""
        server.createContext("/") { exchange ->
            calls.incrementAndGet()
            received = exchange.requestBody.bufferedReader().readText()
            if (code == 307) exchange.responseHeaders.add("Location", "$address/redirected")
            if (code == 503) exchange.responseHeaders.add("Retry-After", "0")
            if (code != 0) {
                val body = """{"flag":"1"}""".toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(code, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            exchange.close()
        }
        server.start()
        try {
            val checks = AtomicInteger()
            try {
                val response = SelectionPost.execute(Request.Builder().url(address), payload) { checks.incrementAndGet() }
                assertEquals(code, response.status)
                if (code == 200) assertEquals("""{"flag":"1"}""", response.body)
            } catch (e: IOException) {
                if (code != 0 && code != 503) throw e
            }
            assertEquals(1, calls.get())
            assertEquals(payload, received)
            assertTrue(checks.get() >= 3)
        } finally {
            server.stop(0)
        }
    }

    @Test fun exactlyOneBodyAndPositiveJsonReply() = exercise(200)
    @Test fun disconnectAfterSendIsNotRetried() = exercise(0)
    @Test fun redirectDoesNotResendForm() = exercise(307)
    @Test fun serviceUnavailableWithRetryAfterZeroIsNotReplayed() = exercise(503)
    @Test fun requestTimeoutIsNotReplayed() = exercise(408)
}
