package top.nyqking.kb

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** 用户主动选择一张截图。只在内存中解码，只向界面返回待核对的分值。 */
internal object ZhuliReceiptReader {
    private const val MAX_BYTES = 12 * 1024 * 1024

    private fun screenshot(context: Context, uri: Uri): Bitmap? {
        if (uri.scheme != "content") return null
        val resolver = context.contentResolver
        if (resolver.getType(uri)?.startsWith("image/") != true) return null
        val bytes = resolver.openInputStream(uri)?.use { stream ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                if (count == 0 || output.size() + count > MAX_BYTES) return null
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } ?: return null
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth !in 1..24_000 || options.outHeight !in 1..24_000) return null
        options.inJustDecodeBounds = false
        while (maxOf(options.outHeight, options.outWidth) / options.inSampleSize.coerceAtLeast(1) > 2560) {
            options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    suspend fun recognize(context: Context, uri: Uri): Long? = withContext(Dispatchers.IO) {
        val job = currentCoroutineContext()
        try {
            job.ensureActive()
            val image = screenshot(context, uri) ?: return@withContext null
            try {
                job.ensureActive()
                val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
                try {
                    val output = Tasks.await(recognizer.process(InputImage.fromBitmap(image, 0)))
                    job.ensureActive()
                    ZhuliWallet.candidate(output.textBlocks.flatMap { block -> block.lines.map { it.text } })
                } finally {
                    recognizer.close()
                }
            } finally {
                image.recycle()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            // 设备不支持识别组件时仍可手动记录，不影响电费或主界面。
            null
        }
    }
}
