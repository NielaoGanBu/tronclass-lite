package top.nyqking.tronclasslite.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection

object AppUpdater {
    private const val UA = "TronClassLite-Updater/2.0"

    suspend fun check(
        manifestUrl: String,
        currentVersionCode: Int,
        currentVersionName: String,
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        try {
            get(Store.normalizeUrlKeepPath(manifestUrl), 12_000) { conn ->
                val body = ByteArrayOutputStream()
                conn.inputStream.use {
                    UpdatePolicy.readBounded(it, body, conn.contentLengthLong, UpdatePolicy.MAX_MANIFEST)
                }
                UpdatePolicy.parse(body.toString("UTF-8"), conn.url, currentVersionCode, currentVersionName)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            UpdateCheckResult.Failed(e.message ?: "更新清单无效")
        } catch (_: Exception) {
            UpdateCheckResult.Failed("无法连接更新服务器，请检查更新源或网络")
        }
    }

    // Check every hop before connecting; a final-URL check alone allows a cleartext request.
    private fun <T> get(address: String, timeout: Int, read: (HttpURLConnection) -> T): T {
        var url = UpdatePolicy.https(address)
        repeat(6) {
            val conn = url.openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 12_000
                conn.readTimeout = timeout
                conn.instanceFollowRedirects = false
                conn.useCaches = false
                conn.setRequestProperty("User-Agent", UA)
                conn.setRequestProperty("Cache-Control", "no-cache")
                when (val code = conn.responseCode) {
                    200 -> return read(conn)
                    301, 302, 303, 307, 308 ->
                        url = UpdatePolicy.https(conn.getHeaderField("Location").orEmpty(), url)
                    else -> throw ApiException("更新请求失败（HTTP $code）")
                }
            } finally {
                conn.disconnect()
            }
        }
        throw ApiException("更新链接重定向过多")
    }

    suspend fun downloadApk(
        context: Context,
        info: AppUpdateInfo,
        onProgress: (Float) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        // Give each attempt its own path, including while the system installer reads a prior file.
        val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        dir.listFiles()?.filter { it.isFile && it.lastModified() < cutoff }?.forEach { it.delete() }
        val file = File.createTempFile("TronClass-Lite-", ".apk", dir)
        val job = currentCoroutineContext()
        try {
            get(info.downloadUrl, 120_000) { conn ->
                val total = conn.contentLengthLong
                conn.inputStream.use { input ->
                    file.outputStream().use { out ->
                        UpdatePolicy.readBounded(input, out, total, UpdatePolicy.MAX_APK, info.sha256) { done ->
                            job.ensureActive()
                            if (total > 0) onProgress(done.toFloat() / total)
                        }
                    }
                }
            }
            onProgress(1f)
            file
        } catch (e: Exception) {
            file.delete()
            if (e is CancellationException || e is ApiException) throw e
            throw ApiException("下载安装包失败，请检查网络和存储空间")
        }
    }

    @Suppress("DEPRECATION")
    private fun verifyArchive(context: Context, apkFile: File, info: AppUpdateInfo) {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
            else PackageManager.GET_SIGNATURES
        val installed = pm.getPackageInfo(context.packageName, flags)
        val archive = pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            ?: throw ApiException("无法验证安装包")
        fun PackageInfo.version() = if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()
        fun PackageInfo.signers(): Set<Signature> = if (Build.VERSION.SDK_INT >= 28) {
            signingInfo?.apkContentsSigners.orEmpty().toSet()
        } else signatures.orEmpty().toSet()
        UpdatePolicy.checkIdentity(
            info, installed.packageName, installed.version(), installed.signers(),
            archive.packageName, archive.version(), archive.versionName, archive.signers(),
        )
    }

    suspend fun installApk(context: Context, apkFile: File, info: AppUpdateInfo): Boolean {
        // Re-check the cached file on return from Settings as well as the initial install.
        withContext(Dispatchers.IO) {
            apkFile.inputStream().use { input ->
                UpdatePolicy.readBounded(input, null, apkFile.length(), UpdatePolicy.MAX_APK, info.sha256)
            }
            verifyArchive(context, apkFile, info)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(permIntent)
            return false
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return true
    }
}
