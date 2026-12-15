package top.nyqking.tronclasslite.data

import java.io.File
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AttachmentCacheTest {
    @get:Rule val temp = TemporaryFolder()
    private var time = 1_700_000_000_000L
    private fun cache(account: String) = AttachmentCache(temp.root, account, 8) { time += 2000; time }
    private fun file(id: Long) = UploadFile(id = id, name = "../课件.pptx")

    @Test fun loginOrErrorHtmlCannotBecomeLongLivedOriginals() = runTest {
        val cache = cache("a")
        for ((body, failure) in listOf(
            """<html><form action="/login"><input type="password"></form>""" to SessionExpiredException::class.java,
            "<!DOCTYPE html><title>Gateway Error</title>" to ApiException::class.java,
        )) {
            val error = runCatching {
                cache.obtain(file(1)) {
                    it.writeText(body)
                    validateAttachment(it, "file.pptx", "application/octet-stream", false, true)
                }
            }.exceptionOrNull()
            assertEquals(failure, error?.javaClass)
            assertEquals(0L, cache.bytes())
        }
        val web = temp.newFile()
        web.writeText("<html>课程练习</html>")
        validateAttachment(web, "practice.html", "text/html", false, true)
        assertTrue(runCatching { validateAttachment(web, "paper.pdf", "text/html", true, true) }.isFailure)
    }

    @Test fun hitsRefreshRecencyAndEvictGlobally() = runTest {
        val cache = cache("a")
        val first = cache.obtain(file(1)) { it.writeText("1111") }
        val second = cache.obtain(file(2)) { it.writeText("2222") }
        assertEquals(first, cache.obtain(file(1)) { error("重复下载") })
        val other = cache("b").obtain(file(1)) { it.writeText("3333") }
        assertTrue(first.exists())
        assertFalse(second.exists())
        assertEquals(4L, cache.bytes())
        assertEquals(0L, cache.clear())
        assertEquals("3333", other.readText())
    }

    @Test fun separateFormatsAndDeduplicateConcurrentRequests() = runTest {
        val cache = cache("a")
        var calls = 0
        val results = List(3) {
            async { cache.obtain(file(1)) { calls++; yield(); it.writeText("raw") } }
        }.awaitAll()
        assertEquals(1, calls)
        assertEquals(1, results.distinct().size)
        val pdf = cache.obtain(file(1), converted = true) { it.writeText("pdf") }
        assertEquals("pdf", pdf.extension)
        assertEquals("raw", results.first().readText())
        assertEquals(File(temp.root, "a"), pdf.parentFile)
    }

    @Test fun incompleteDownloadsAndOversizedFilesAreNotHits() = runTest {
        val cache = cache("a")
        val failed = runCatching { cache.obtain(file(1)) { it.writeText("part"); error("中断") } }
        assertTrue(failed.isFailure)
        val big = cache.obtain(file(1)) { it.writeText("123456789") }
        assertEquals(0L, cache.bytes())
        assertTrue(big.exists())
        AttachmentCache.release(big)
        assertFalse(big.exists())
        assertEquals("ok", cache.obtain(file(1)) { it.writeText("ok") }.readText())
    }
}
