package top.nyqking.kb

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.io.OutputStream

/** 独立组件和路径，不会覆盖宿主的附件或 APK 授权。 */
class ScheduleExportProvider : FileProvider() {
    companion object {
        private fun directory(ctx: Context) = File(ctx.cacheDir, "schedule/exports")

        internal fun clear(ctx: Context, before: Long = Long.MAX_VALUE) {
            directory(ctx).listFiles()?.filter { it.isFile && it.lastModified() < before }?.forEach { it.delete() }
        }

        /** 同时分享两份课表或备份时，旧 URI 只能读到当时那一份。 */
        internal fun share(
            ctx: Context,
            extension: String,
            mime: String,
            title: String,
            chooser: String,
            write: (OutputStream) -> Unit,
        ): Intent {
            val dir = directory(ctx).apply { mkdirs() }
            clear(ctx, System.currentTimeMillis() - 24 * 60 * 60_000L)
            val file = File.createTempFile("上理助手-", ".$extension", dir)
            try {
                file.outputStream().use(write)
                val uri = getUriForFile(ctx, "${ctx.packageName}.schedule.exports", file)
                val send = Intent(Intent.ACTION_SEND)
                    .setType(mime)
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .putExtra(Intent.EXTRA_SUBJECT, title)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                send.clipData = ClipData.newUri(ctx.contentResolver, title, uri)
                return Intent.createChooser(send, chooser).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {
                file.delete()
                throw e
            }
        }
    }
}
