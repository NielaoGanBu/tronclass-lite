package top.nyqking.tronclasslite.data

import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AppNoticesTest {
    private val one = AppNotice(1, "应用更新", "这是合成通知。", "https://blog.nyqking.top/", 1000, 8000)
    private val two = one.copy(id = 2, publishedAtMs = 2000)
    private val three = one.copy(id = 3, publishedAtMs = 3000)
    private val box = NoticeInbox(subscribed = true, alerts = true)
    private val row = """{"id":1,"title":"应用更新","body":"这是合成通知。","url":"https://blog.nyqking.top/","publishedAtMs":1000,"expiresAtMs":8000}"""
    private fun feed(items: String) = """{"version":1,"revision":1,"serverTimeMs":1500,"items":[$items]}"""

    @Test fun firstReadIsSilentAndReconnectDoesNotRepeatOrResurrectReadNotices() {
        val initial = box.update(NoticeFeed(1, 1200, listOf(one)), 1200)
        assertEquals(listOf(one), initial.items)
        assertTrue(initial.unread.isEmpty())
        val delta = initial.update(NoticeFeed(3, 3400, listOf(one, two, three)), 3400)
        assertEquals(listOf(three, two, one), delta.items)
        assertEquals(setOf(2L, 3L), delta.unread)
        val read = delta.markRead(2)
        assertEquals(setOf(3L), read.update(NoticeFeed(3, 3500, delta.items), 3500).unread)
        assertEquals(read, read.update(NoticeFeed(1, 1200, listOf(one)), 3500))
        assertEquals(read, NoticeCodec.decode(NoticeCodec.encode(read)))
    }

    @Test fun popupSelectionIsPerItemAndCompatibleWithOldInboxes() {
        val initial = box.update(NoticeFeed(1, 1200, listOf(one)), 1200)
        assertEquals(null, initial.popup(1200))
        val live = initial.update(NoticeFeed(3, 3500, listOf(one, two, three)), 3500)
            .insertTrial(one.copy(id = -13), 3500)
        assertEquals(three, NoticeCodec.decode(NoticeCodec.encode(live)).popup(3500))
        assertEquals(null, live.popup(3500, after = 3))
        val muted = NoticeCodec.decode(NoticeCodec.encode(live.mute(3)))
        assertEquals(two, muted.popup(3500))
        assertEquals(live.unread, muted.unread)
        assertEquals(live.items, muted.items)
        assertEquals(null, muted.markRead(2).popup(3500))
        assertEquals(null, muted.popup(8000))
        assertTrue(muted.compact(8000).muted.isEmpty())
        assertTrue(muted.update(NoticeFeed(4, 3600, listOf(two)), 3600).muted.isEmpty())
        assertEquals(null, muted.copy(subscribed = false).popup(3500))
    }

    @Test fun withdrawalExpiryAndTestSampleAreIndependent() {
        val first = box.update(NoticeFeed(0, 700, emptyList()), 700)
        val live = first.update(NoticeFeed(3, 3500, listOf(one, two, three)), 3500)
        val demo = one.copy(id = -155, expiresAtMs = 5000)
        val trial = live.insertTrial(demo, 3600).markRead(-155)
        assertEquals(trial, trial.insertTrial(demo, 3700))
        assertEquals(3L, trial.revision)
        val withdrawn = trial.update(NoticeFeed(4, 3800, listOf(two)), 3800)
        assertEquals(listOf(demo, two), withdrawn.items)
        assertEquals(setOf(2L), withdrawn.unread)
        assertEquals(listOf(two), withdrawn.compact(5000).items)
        assertTrue(withdrawn.compact(8000).unread.isEmpty())
        assertTrue(withdrawn.compact(8000).items.isEmpty())
        assertEquals(NoticeInbox(), NoticeInbox().update(NoticeFeed(1, 2000, listOf(one)), 2000))
    }

    @Test fun linksRequireExactHttpsOriginsAndNoEmbeddedCredentialsOrEncodedControls() {
        for (url in listOf("https://blog.nyqking.top/", "https://proj.knie.dev/更新", "https://bksy.usst.edu.cn/news?id=1")) {
            assertTrue(url, NoticeCodec.allowedLink(url))
        }
        for (url in listOf("http://blog.nyqking.top/", "https://evil.invalid/", "javascript:alert(1)", "blob:test",
            "file:///app", "https://blog.nyqking.top.invalid/", "https://blog.nyqking.top@invalid.test/",
            "https://a@proj.knie.dev/", "https://proj.knie.dev:443/", "https://proj.knie.dev/%0a",
            "https://proj.knie.dev/%5C", "https://proj.knie.dev/\\evil", "https://proj.knie.dev/\n")) {
            assertFalse(url, NoticeCodec.allowedLink(url))
        }
    }

    @Test fun invalidOrPartialCatalogFailsClosedInsteadOfClearingInbox() {
        assertEquals(one, NoticeCodec.feed(feed(row)).items.single())
        for (bad in listOf(feed(row) + "{}", feed("$row,$row"), feed(row.replace("1000", "9900")),
            feed(row.replace("8000", "1200")), feed(row.replace("blog.nyqking.top", "unknown.invalid")),
            feed(row.replace("应用更新", "长".repeat(61))), feed(row.replace("\"id\":1", "\"id\":-1")),
            feed(row.replace("\"id\":1", "\"id\":\"1\"")), "<html>404</html>",
            feed(row.replace("应用更新", "a\\u202e")), feed(row).replace("\"version\":1", "\"version\":2"))) {
            assertTrue(runCatching { NoticeCodec.feed(bad) }.isFailure)
        }
        val trial = """{"version":1,"serverTimeMs":1300,"item":$row}"""
        assertThrows(IllegalArgumentException::class.java) { NoticeCodec.trial(trial) }
        assertEquals(-1L, NoticeCodec.trial(trial.replace("\"id\":1", "\"id\":-1")).id)
    }

    @Test fun noCredentialsOrIdentifiersAreAttachedToPublicTraffic() = runBlocking {
        val seen = CopyOnWriteArrayList<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            seen.add(req)
            val events = req.url.encodedPath.endsWith("events")
            val result = when {
                events -> ": ready\n\nevent: feed\ndata: 42\n\n"
                req.url.encodedPath.endsWith("test") -> """{"version":1,"serverTimeMs":1300,"item":$row}""".replace("\"id\":1", "\"id\":-7")
                else -> feed(row)
            }
            Response.Builder().protocol(Protocol.HTTP_1_1).message("OK").code(200).request(req)
                .body(result.toResponseBody((if (events) "text/event-stream" else "application/json").toMediaType())).build()
        }.build()
        val http = NoticeHttp(client)
        assertEquals(1L, http.feed().revision)
        assertEquals(42L, withTimeout(5000) { http.changes().first() })
        assertEquals(-7L, http.test("f".repeat(24)).id)
        assertEquals(3, seen.size)
        for (req in seen) {
            assertEquals("GET", req.method)
            assertTrue(req.url.toString().startsWith(NoticeCodec.ORIGIN))
            assertEquals(null, req.url.query)
            assertEquals(null, req.body)
            assertEquals(null, req.header("Cookie"))
            if (req.url.encodedPath.endsWith("test")) assertEquals("Bearer " + "f".repeat(24), req.header("Authorization"))
            else assertEquals(null, req.header("Authorization"))
        }
    }

    @Test fun nonJsonErrorsAndOversizedBodiesAreNotIngested() {
        for ((status, type, body) in listOf(
            Triple(200, "text/html", feed(row)), Triple(302, "application/json", feed(row)),
            Triple(200, "application/json", "x".repeat(NoticeCodec.MAX_BYTES.toInt() + 1)),
        )) {
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                Response.Builder().protocol(Protocol.HTTP_1_1).message("fixture").code(status).request(chain.request())
                    .body(body.toResponseBody(type.toMediaType())).build()
            }.build()
            assertThrows(IOException::class.java) { runBlocking { NoticeHttp(client).feed() } }
        }
    }
}
