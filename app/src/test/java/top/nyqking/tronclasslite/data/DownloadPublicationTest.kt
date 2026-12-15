package top.nyqking.tronclasslite.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadPublicationTest {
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
}
