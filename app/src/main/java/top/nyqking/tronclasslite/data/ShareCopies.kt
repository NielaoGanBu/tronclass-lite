package top.nyqking.tronclasslite.data

import java.io.File
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Private, unguessable files for explicit URI grants. The preview cache never owns these copies. */
internal class ShareCopies(
    private val directory: File,
    private val now: () -> Long = System::currentTimeMillis,
    private val ttlMillis: Long = 60 * 60_000L,
    private val capacity: Int = 8,
) {
    init {
        require(capacity > 0 && ttlMillis > 0)
    }

    /** Called on IO while the preview still owns its lease. Never hand a partial file to a reader. */
    suspend fun create(source: File, name: String, session: SessionEpoch, ticket: Long): File = gate.withLock {
        session.requireCurrent(ticket)
        if (!directory.mkdirs() && !directory.isDirectory) throw ApiException("无法创建分享目录")
        val suffix = name.substringAfterLast('.', "").lowercase().takeIf { it.matches(Regex("[a-z0-9]{1,12}")) }
            ?: "bin"
        val active = prune()
        val copy = File.createTempFile("share-", ".$suffix", directory)
        session.publishDownload(
            ticket,
            stage = {
                source.inputStream().use { input ->
                    copy.outputStream().use { session.copyChecked(ticket, input, it, source.length()) }
                }
                if (copy.length() == 0L) throw ApiException("分享文件为空")
            },
            publish = {
                copy.setLastModified(now())
                // Evict only after the new copy succeeds. Never evict this handoff on tied timestamps.
                active.drop(capacity - 1).forEach { it.delete() }
            },
            discard = { copy.delete() },
        )
        copy
    }

    /** Clean on startup, after handoff, and when the next retained file expires. */
    suspend fun cleanup(): Long? = gate.withLock {
        val oldest = prune().lastOrNull() ?: return@withLock null
        (oldest.lastModified() + ttlMillis - now()).coerceAtLeast(1_000L)
    }

    private fun prune(): List<File> {
        val cutoff = now() - ttlMillis
        val files = directory.listFiles().orEmpty().filter { it.isFile }.sortedByDescending { it.lastModified() }
        val retained = files.take(capacity).takeWhile { it.lastModified() > cutoff }
        files.drop(retained.size).forEach { it.delete() }
        return retained
    }

    companion object {
        // Also coordinates a recreated Activity with an IO job from the previous one.
        private val gate = Mutex()
    }
}
