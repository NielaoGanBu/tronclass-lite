package top.nyqking.tronclasslite.data

import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeLoopbackTest {
    @Test(timeout = 30_000) fun actualClientReadsPythonSnapshotsAndSseFromAnIsolatedTemporaryServer() = runBlocking {
        val fixture = ProcessBuilder(
            System.getProperty("notice.python"), "-B", "-u", System.getProperty("notice.fixture"),
        ).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        val input = fixture.inputStream.bufferedReader()
        val commands = fixture.outputStream.bufferedWriter()
        try {
            val (port, code) = checkNotNull(input.readLine()).split(' ')
            require(port.toInt() in 1024..65535)
            val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
                .addInterceptor { chain ->
                    val request = chain.request()
                    check(request.url.toString().startsWith(NoticeCodec.ORIGIN))
                    val url = request.url.newBuilder().scheme("http").host("127.0.0.1").port(port.toInt()).build()
                    chain.proceed(request.newBuilder().url(url).build())
                }.build()
            val api = NoticeHttp(client)
            val revisions = Channel<Long>(Channel.UNLIMITED)
            val watch = launch(Dispatchers.IO) { api.changes().collect { revisions.send(it) } }
            try {
                suspend fun revision() = withTimeout(5000) { revisions.receive() }
                fun action(value: String) {
                    commands.write(value + "\n")
                    commands.flush()
                    assertEquals("OK", input.readLine())
                }
                assertEquals(0L, revision())
                var inbox = NoticeInbox(subscribed = true).update(api.feed(), System.currentTimeMillis())
                assertTrue(api.test(code).trial)
                assertTrue(inbox.items.isEmpty())
                action("publish")
                assertEquals(1L, revision())
                inbox = inbox.update(api.feed(), System.currentTimeMillis())
                assertEquals("回环测试", inbox.items.single().title)
                assertEquals(setOf(1L), inbox.unread)
                action("withdraw")
                assertEquals(2L, revision())
                inbox = inbox.update(api.feed(), System.currentTimeMillis())
                assertTrue(inbox.items.isEmpty())
                assertTrue(inbox.unread.isEmpty())
            } finally { watch.cancel() }
        } finally {
            commands.close()
            if (!fixture.waitFor(3, TimeUnit.SECONDS)) fixture.destroyForcibly()
            input.close()
        }
    }
}
