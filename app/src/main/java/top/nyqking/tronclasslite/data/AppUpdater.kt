package top.nyqking.tronclasslite.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class AppUpdateInfo(
    val versionCode: Int = 0,
    val versionName: String = "",
    val downloadUrl: String = "",
    val changelog: String = "",
    val publishedAt: String = "",
    val force: Boolean = false,
    val sha256: String = "",
)

sealed interface UpdateCheckResult {
    data class Available(val info: AppUpdateInfo) : UpdateCheckResult
    data class UpToDate(
        val currentVersionName: String,
        val currentVersionCode: Int,
        val latestVersionName: String? = null,
    ) : UpdateCheckResult
    data class Failed(val message: String) : UpdateCheckResult
}

object AppUpdater {
    private const val UA = "TronClassLite-Updater/2.0"

    suspend fun check(
        manifestUrl: String,
        currentVersionCode: Int,
        currentVersionName: String,
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val targetUrl = Store.normalizeUrlKeepPath(manifestUrl)
        val conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12_000
            readTimeout = 12_000
            instanceFollowRedirects = true
            useCaches = false
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Accept", "application/json, text/plain, */*")
            setRequestProperty("Cache-Control", "no-cache")
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code == 404) {
                return@withContext UpdateCheckResult.Failed("更新源暂未部署清单文件（HTTP 404）")
            }
            if (code !in 200..299) {
                return@withContext UpdateCheckResult.Failed("检查更新失败（HTTP $code）")
            }
            val parsed = parseManifest(body, targetUrl)
                ?: return@withContext UpdateCheckResult.Failed("更新清单格式无法识别")

            val hasNewCode = parsed.versionCode > 0 && parsed.versionCode > currentVersionCode
            val hasNewSemver = parsed.versionName.isNotBlank() &&
                compareSemver(parsed.versionName, currentVersionName) > 0
            val isNewer = hasNewCode || (parsed.versionCode <= 0 && hasNewSemver)

            if (isNewer && parsed.downloadUrl.isNotBlank()) {
                UpdateCheckResult.Available(parsed)
            } else {
                UpdateCheckResult.UpToDate(
                    currentVersionName = currentVersionName,
                    currentVersionCode = currentVersionCode,
                    latestVersionName = parsed.versionName.ifBlank { null },
                )
            }
        } catch (e: Exception) {
            UpdateCheckResult.Failed("无法连接更新服务器：${e.message?.take(60) ?: "网络异常"}")
        } finally {
            conn.disconnect()
        }
    }

    suspend fun downloadApk(
        context: Context,
        info: AppUpdateInfo,
        onProgress: (Float) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val safeVer = info.versionName.replace(Regex("[^0-9A-Za-z._-]"), "_").ifBlank { "latest" }
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        // 清理旧安装包，避免缓存积累
        dir.listFiles()?.forEach { old -> runCatching { old.delete() } }
        val destFile = File(dir, "TronClass-Lite-$safeVer.apk")

        val conn = (URL(info.downloadUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 120_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", UA)
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw ApiException("下载安装包失败（HTTP $code）")
            }
            val total = conn.contentLengthLong
            val digest = if (info.sha256.isNotBlank()) MessageDigest.getInstance("SHA-256") else null
            conn.inputStream.use { input ->
                FileOutputStream(destFile).use { out ->
                    val buf = ByteArray(16 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        digest?.update(buf, 0, n)
                        done += n
                        if (total > 0L) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                    onProgress(1f)
                }
            }
            if (digest != null) {
                val actualHex = digest.digest().joinToString("") { "%02x".format(it) }
                val expected = info.sha256.trim().lowercase()
                if (actualHex != expected) {
                    runCatching { destFile.delete() }
                    throw ApiException("安装包校验未通过（SHA-256 不匹配）")
                }
            }
            destFile
        } catch (e: Exception) {
            runCatching { destFile.delete() }
            throw e
        } finally {
            conn.disconnect()
        }
    }

    fun installApk(context: Context, apkFile: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(permIntent) }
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

    private fun parseManifest(rawJson: String, manifestUrl: String): AppUpdateInfo? {
        val root = runCatching { JsonParser.parseString(rawJson).asJsonObject }.getOrNull() ?: return null

        // 1) 标准 latest.json 格式
        var verName = root.str("versionName") ?: root.str("version_name") ?: root.str("version")
        val verCode = root.int("versionCode").takeIf { it > 0 } ?: root.int("version_code")
        var dlUrl = root.str("downloadUrl") ?: root.str("download_url") ?: root.str("apk_url") ?: root.str("url")
        val notes = root.str("changelog")
            ?: root.str("release_notes")
            ?: root.str("notes")
            ?: root.str("body")
            ?: ""
        val published = root.str("publishedAt") ?: root.str("published_at") ?: root.str("date") ?: ""
        val force = root.bool("force") || root.bool("force_update")
        val sha = root.str("sha256") ?: ""

        // 2) 兼容 GitHub Releases API JSON
        if (verName.isNullOrBlank()) {
            val tag = root.str("tag_name") ?: root.str("name")
            if (!tag.isNullOrBlank()) verName = tag.removePrefix("v").removePrefix("V")
        }
        if (dlUrl.isNullOrBlank() && root.has("assets") && root.get("assets").isJsonArray) {
            val assets = root.getAsJsonArray("assets")
            for (el in assets) {
                val a = el.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val u = a.str("browser_download_url") ?: continue
                if (u.endsWith(".apk", ignoreCase = true)) {
                    dlUrl = u
                    break
                }
            }
            if (dlUrl.isNullOrBlank()) dlUrl = root.str("html_url")
        }

        if (verName.isNullOrBlank() && verCode <= 0) return null
        val resolvedDl = resolveDownloadUrl(dlUrl.orEmpty(), manifestUrl)
        return AppUpdateInfo(
            versionCode = verCode,
            versionName = verName.orEmpty().removePrefix("v").removePrefix("V"),
            downloadUrl = resolvedDl,
            changelog = notes.trim(),
            publishedAt = published.take(10),
            force = force,
            sha256 = sha.trim(),
        )
    }

    private fun resolveDownloadUrl(rawUrl: String, manifestUrl: String): String {
        val clean = rawUrl.trim()
        if (clean.isBlank()) return ""
        if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
            return clean
        }
        return runCatching { URL(URL(manifestUrl), clean).toString() }.getOrDefault(clean)
    }

    fun compareSemver(remote: String, current: String): Int {
        val rParts = remote.trim().removePrefix("v").removePrefix("V")
            .split('.', '-', '_').mapNotNull { it.toIntOrNull() }
        val cParts = current.trim().removePrefix("v").removePrefix("V")
            .split('.', '-', '_').mapNotNull { it.toIntOrNull() }
        val maxLen = maxOf(rParts.size, cParts.size)
        for (i in 0 until maxLen) {
            val rv = rParts.getOrElse(i) { 0 }
            val cv = cParts.getOrElse(i) { 0 }
            if (rv != cv) return rv.compareTo(cv)
        }
        return 0
    }

    private fun JsonObject.str(key: String): String? =
        get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString

    private fun JsonObject.int(key: String): Int =
        get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asInt ?: 0

    private fun JsonObject.bool(key: String): Boolean =
        get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asBoolean ?: false
}
