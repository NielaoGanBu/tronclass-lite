package top.nyqking.wallet

import com.sun.net.httpserver.HttpServer
import com.whxinna.kmp.network.WhxinnaApi
import io.ktor.client.request.get
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

/** Verify the real Ktor/OkHttp engine against a process-local, empty, synthetic handler only. */
class BathTransportTest {
    @Test fun noRedirectOrReplayOnImmediateRetryHeaderOrConnectionLoss() = runBlocking {
        val calls = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val client = WhxinnaApi.defaultHttpClient()
        try {
            server.createContext("/") { exchange ->
                calls.incrementAndGet()
                exchange.use {
                    when (it.requestURI.path) {
                        "/redirect" -> {
                            it.responseHeaders.add("Location", "/follow")
                            it.sendResponseHeaders(307, -1)
                        }
                        "/busy" -> {
                            it.responseHeaders.add("Retry-After", "0")
                            it.sendResponseHeaders(503, -1)
                        }
                        "/lost" -> Unit
                        else -> it.sendResponseHeaders(200, -1)
                    }
                }
            }
            server.start()
            for (path in listOf("redirect", "busy", "lost")) {
                calls.set(0)
                withTimeout(5_000L) {
                    runCatching { client.get("http://127.0.0.1:${server.address.port}/$path") }
                }
                assertEquals(1, calls.get())
            }
        } finally {
            client.close()
            server.stop(0)
        }
    }
}
