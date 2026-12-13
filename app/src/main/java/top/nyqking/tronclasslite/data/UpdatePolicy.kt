package top.nyqking.tronclasslite.data

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.InputStream
import java.io.OutputStream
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

/** Pure policy, shared by the network path and offline tests. */
internal object UpdatePolicy {
    const val MAX_MANIFEST = 512 * 1024L
    const val MAX_APK = 128 * 1024 * 1024L
    private val sha256 = Regex("[a-fA-F0-9]{64}")

    fun https(value: String, base: URL? = null): URL {
        val uri = try {
            URL(base, value.trim()).toURI()
        } catch (_: Exception) {
            null
        }
        if (value.isBlank() || uri == null || !uri.scheme.equals("https", true) ||
            uri.host.isNullOrBlank() || uri.rawUserInfo != null || uri.port > 65535
        ) throw ApiException("更新链接必须为有效的 HTTPS 地址")
        return uri.toURL()
    }

    fun parse(raw: String, source: URL, currentCode: Int, currentName: String): UpdateCheckResult {
        val root = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull()
            ?: throw ApiException("更新清单不是有效的 JSON 对象")
        val code = root.str("versionCode", "version_code")?.let {
            it.toIntOrNull()?.takeIf { n -> n > 0 } ?: throw ApiException("更新清单版本号无效")
        } ?: 0
        val name = root.str("versionName", "version_name", "version", "tag_name", "name")
            ?.removePrefix("v")?.removePrefix("V").orEmpty()
        if (name.length > 100 || (code == 0 &&
                (!name.matches(Regex("[0-9]+([.][0-9]+){0,3}")) || name.split('.').any { it.toIntOrNull() == null }))
        ) throw ApiException("更新清单版本信息无效")

        val newer = if (code > 0) code > currentCode else compareSemver(name, currentName) > 0
        if (!newer) return UpdateCheckResult.UpToDate(currentName, currentCode, name.ifBlank { null })

        var target = root.str("downloadUrl", "download_url", "apk_url", "url")
        var expected = root.str("sha256")
        // GitHub's top-level 'url' is the release API itself, never the APK.
        if (root.has("assets")) {
            val assets = root["assets"]?.takeIf { it.isJsonArray }?.asJsonArray
            val apk = assets?.asList().orEmpty()
                .filter { it.isJsonObject }
                .map { it.asJsonObject }
                .filter { it.str("browser_download_url")?.endsWith(".apk", ignoreCase = true) == true }
            val selected = apk.singleOrNull { it.str("name") == "TronClass-Lite-$name.apk" }
                ?: apk.singleOrNull() ?: throw ApiException("发布中没有可唯一识别的 APK")
            target = selected.str("browser_download_url")
            expected = selected.str("digest")?.takeIf { it.startsWith("sha256:") }?.substringAfter(':')
        }

        return UpdateCheckResult.Available(
            AppUpdateInfo(
                versionCode = code,
                versionName = name,
                downloadUrl = https(target.orEmpty(), source).toString(),
                sha256 = digest(expected.orEmpty()),
                changelog = root.str("changelog", "release_notes", "notes", "body").orEmpty(),
                publishedAt = root.str("publishedAt", "published_at", "date").orEmpty().take(10),
                force = root.str("force").toBoolean() || root.str("force_update").toBoolean(),
            )
        )
    }

    private fun JsonObject.str(vararg keys: String): String? = keys.firstNotNullOfOrNull { key ->
        get(key)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun digest(value: String): String {
        if (!sha256.matches(value)) throw ApiException("缺少有效的 APK SHA-256 校验值")
        return value.lowercase()
    }

    fun readBounded(
        input: InputStream,
        output: OutputStream?,
        length: Long,
        limit: Long,
        expected: String? = null,
        progress: (Long) -> Unit = {},
    ) {
        if (length > limit) throw ApiException("更新文件过大")
        val hash = expected?.let {
            digest(it)
            MessageDigest.getInstance("SHA-256")
        }
        val buffer = ByteArray(16 * 1024)
        var count = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            count += n
            if (count > limit || (length >= 0 && count > length)) throw ApiException("更新文件超出大小限制")
            output?.write(buffer, 0, n)
            hash?.update(buffer, 0, n)
            progress(count)
        }
        if (count == 0L || (length >= 0 && count != length)) throw ApiException("更新文件不完整")
        if (hash != null && !hash.digest().joinToString("") { "%02x".format(it) }.equals(expected, true)) {
            throw ApiException("安装包校验未通过（SHA-256 不匹配）")
        }
    }

    fun <T> checkIdentity(
        info: AppUpdateInfo, installedPackage: String, currentCode: Long, installedSigners: Set<T>,
        apkPackage: String, apkCode: Long, apkName: String?, apkSigners: Set<T>,
    ) {
        if (installedPackage != apkPackage || installedSigners.isEmpty() || installedSigners != apkSigners) {
            throw ApiException("安装包与当前应用的包名或签名不一致")
        }
        if (apkCode <= currentCode || (info.versionCode > 0 && info.versionCode.toLong() != apkCode) ||
            (info.versionName.isNotBlank() && info.versionName != apkName)
        ) throw ApiException("安装包版本不符合本次升级")
    }

    private fun compareSemver(remote: String, current: String): Int {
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
}
