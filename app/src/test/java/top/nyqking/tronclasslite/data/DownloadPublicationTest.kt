package top.nyqking.tronclasslite.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class DownloadPublicationTest {
    @get:Rule val temp = TemporaryFolder()
    private val epoch = SessionEpoch()
    private val ticket = epoch.capture()
    private val bytes = ByteArray(100_000) { it.toByte() }
    private val output = ByteArrayOutputStream()
    private val events = mutableListOf<String>()

    private suspend fun export(stage: suspend () -> Unit) =
        epoch.publishDownload(ticket, stage, { events += "visible" }, { events += "discard" })

    @Test fun accountChangeDuringBlockingReadDiscardsWithoutWritingAnotherChunk() = runTest {
        val input = object : ByteArrayInputStream(bytes) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = super.read(b, off, len)
                if (pos > 32 * 1024) epoch.advance()
                return n
            }
        }
        val failure = runCatching { export { epoch.copyChecked(ticket, input, output) } }.exceptionOrNull()
        assertTrue(failure is CancellationException)
        assertEquals(32 * 1024, output.size())
        assertEquals(listOf("discard"), events)
    }

    @Test fun cancellationDuringCopyAndSwitchBeforePublishCannotPublish() = runTest {
        val job = launch {
            export { epoch.copyChecked(ticket, bytes.inputStream(), output, bytes.size.toLong()) { cancel() } }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(32 * 1024, output.size())
        val failure = runCatching { export { epoch.advance() } }.exceptionOrNull()
        assertTrue(failure is CancellationException)
        assertEquals(listOf("discard", "discard"), events)
    }

    @Test fun completeCopyPublishesOnceButShortReadsAndPublishErrorsAreDiscarded() = runTest {
        export { epoch.copyChecked(ticket, bytes.inputStream(), output, bytes.size.toLong()) }
        assertTrue(bytes.contentEquals(output.toByteArray()))
        runCatching { export { epoch.copyChecked(ticket, bytes.inputStream(), output, bytes.size + 1L) } }
        runCatching { epoch.publishDownload(ticket, {}, { throw IOException() }, { events += "discard" }) }
        assertEquals(listOf("visible", "discard", "discard"), events)
    }

    @Test fun slowPublicationDoesNotBlockLogoutAndRollsBackVisibleEntry() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val loggedOut = CountDownLatch(1)
        val publisher = launch(Dispatchers.IO) {
            epoch.publishDownload(
                ticket, stage = {},
                publish = {
                    entered.countDown()
                    check(release.await(10, TimeUnit.SECONDS))
                    events += "published"
                },
                discard = { events += "deleted" },
            )
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val logout = launch(Dispatchers.IO) {
            assertEquals(ticket, epoch.capture())
            epoch.advance()
            loggedOut.countDown()
        }
        try {
            assertTrue("logout blocked by the media provider", loggedOut.await(3, TimeUnit.SECONDS))
        } finally {
            release.countDown()
        }
        logout.join()
        publisher.join()
        assertTrue(publisher.isCancelled)
        assertEquals(listOf("published", "deleted"), events)
    }

    @Test fun concurrentLegacyExportsNeverOverwriteExistingOrSiblingFiles() = runBlocking {
        val downloads = temp.newFolder("downloads")
        val scratch = temp.newFolder("scratch")
        val original = File(downloads, "课件.v1.pdf").apply { writeText("original") }
        val saved = (1..12).map { number ->
            async(Dispatchers.IO) {
                val data = "contents $number".toByteArray()
                val file = epoch.exportLegacy(ticket, scratch, downloads, original.name,
                    data.inputStream(), data.size.toLong())
                file to data
            }
        }.awaitAll()
        assertEquals("original", original.readText())
        assertEquals((1..12).map { "课件.v1 ($it).pdf" }.toSet(), saved.map { it.first.name }.toSet())
        saved.forEach { (file, data) -> assertTrue(file.readBytes().contentEquals(data)) }
        assertTrue(scratch.listFiles().orEmpty().isEmpty())
    }

    @Test fun failedLegacyStageLeavesExistingDownloadAndNoTemporaryFile() = runTest {
        val downloads = temp.newFolder("downloads")
        val scratch = temp.newFolder("scratch")
        val existing = File(downloads, "notes").apply { writeText("original") }
        val result = runCatching { epoch.exportLegacy(ticket, scratch, downloads, "notes", bytes.inputStream(), bytes.size + 1L) }
        assertTrue(result.isFailure)
        assertEquals(listOf(existing), downloads.listFiles().orEmpty().toList())
        assertEquals("original", existing.readText())
        assertTrue(scratch.listFiles().orEmpty().isEmpty())
    }
}
