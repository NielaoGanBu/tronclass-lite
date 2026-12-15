package top.nyqking.tronclasslite.data

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ShareCopiesTest {
    @get:Rule val temp = TemporaryFolder()
    private val epoch = SessionEpoch()
    private val ticket = epoch.capture()
    private var now = 1_700_000_000_000L

    @Test fun delayedReadersSurvivePreviewDisposalAndCacheClearIncludingOversizedFiles() = runTest {
        val cache = AttachmentCache(temp.newFolder("attachments"), "account", limit = 8)
        val directory = temp.newFolder("shares")
        val shares = ShareCopies(directory)
        for (content in listOf("small", "oversized-document")) {
            val ready = CompletableDeferred<Pair<File, File>>()
            val preview = launch {
                val item = UploadFile(id = content.length.toLong(), name = "lecture.pptx")
                cache.withFile(item, converted = true, download = { it.writeText(content) }) { local ->
                    val copy = shares.create(local, "lecture.pdf", epoch, ticket)
                    ready.complete(local to copy)
                    awaitCancellation()
                }
            }
            val (local, copy) = ready.await()
            preview.cancelAndJoin()
            cache.clear()
            assertFalse(local.exists())
            assertEquals(directory, copy.parentFile)
            assertEquals("pdf", copy.extension)
            assertEquals(content, copy.readText())
        }
    }

    @Test fun uniqueCopiesAreCappedAndExpireEvenAfterRecreation() = runTest {
        val directory = temp.newFolder("shares")
        val source = temp.newFile().apply { writeText("contents") }
        fun shares() = ShareCopies(directory, { now }, ttlMillis = 60_000L, capacity = 2)
        val first = shares().create(source, "lecture.pdf", epoch, ticket)
        now += 2_000L
        val second = shares().create(source, "lecture.pdf", epoch, ticket)
        now += 2_000L
        val third = shares().create(source, "lecture.pdf", epoch, ticket)
        assertNotEquals(second, third)
        assertFalse(first.exists())
        assertEquals(2, directory.listFiles().orEmpty().size)
        assertEquals(58_000L, shares().cleanup())
        now += 58_000L
        assertEquals(2_000L, shares().cleanup())
        assertFalse(second.exists())
        assertTrue(third.exists())
        now += 2_000L
        assertNull(shares().cleanup())
        assertFalse(third.exists())
        assertTrue(source.exists())
    }

    @Test fun failuresAndStaleAccountsNeverLeavePartialCopies() = runTest {
        val directory = temp.newFolder("shares")
        val shares = ShareCopies(directory)
        val empty = temp.newFile()
        assertTrue(runCatching { shares.create(empty, "empty", epoch, ticket) }.isFailure)
        epoch.advance()
        empty.writeText("private")
        val failure = runCatching { shares.create(empty, "secret", epoch, ticket) }.exceptionOrNull()
        assertTrue(failure is CancellationException)
        assertTrue(directory.listFiles().orEmpty().isEmpty())
    }
}
