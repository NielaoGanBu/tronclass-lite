package top.nyqking.kb

import android.webkit.CookieManager
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection

/**
 * 只使用学校已颁发的 WebView 会话。认证表单、验证码和二次确认始终在校方网页上完成。
 * 每一跳都向 CookieManager 请求目标 URL 自己的 Cookie，不转发前一个站点的 Cookie。
 */
internal class UsstPortal(
    private val transport: Transport = SchoolHttps(),
    private val ensureCurrent: () -> Unit = {},
) {
    class SignInRequired : IOException("学校需要再次确认身份")
    data class Response(val status: Int, val location: String?, val body: String, val setCookies: List<String> = emptyList())

    interface Transport {
        fun getCookies(url: String): String
        fun setCookie(url: String, value: String)
        fun send(url: String, body: String?, cookies: String): Response
    }

    private class SchoolHttps : Transport {
        override fun getCookies(url: String) = CookieManager.getInstance().getCookie(url).orEmpty()
        override fun setCookie(url: String, value: String) = CookieManager.getInstance().setCookie(url, value)

        override fun send(url: String, body: String?, cookies: String): Response {
            val connection = URI(url).toURL().openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.connectTimeout = 10_000
                connection.readTimeout = 15_000
                connection.setRequestProperty("User-Agent", USER_AGENT)
                if (cookies.isNotBlank()) connection.setRequestProperty("Cookie", cookies)
                if (body != null) {
                    val bytes = body.toByteArray(Charsets.UTF_8)
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.setRequestProperty("Accept", "application/json, text/javascript, */*")
                    connection.setRequestProperty("X-Requested-With", "XMLHttpRequest")
                    connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                    connection.setRequestProperty("Origin", JWGL)
                    connection.setRequestProperty("Referer", "$JWGL/jwglxt/xtgl/index_initMenu.html")
                    connection.setFixedLengthStreamingMode(bytes.size)
                    connection.outputStream.use { it.write(bytes) }
                }
                val status = connection.responseCode
                val updates = connection.headerFields.entries.filter { it.key.equals("Set-Cookie", true) }.flatMap { it.value }
                val page = if (status == 200) connection.inputStream.bufferedReader(Charsets.UTF_8).use { input ->
                    val result = StringBuilder()
                    val buffer = CharArray(8192)
                    while (true) {
                        val n = input.read(buffer)
                        if (n == -1) break
                        if (result.length + n > 8 * 1024 * 1024) throw IOException("教务响应过大")
                        result.append(buffer, 0, n)
                    }
                    result.toString().removePrefix("\uFEFF")
                } else ""
                return Response(status, connection.getHeaderField("Location"), page, updates)
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun exchange(url: String, body: String? = null): Response {
        ensureCurrent()
        require(trusted(url))
        val response = transport.send(url, body, transport.getCookies(url))
        ensureCurrent()
        if (response.status == 401 || response.status == 403) throw SignInRequired()
        if (response.status !in 200..399) throw IOException("校方服务暂不可用")
        for (header in response.setCookies) {
            ensureCurrent()
            transport.setCookie(url, header)
        }
        return response
    }

    /** 只让 GET 经过学校 CAS 跳转。遇到登录页或需要脚本时交还给可见的 WebView。 */
    fun resume(service: Service) {
        var url = service.entry
        val visited = mutableSetOf<String>()
        repeat(12) {
            if (!visited.add(url)) throw SignInRequired()
            val reply = exchange(url)
            if (reply.status == 200) {
                if (URI(url).host != service.host || isLoginPage(reply.body) ||
                    "login_slogin" in URI(url).path.orEmpty()
                ) throw SignInRequired()
                return
            }
            if (reply.status !in redirects || reply.location.isNullOrBlank()) throw SignInRequired()
            url = runCatching { URI(url).resolve(reply.location).toASCIIString() }.getOrNull() ?: throw SignInRequired()
            url = schoolNavigation(url) ?: throw SignInRequired()
        }
        throw SignInRequired()
    }

    fun read(path: String, form: Map<String, String>?): String {
        require(path.startsWith("/jwglxt/") && ".." !in path && '#' !in path)
        val body = form?.entries?.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        val result = exchange(JWGL + path, body)
        if (result.status != 200 || isLoginPage(result.body)) throw SignInRequired()
        return result.body
    }

    enum class Service(val entry: String, val host: String) {
        ACADEMIC("https://jwgl.usst.edu.cn/sso/jziotlogin", "jwgl.usst.edu.cn"),
        CLASSROOM("https://1906.usst.edu.cn/login", "1906.usst.edu.cn"),
    }

    companion object {
        const val JWGL = "https://jwgl.usst.edu.cn"
        const val CLASSROOM = "https://1906.usst.edu.cn"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private val hosts = setOf("jwgl.usst.edu.cn", "ids6.usst.edu.cn", "ehall.usst.edu.cn", "1906.usst.edu.cn")
        private val redirects = setOf(301, 302, 303, 307, 308)
        private fun isLoginPage(body: String) = body.trimStart().startsWith("<") &&
            (body.contains("casLoginForm", true) || body.contains("login_slogin", true) ||
                Regex("""<input\b[^>]*type\s*=\s*["']?password""", RegexOption.IGNORE_CASE).containsMatchIn(body))

        // 两个学校入口都可能返回 http://ehall...，校方网页再用脚本切到 HTTPS。
        // 在请求发出前完成同站升级，原始 service 参数和票据的编码保持不变。
        fun schoolNavigation(url: String): String? {
            if (trusted(url)) return url
            val u = runCatching { URI(url).parseServerAuthority() }.getOrNull() ?: return null
            if (u.scheme != "http" || u.host !in hosts || u.rawUserInfo != null || u.port !in listOf(-1, 80)) return null
            val safe = "https://${u.host}" + url.substringAfter("${u.scheme}://${u.rawAuthority}")
            return safe.takeIf(::trusted)
        }

        fun trusted(url: String): Boolean = runCatching {
            val u = URI(url).parseServerAuthority()
            u.scheme == "https" && u.host in hosts && u.rawUserInfo == null && (u.port == -1 || u.port == 443)
        }.getOrDefault(false)
    }
}
