package top.nyqking.tronclasslite.data

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal enum class PreviewKind { Image, Text, Pdf }

internal fun UploadFile.previewKind() = when (name.substringAfterLast('.', "").lowercase()) {
    "png", "jpg", "jpeg", "webp", "gif", "bmp" -> PreviewKind.Image
    "txt", "md", "csv", "json", "xml", "log", "py", "java", "kt", "c", "cpp", "h",
    "js", "ts", "html", "css", "sql", "yaml", "yml" -> PreviewKind.Text
    else -> if (type.equals("image", true)) PreviewKind.Image else PreviewKind.Pdf
}

/** All operations run on IO. Only publication, eviction and metadata share a lock across accounts. */
internal class AttachmentCache(
    private val root: File,
    account: String,
    private val limit: Long = 150L * 1024 * 1024,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val directory = File(root, account)

    private fun target(file: UploadFile, converted: Boolean): File {
        // Older entries may be HTTP 200 login pages. Only trust files committed after validation.
        val version = listOf("validated-v2", file.id, file.referenceId, file.key, file.size, file.name, converted).joinToString("|")
        val hash = MessageDigest.getInstance("SHA-256").digest(version.toByteArray()).toHexString()
        val suffix = if (converted) "pdf" else file.name.substringAfterLast('.', "").lowercase()
            .takeIf { it.matches(Regex("[a-z0-9]{1,12}")) } ?: "bin"
        return File(directory, "$hash.$suffix")
    }

    private fun File.entries() = listFiles().orEmpty().filter { it.isFile && !it.name.startsWith(".") }

    fun bytes() = synchronized(lock) { directory.entries().sumOf(File::length) }

    fun clear() = synchronized(lock) {
        directory.entries().filterNot { it in leases }.forEach { it.delete() }
        bytes()
    }

    // Acquisition and release stay in the same IO coroutine. No acquired handle crosses a
    // withContext return boundary where prompt cancellation could discard the result.
    suspend fun <T> withFile(
        file: UploadFile,
        converted: Boolean = false,
        download: suspend (File) -> Unit,
        read: suspend (File) -> T,
    ): T {
        val local = acquire(target(file, converted), download)
        try {
            currentCoroutineContext().ensureActive()
            return read(local)
        } finally {
            synchronized(lock) {
                val remaining = leases.getValue(local) - 1
                if (remaining > 0) {
                    leases[local] = remaining
                } else {
                    leases.remove(local)
                    if (local.name.startsWith(".")) local.delete()
                    if (root in overBudget) trim()
                }
            }
        }
    }

    private suspend fun acquire(target: File, download: suspend (File) -> Unit): File =
        stripes[(target.hashCode() and Int.MAX_VALUE) % stripes.size].withLock {
            val temp = synchronized(lock) {
                if (target.length() > 0) {
                    target.setLastModified(now())
                    leases[target] = (leases[target] ?: 0) + 1
                    return@withLock target
                }
                directory.mkdirs()
                directory.listFiles()?.filter { it.name.startsWith(".") && it !in leases }?.forEach { it.delete() }
                File.createTempFile(".part", ".tmp", directory).also { leases[it] = 1 }
            }
            try {
                download(temp)
                currentCoroutineContext().ensureActive()
                if (temp.length() == 0L) throw IOException("附件为空")
                synchronized(lock) {
                    if (temp.length() > limit) return@withLock temp
                    if (!temp.renameTo(target)) throw IOException("无法保存附件缓存")
                    leases.remove(temp)
                    target.setLastModified(now())
                    leases[target] = 1
                    trim()
                    target
                }
            } catch (failure: Throwable) {
                synchronized(lock) {
                    leases.remove(temp)
                    temp.delete()
                }
                throw failure
            }
        }

    /** An active reader can temporarily defer eviction until the last reader exits. */
    private fun trim() {
        val files = root.listFiles().orEmpty().flatMap { it.entries() }
        var total = files.sumOf(File::length)
        for (old in files.sortedBy(File::lastModified)) {
            if (total <= limit) break
            if (old in leases) continue
            val length = old.length()
            if (old.delete()) total -= length
        }
        if (total > limit) overBudget.add(root) else overBudget.remove(root)
    }

    companion object {
        private val lock = Any()
        private val stripes = Array(32) { Mutex() }
        private val leases = mutableMapOf<File, Int>()
        private val overBudget = mutableSetOf<File>()
    }
}

private val htmlPrefix = Regex("""^<(?:!doctype\s+html|html|head|body|form|title)(?:\s|>)""", RegexOption.IGNORE_CASE)

internal fun validateAttachment(file: File, name: String, type: String?, converted: Boolean, school: Boolean) {
    val bytes = ByteArray(minOf(file.length(), 64 * 1024L).toInt())
    file.inputStream().use { java.io.DataInputStream(it).readFully(bytes) }
    val allowHtml = !converted && name.substringAfterLast('.').lowercase() in setOf("htm", "html", "xhtml")
    val prefix = checkDownloadContent(bytes, type, school, allowHtml)
    if (converted && "%PDF-" !in prefix.take(1024)) throw ApiException("学校未返回有效的 PDF 文档")
}

private fun checkDownloadContent(bytes: ByteArray, type: String?, school: Boolean, allowHtml: Boolean): String {
    val prefix = String(bytes, 0, minOf(bytes.size, 64 * 1024), Charsets.UTF_8).removePrefix("\uFEFF").trimStart()
    if (school && prefix.startsWith("<")) SchoolSession.checkLoginPage(prefix)
    val html = type?.substringBefore(';')?.trim()?.lowercase() in setOf("text/html", "application/xhtml+xml") ||
        htmlPrefix.containsMatchIn(prefix)
    if (html && !allowHtml) throw ApiException("下载返回了网页，请稍后重试")
    return prefix
}

internal fun checkInlineImageStatus(code: Int, school: Boolean, location: String? = null) {
    if (school && SchoolSession.expired(code, location)) throw SessionExpiredException()
    if (code !in 200..299 || code == 206) throw ApiException("下载图片失败（$code）")
}

/** Never trust Content-Type or a data URI alone. A successful pixel decode is required. */
internal fun <T : Any> decodeInlineImage(
    bytes: ByteArray,
    type: String?,
    school: Boolean,
    decode: (ByteArray) -> T?,
): T {
    checkDownloadContent(bytes, type, school, allowHtml = false)
    if (bytes.isEmpty()) throw ApiException("图片为空")
    return decode(bytes) ?: throw ApiException("图片数据无效")
}
