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
        directory.entries().forEach { it.delete() }
        bytes()
    }

    suspend fun obtain(file: UploadFile, converted: Boolean = false, download: suspend (File) -> Unit): File {
        val target = target(file, converted)
        // Bound the number of mutexes even if a whole course is opened in one session.
        return stripes[(target.hashCode() and Int.MAX_VALUE) % stripes.size].withLock {
            synchronized(lock) {
                if (target.length() > 0) {
                    target.setLastModified(now())
                    return@withLock target
                }
                directory.mkdirs()
                // Interrupted downloads are never hits. Sweep leftovers from an earlier process.
                directory.listFiles()?.filter { it.name.startsWith(".") && it !in active }?.forEach { it.delete() }
            }
            val temp = synchronized(lock) {
                File.createTempFile(".part", ".tmp", directory).also { active.add(it) }
            }
            try {
                download(temp)
                currentCoroutineContext().ensureActive()
                if (temp.length() == 0L) throw IOException("附件为空")
                synchronized(lock) {
                    // Oversized documents are leased to the current viewer/export only.
                    if (temp.length() > limit) return@withLock temp
                    if (!temp.renameTo(target)) throw IOException("无法保存附件缓存")
                    target.setLastModified(now())
                    val files = root.listFiles().orEmpty().flatMap { it.entries() }
                    var total = files.sumOf(File::length)
                    for (old in files.sortedBy(File::lastModified)) {
                        if (total <= limit) break
                        val length = old.length()
                        if (old != target && old.delete()) total -= length
                    }
                    target
                }
            } catch (failure: Throwable) {
                temp.delete()
                throw failure
            } finally {
                synchronized(lock) { if (!temp.exists()) active.remove(temp) }
            }
        }
    }

    companion object {
        private val lock = Any()
        private val stripes = Array(32) { Mutex() }
        private val active = mutableSetOf<File>()

        fun release(file: File) = synchronized(lock) {
            if (active.remove(file)) file.delete()
        }
    }
}

private val htmlPrefix = Regex("""^<(?:!doctype\s+html|html|head|body|form|title)(?:\s|>)""", RegexOption.IGNORE_CASE)

internal fun validateAttachment(file: File, name: String, type: String?, converted: Boolean, school: Boolean) {
    val bytes = ByteArray(minOf(file.length(), 64 * 1024L).toInt())
    file.inputStream().use { java.io.DataInputStream(it).readFully(bytes) }
    val prefix = String(bytes, Charsets.UTF_8).removePrefix("\uFEFF").trimStart()
    val html = type?.substringBefore(';')?.trim()?.lowercase() in setOf("text/html", "application/xhtml+xml") ||
        htmlPrefix.containsMatchIn(prefix)
    if (school && prefix.startsWith("<")) SchoolSession.checkLoginPage(prefix)
    if (html && (converted || name.substringAfterLast('.').lowercase() !in setOf("htm", "html", "xhtml"))) {
        throw ApiException("下载返回了网页，请稍后重试")
    }
    if (converted && "%PDF-" !in prefix.take(1024)) throw ApiException("学校未返回有效的 PDF 文档")
}
