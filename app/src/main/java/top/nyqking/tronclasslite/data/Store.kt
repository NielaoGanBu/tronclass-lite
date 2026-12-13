package top.nyqking.tronclasslite.data

import android.content.Context
import java.util.UUID

/**
 * 本地轻量存储：学校域名、WebView 登录获取的会话 Cookie、当前用户信息与主题偏好。
 * 全程不保存学校密码，也不连接任何第三方中转服务器。
 */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("tronclass_lite_store", Context.MODE_PRIVATE)

    var baseUrl: String
        get() = normalizeUrl(prefs.getString(KEY_BASE_URL, DEFAULT_BASE_URL).orEmpty())
        set(value) {
            val next = normalizeUrl(value)
            if (next == baseUrl) return
            sessionEpoch.advance {
                prefs.edit().putString(KEY_BASE_URL, next)
                    .remove(KEY_COOKIE).remove(KEY_USER_ID).remove(KEY_USER_NAME).apply()
            }
        }

    var cookie: String
        get() = prefs.getString(KEY_COOKIE, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_COOKIE, value.trim()).apply()
        }

    var userId: Long
        get() = prefs.getLong(KEY_USER_ID, 0L)
        set(value) {
            prefs.edit().putLong(KEY_USER_ID, value).apply()
        }

    var userName: String
        get() = prefs.getString(KEY_USER_NAME, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_USER_NAME, value).apply()
        }

    var themeMode: String
        get() = prefs.getString(KEY_THEME, "auto").orEmpty().ifBlank { "auto" }
        set(value) {
            prefs.edit().putString(KEY_THEME, value).apply()
        }

    var updateUrl: String
        get() = prefs.getString(KEY_UPDATE_URL, DEFAULT_UPDATE_URL).orEmpty()
            .trim()
            .ifBlank { DEFAULT_UPDATE_URL }
        set(value) {
            val cleaned = value.trim().ifBlank { DEFAULT_UPDATE_URL }
            prefs.edit().putString(KEY_UPDATE_URL, normalizeUrlKeepPath(cleaned)).apply()
        }

    var ignoredUpdateVersion: String
        get() = prefs.getString(KEY_IGNORED_UPDATE_VER, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_IGNORED_UPDATE_VER, value.trim()).apply()
        }

    val deviceId: String
        get() {
            val saved = prefs.getString(KEY_DEVICE_ID, null)
            if (!saved.isNullOrBlank()) return saved
            val fresh = UUID.randomUUID().toString()
            prefs.edit().putString(KEY_DEVICE_ID, fresh).apply()
            return fresh
        }

    fun clearSession() = sessionEpoch.advance {
        prefs.edit()
            .remove(KEY_COOKIE)
            .remove(KEY_USER_ID)
            .remove(KEY_USER_NAME)
            .apply()
    }

    // Activity 重建后不同 Store 实例仍共享同一个偏好文件及 WebView，写入门禁也必须共用。
    internal val sessionEpoch get() = sharedEpoch

    companion object {
        private val sharedEpoch = SessionEpoch()
        const val DEFAULT_BASE_URL = "https://1906.usst.edu.cn"
        const val DEFAULT_UPDATE_URL = "https://ywcx.nyqking.top/lite/latest.json"
        private const val KEY_BASE_URL = "base_url"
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
            if (!s.startsWith("http://") && !s.startsWith("https://")) {
                s = "https://$s"
            }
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
