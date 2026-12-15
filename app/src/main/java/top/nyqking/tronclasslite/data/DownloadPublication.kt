package top.nyqking.tronclasslite.data

import java.io.InputStream
import java.io.OutputStream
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

/** Stage privately and serialize only the final visibility change with logout. */
internal suspend fun SessionEpoch.publishDownload(
    ticket: Long,
    stage: suspend () -> Unit,
    publish: () -> Unit,
    discard: () -> Unit,
) {
    try {
        stage()
        write(ticket, publish)
    } catch (failure: Throwable) {
        try {
            discard()
        } catch (cleanup: Exception) {
            failure.addSuppressed(cleanup)
        }
        throw failure
    }
}
