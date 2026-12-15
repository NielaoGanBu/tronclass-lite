package top.nyqking.tronclasslite.data

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Blocking reads and writes may outlive the account. Recheck on both sides of each operation. */
internal suspend fun SessionEpoch.copyChecked(
    ticket: Long,
    input: InputStream,
    output: OutputStream,
    total: Long = 0L,
    progress: (Float) -> Unit = {},
) {
    val context = currentCoroutineContext()
    fun checkCurrent() {
        context.ensureActive()
        requireCurrent(ticket)
    }
    var done = 0L
    val buffer = ByteArray(32 * 1024)
    while (true) {
        checkCurrent()
        val n = input.read(buffer)
        checkCurrent()
        if (n < 0) break
        output.write(buffer, 0, n)
        done += n
        if (total > 0) progress((done.toFloat() / total).coerceIn(0f, 1f))
    }
    if (total > 0 && done != total) throw ApiException("附件下载不完整")
    progress(1f)
}

/** Called on IO. A provider may block indefinitely, so never hold the session lock over publication. */
internal suspend fun SessionEpoch.publishDownload(
    ticket: Long,
    stage: suspend () -> Unit,
    publish: () -> Unit,
    discard: () -> Unit,
) {
    val context = currentCoroutineContext()
    fun checkCurrent() {
        context.ensureActive()
        requireCurrent(ticket)
    }
    try {
        checkCurrent()
        stage()
        checkCurrent()
        publish()
        // Roll back this exact URI or reserved file if logout or cancellation raced the blocking call.
        checkCurrent()
    } catch (failure: Throwable) {
        try {
            discard()
        } catch (cleanup: Exception) {
            failure.addSuppressed(cleanup)
        }
        throw failure
    }
}

/** Reserve a previously unused path atomically. Only the reservation owned by this export may be replaced. */
private suspend fun SessionEpoch.reserveDownload(ticket: Long, dir: File, name: String): File {
    val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
    val stem = name.take(dot)
    val extension = name.drop(dot)
    var index = 0
    while (true) {
        currentCoroutineContext().ensureActive()
        requireCurrent(ticket)
        val candidate = File(dir, if (index == 0) name else "$stem ($index)$extension")
        if (candidate.createNewFile()) return candidate
        index++
    }
}

internal suspend fun SessionEpoch.exportLegacy(
    ticket: Long,
    scratch: File,
    directory: File,
    safeName: String,
    input: InputStream,
    size: Long,
): File {
    if (!directory.mkdirs() && !directory.isDirectory) throw ApiException("无法创建下载目录")
    val temp = File.createTempFile("download-", ".part", scratch)
    var owned: File? = null
    publishDownload(
        ticket,
        stage = {
            temp.outputStream().use { copyChecked(ticket, input, it, size) }
            owned = reserveDownload(ticket, directory, safeName)
        },
        publish = {
            Files.move(
                temp.toPath(), checkNotNull(owned).toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
            )
        },
        discard = {
            temp.delete()
            owned?.delete()
        },
    )
    return checkNotNull(owned)
}
