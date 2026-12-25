package top.nyqking.wallet

import com.whxinna.kmp.network.WhxinnaApi
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * The real service closes an idle keep-alive connection after a while (120 s was measured on
 * 2026-12-25). The phone cannot see that until it writes again, so the first request after a pause
 * used to fail and was shown as a network fault although the network was fine.
 */
class BathIdleConnectionTest {
    /** Answers like a normal keep-alive server, then silently drops the idle connection. */
    private class IdleServer(private val lose: (String) -> Boolean = { false }) : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val delivered = CopyOnWriteArrayList<String>()
        val base = "http://127.0.0.1:${socket.localPort}"

        init {
            thread(isDaemon = true) {
                while (!socket.isClosed) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    thread(isDaemon = true) { runCatching { client.use(::serve) } }
                }
            }
        }

        private fun serve(client: Socket) {
            client.soTimeout = 150
            val input = client.getInputStream().bufferedReader()
            while (true) {
                val request = input.readLine() ?: return
                while (!input.readLine().isNullOrEmpty()) Unit
                val path = request.split(' ')[1]
                delivered += path
                if (lose(path)) return
                client.getOutputStream().apply {
                    write("HTTP/1.1 200 OK\r\nConnection: keep-alive\r\nContent-Length: 2\r\n\r\nok".toByteArray())
                    flush()
                }
            }
        }

        override fun close() = socket.close()
    }

    private fun afterIdle(path: String) = runBlocking(Dispatchers.IO) {
        IdleServer().use { server ->
            val client = WhxinnaApi.defaultHttpClient()
            try {
                withTimeout(10_000) {
                    client.get("${server.base}/webapi/v1/staff/wallet").bodyAsText()
                    delay(500)
                    assertEquals("ok", client.get("${server.base}$path").bodyAsText())
                }
                assertEquals(1, server.delivered.count { it == path })
            } finally { client.close() }
        }
    }

    @Test fun scanningAfterAPauseStillReachesTheService() = afterIdle("/webapi/v1/device/get_by_id")

    @Test fun startingAfterAPauseIsDeliveredExactlyOnce() = afterIdle("/webapi/v1/consume/create_order")

    @Test fun stoppingAfterAPauseIsDeliveredExactlyOnce() = afterIdle("/webapi/v1/consume/remote_end_order")

    @Test fun aCommandWhoseAnswerIsLostIsNeverSentAgain() = runBlocking(Dispatchers.IO) {
        for (path in listOf("consume/create_order", "consume/remote_end_order", "recharge/createorder",
            "device/collect_gprs_device_status")) {
            IdleServer(lose = { it.endsWith(path) }).use { server ->
                val client = WhxinnaApi.defaultHttpClient()
                try {
                    // A warm connection is the case in which OkHttp would otherwise resend a GET.
                    client.get("${server.base}/webapi/v1/staff/wallet").bodyAsText()
                    val result = withTimeout(10_000) { runCatching { client.get("${server.base}/webapi/v1/$path") } }
                    assertTrue(result.isFailure)
                    assertEquals(1, server.delivered.count { it.endsWith(path) })
                } finally { client.close() }
            }
        }
    }
}
