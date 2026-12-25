package top.nyqking.tronclasslite.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.webkit.CookieManager
import androidx.core.content.edit
import java.security.KeyStore
import java.util.UUID
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * 本地轻量存储：学校域名、加密的账号绑定与上次首页内容、主题偏好。
 * 全程不保存学校密码，也不连接任何第三方中转服务器。
 */
class Store(context: Context) {
    internal val application = context.applicationContext

    var vibrateOnRollcall: Boolean
        get() = prefs.getBoolean("vibrate_rollcall", true)
        set(value) { prefs.edit { putBoolean("vibrate_rollcall", value) } }

    private val attachmentRoot = java.io.File(context.cacheDir, "attachments")

    internal fun attachmentCache() = AttachmentCache(attachmentRoot, accountKey(baseUrl, userId))

    private val prefs = context.getSharedPreferences("tronclass_lite_store", Context.MODE_PRIVATE)

    val baseUrl: String
        get() = normalizeUrl(runCatching { prefs.getString(KEY_BASE_URL, DEFAULT_BASE_URL) }.getOrNull().orEmpty())

    @Volatile
    var userId: Long = 0
        private set

    private val binding = SchoolBinding { create ->
        synchronized(keyLock) {
            val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val existing = keys.getKey(ALIAS, null) as? SecretKey
            if (existing != null) return@synchronized existing
            check(create)
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                init(
                    KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build(),
                )
            }.generateKey()
        }
    }

    private fun SharedPreferences.Editor.forgetLegacy() = remove(KEY_COOKIE).remove(KEY_USER_ID).remove(KEY_USER_NAME)

    /** 仅获得待校验的账号，不把本地数据当登录结果。升级时不得重新注入失去属性的裸 Cookie。 */
    internal suspend fun expectedUser(): Long? = sessionEpoch.io { ticket ->
        val old = prefs.all
        val stored = if (KEY_BINDING in old) (old[KEY_BINDING] as? String).orEmpty() else null
        val pending = binding.recover(
            baseUrl, stored, old[KEY_USER_ID] as? Long, !(old[KEY_COOKIE] as? String).isNullOrBlank(),
        )
        if (pending?.ciphertext != stored || KEY_COOKIE in old || KEY_USER_ID in old || KEY_USER_NAME in old) {
            sessionEpoch.write(ticket) {
                prefs.edit { forgetLegacy().putString(KEY_BINDING, pending?.ciphertext) }
            }
        }
        pending?.uid
    }

    // 慢操作在后台；切站、离开登录页或退出后不得提交迟到的验证结果。
    internal suspend fun prepareBinding(id: Long): String? = sessionEpoch.io {
        runCatching {
            CookieManager.getInstance().flush()
            binding.seal(baseUrl, id)
        }.getOrNull()
    }

    private val homeFile = AtomicFile(java.io.File(application.filesDir, "home_v1"))

    /** 上次同步的首页内容。解不开或格式不对都当作没有，等联网后重新同步。 */
    internal suspend fun readHome(id: Long): CachedHome? = sessionEpoch.io {
        runCatching { HomeCache.decode(binding.openText(baseUrl, id, homeFile.readFully().decodeToString())) }.getOrNull()
    }

    internal suspend fun saveHome(value: CachedHome) = sessionEpoch.io { ticket ->
        val sealed = runCatching { binding.sealText(baseUrl, userId, HomeCache.encode(value)) }.getOrNull() ?: return@io
        sessionEpoch.write(ticket) {
            val out = runCatching { homeFile.startWrite() }.getOrNull() ?: return@write
            runCatching { out.write(sealed.toByteArray()) }
                .onSuccess { homeFile.finishWrite(out) }.onFailure { homeFile.failWrite(out) }
        }
    }

    internal fun activate(ticket: Long, id: Long, sealed: String? = null) = synchronized(sessionEpoch) {
        sessionEpoch.requireCurrent(ticket)
        sessionEpoch.advance {
            if (sealed != null) prefs.edit { forgetLegacy().putString(KEY_BINDING, sealed) }
            userId = id
        }
    }

    internal fun accountPreferences() = AccountPreferences(
        accountKey(baseUrl, userId),
        read = { prefs.getString(it, null) },
        write = { key, value -> prefs.edit { putString(key, value) } },
    )

    private val tonePrefs = context.getSharedPreferences("course_tone", Context.MODE_PRIVATE)

    internal fun courseTonePreferences(): CourseTonePreferences {
        check(userId > 0)
        return CourseTonePreferences(
            baseUrl, userId,
            read = { key -> runCatching { tonePrefs.getString(key, null) }.getOrNull() },
            write = { key, value -> tonePrefs.edit { putString(key, value) } },
        )
    }

    var themeMode: String
        get() = prefs.getString(KEY_THEME, "auto").orEmpty().ifBlank { "auto" }
        set(value) {
            prefs.edit { putString(KEY_THEME, value) }
        }

    var updateUrl: String
        get() = prefs.getString(KEY_UPDATE_URL, DEFAULT_UPDATE_URL).orEmpty()
            .trim()
            .ifBlank { DEFAULT_UPDATE_URL }
        set(value) {
            val cleaned = value.trim().ifBlank { DEFAULT_UPDATE_URL }
            prefs.edit { putString(KEY_UPDATE_URL, normalizeUrlKeepPath(cleaned)) }
        }

    var ignoredUpdateVersion: String
        get() = prefs.getString(KEY_IGNORED_UPDATE_VER, "").orEmpty()
        set(value) {
            prefs.edit { putString(KEY_IGNORED_UPDATE_VER, value.trim()) }
        }

    val deviceId: String
        get() {
            val saved = prefs.getString(KEY_DEVICE_ID, null)
            if (!saved.isNullOrBlank()) return saved
            val fresh = UUID.randomUUID().toString()
            prefs.edit { putString(KEY_DEVICE_ID, fresh) }
            return fresh
        }

    internal fun clearSession(site: String = baseUrl) = sessionEpoch.advance {
        userId = 0
        homeFile.delete()
        prefs.edit { forgetLegacy().remove(KEY_BINDING).putString(KEY_BASE_URL, site) }
    }

    // Activity 重建后不同 Store 实例仍共享同一个偏好文件及 WebView，写入门禁也必须共用。
    internal val sessionEpoch get() = sharedEpoch

    companion object {
        private val sharedEpoch = SessionEpoch()
        private val keyLock = Any()
        const val DEFAULT_BASE_URL = "https://1906.usst.edu.cn"
        const val DEFAULT_UPDATE_URL = "https://ywcx.nyqking.top/lite/latest.json"
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_BINDING = "school_binding_v1"
        private const val ALIAS = "tronclass_lite.school.v1"
        private const val KEY_COOKIE = "cookie"
        private const val KEY_USER_ID = "user_id"
        private const val KEY_USER_NAME = "user_name"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_THEME = "theme_mode"
        private const val KEY_UPDATE_URL = "update_url"
        private const val KEY_IGNORED_UPDATE_VER = "ignored_update_ver"

        fun normalizeUrl(raw: String): String {
            var s = raw.trim().trimEnd('/')
            if (s.isBlank()) return DEFAULT_BASE_URL
            if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) {
                s = "https://$s"
            }
            // 兼容 beta.1 中手动保存的登录入口，不能把 /login 拼到 API 前面。
            if (SchoolSession.sameOrigin(DEFAULT_BASE_URL, s) &&
                java.net.URI(s).let { it.rawQuery == null && it.rawFragment == null &&
                    it.rawPath.matches(Regex("(/login)*", RegexOption.IGNORE_CASE)) }
            ) return DEFAULT_BASE_URL
            return s
        }

        fun normalizeUrlKeepPath(raw: String): String {
            val s = raw.trim()
            if (s.isBlank()) return DEFAULT_UPDATE_URL
            // Preserve explicit schemes (even unsupported ones) for UpdatePolicy to reject.
            // A bare host:port is not a URI scheme.
            val scheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*:").containsMatchIn(s)
            val hostPort = Regex("^[^:/?#]+:[0-9]+(?:[/#?]|$)").containsMatchIn(s)
            return if (scheme && !hostPort) s else "https://$s"
        }
    }
}
