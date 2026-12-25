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
    class HttpFailure(val status: Int) : IOException("学校服务响应异常")
    class SignInRequired : IOException("学校需要再次确认身份")
    class Response(
        val status: Int,
        val location: String?,
        val body: String,
        val setCookies: List<String> = emptyList(),
        val contentType: String? = null,
        val serverMillis: Long = 0L,
    )

    interface Transport {
        fun getCookies(url: String): String
        fun setCookie(url: String, value: String)
        fun flushCookies() {}
        fun send(url: String, body: String?, cookies: String): Response
        fun sendAddition(url: String, body: String, cookies: String, guard: () -> Unit): Response =
            throw IllegalStateException("该传输未启用加选")
    }

    internal class SchoolHttps(private val tunnel: DormTunnel? = null) : Transport {
        override fun getCookies(url: String) = CookieManager.getInstance().getCookie(url).orEmpty()
        override fun setCookie(url: String, value: String) = CookieManager.getInstance().setCookie(url, value)
        override fun flushCookies() = CookieManager.getInstance().flush()
        override fun sendAddition(url: String, body: String, cookies: String, guard: () -> Unit) =
            SelectionPost.send(url, body, cookies, guard)

        override fun send(url: String, body: String?, cookies: String): Response {
            val uri = URI(url)
            if (uri.host == Service.DORM.host && tunnel != null) {
                require(body == null)
                return tunnel.get(url, cookies)
            }
            val connection = uri.toURL().openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                val dorm = url.startsWith(DORM + "/")
                connection.connectTimeout = if (dorm) 5_000 else 10_000
                connection.readTimeout = if (dorm) 7_000 else 15_000
                connection.setRequestProperty("User-Agent", USER_AGENT)
                if (url == DORM_FEES) {
                    connection.setRequestProperty("Accept", "application/json")
                    connection.setRequestProperty("Cache-Control", "no-store")
                }
                if (cookies.isNotBlank()) connection.setRequestProperty("Cookie", cookies)
                if (body != null) {
                    val bytes = body.toByteArray(Charsets.UTF_8)
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.setRequestProperty("Accept", "application/json, text/javascript, */*")
                    connection.setRequestProperty("X-Requested-With", "XMLHttpRequest")
                    connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                    connection.setRequestProperty("Origin", JWGL)
                    val referrer = if (uri.rawPath.startsWith(SelectionPost.PREFIX)) SelectionRound.ENTRY
                        else "$JWGL/jwglxt/xtgl/index_initMenu.html"
                    connection.setRequestProperty("Referer", referrer)
                    connection.setFixedLengthStreamingMode(bytes.size)
                    connection.outputStream.use { it.write(bytes) }
                }
                val status = connection.responseCode
                val updates = connection.headerFields.entries.filter { it.key.equals("Set-Cookie", true) }.flatMap { it.value }
                val page = if (status == 200) connection.inputStream.bufferedReader(Charsets.UTF_8).use { input ->
                    val result = StringBuilder()
                    val buffer = CharArray(8192)
                    val limit = if (url == DORM_FEES) 128 * 1024 else 8 * 1024 * 1024
                    while (true) {
                        val n = input.read(buffer)
                        if (n == -1) break
                        if (result.length + n > limit) throw IOException("校方响应过大")
                        result.append(buffer, 0, n)
                    }
                    result.toString().removePrefix("\uFEFF")
                } else ""
                return Response(status, connection.getHeaderField("Location"), page, updates, connection.contentType, connection.date)
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun exchange(url: String, body: String? = null, dorm: Boolean = false): Response {
        ensureCurrent()
        require(if (dorm) body == null && trustedDorm(url) else trusted(url))
        val response = transport.send(url, body, transport.getCookies(url))
        ensureCurrent()
        // 正方教务对未认证的 XMLHttpRequest 返回空正文 901。只对教务站执行一次 SSO 恢复。
        val expired = response.status == 401 || response.status == 403 ||
            (response.status == 901 && URI(url).host == Service.ACADEMIC.host)
        if (expired && !dorm) throw SignInRequired()
        if (!expired && response.status !in 200..399) throw HttpFailure(response.status)
        for (header in response.setCookies) {
            ensureCurrent()
            // 宿舍业务站的 Cookie 不能扩展到学校父域，也不能覆盖教务、畅课或认证站。
            if (dorm && URI(url).host == Service.DORM.host && !dormCookieIsLocal(header)) continue
            transport.setCookie(url, header)
        }
        // Apply school-issued cookie rotations/deletions before the single dorm SSO attempt.
        if (expired) throw SignInRequired()
        return response
    }

    /** 只让 GET 经过学校 CAS 跳转。遇到登录页或需要脚本时交还给可见的 WebView。 */
    fun resume(service: Service) { followSchoolLogin(service, service.entry) }

    // A stale dorm homepage can return a generic HTTP 200 shell without ever contacting CAS.
    // A second entry is allowed only if CAS has not yet been tried and has its own cookies.
    fun resumeDorm(): Boolean = followSchoolLogin(Service.DORM, Service.DORM.entry)

    fun tryDormCas(): Boolean {
        ensureCurrent()
        if (transport.getCookies(DORM_LOGIN).isBlank()) return false
        followSchoolLogin(Service.DORM, DORM_LOGIN)
        return true
    }

    fun flushCookies() {
        ensureCurrent()
        try { transport.flushCookies() } catch (e: java.util.concurrent.CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            // A WebView storage failure shouldn't discard a verified live reading.
            ensureCurrent()
        }
    }

    /** 只接收校方主框架的宿舍回跳，不读取表单，票据仅用于此轮原站 GET。 */
    fun finishDormLogin(callback: String) {
        if (!Service.DORM.returned(callback)) throw SignInRequired()
        followSchoolLogin(Service.DORM, callback)
    }

    private fun followSchoolLogin(service: Service, first: String): Boolean {
        var url = first
        val visited = mutableSetOf<String>()
        var allowHomeReturn = false
        repeat(12) {
            if (!visited.add(url)) {
                // CAS 票据回调写入 Cookie 后可再跳转一次到最初的干净首页。
                if (!allowHomeReturn || url != service.entry) throw SignInRequired()
                allowHomeReturn = false
            }
            val reply = exchange(url, dorm = service == Service.DORM)
            if (reply.status == 200) {
                if (URI(url).host != service.host || URI(url).port == 8600 || isLoginPage(reply.body) ||
                    "login_slogin" in URI(url).path.orEmpty()
                ) throw SignInRequired()
                return visited.any { URI(it).host == "ids6.usst.edu.cn" }
            }
            if (reply.status !in redirects || reply.location.isNullOrBlank()) throw SignInRequired()
            if (service != Service.ACADEMIC && URI(url).host == service.host && URI(url).port != 8600 &&
                url != service.entry && reply.setCookies.isNotEmpty()) {
                allowHomeReturn = true
            }
            url = runCatching { URI(url).resolve(reply.location).toASCIIString() }.getOrNull() ?: throw SignInRequired()
            url = service.navigation(url) ?: throw SignInRequired()
        }
        throw SignInRequired()
    }

    /** 固定的本人查询。接口重定向只代表会话失效，不携带 API 请求跟跳。 */
    fun dormFees(): Response {
        val reply = exchange(DORM_FEES, dorm = true)
        if (reply.status in redirects || isLoginPage(reply.body)) throw SignInRequired()
        return reply
    }

    private fun encode(form: Map<String, String>) = form.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }

    fun selectionPage(): Response {
        val result = exchange(SelectionRound.ENTRY)
        if (result.status != 200 || isLoginPage(result.body)) throw SignInRequired()
        return result
    }

    /** 绑定本次核验的站内会话，包括等待连接和真正写出请求体之前。 */
    fun selectionGuard(): () -> Unit {
        val url = JWGL + SelectionPost.ADD
        val before = transport.getCookies(url).takeIf { it.isNotBlank() } ?: throw SignInRequired()
        return {
            ensureCurrent()
            if (transport.getCookies(url) != before) throw SignInRequired()
        }
    }

    fun submitSelection(form: Map<String, String>, current: () -> Unit): Response {
        val url = JWGL + SelectionPost.ADD
        val cookies = transport.getCookies(url)
        current()
        val response = transport.sendAddition(url, encode(form), cookies, current)
        ensureCurrent()
        if (response.status in setOf(401, 403, 901) || response.status in redirects || isLoginPage(response.body))
            throw SignInRequired()
        if (response.status != 200) throw HttpFailure(response.status)
        for (header in response.setCookies) {
            ensureCurrent()
            transport.setCookie(url, header)
        }
        return response
    }

    fun read(path: String, form: Map<String, String>?): String {
        require(path.startsWith("/jwglxt/") && ".." !in path && '#' !in path)
        if (path.startsWith(SelectionPost.PREFIX)) {
            require(path in setOf(SelectionPost.TITLE, SelectionPost.CONFLICT) ||
                SelectionRead.entries.any { path.substringBefore('?') == it.path })
        }
        val result = exchange(JWGL + path, form?.let(::encode))
        if (result.status != 200 || isLoginPage(result.body)) throw SignInRequired()
        return result.body
    }

    enum class Service(val entry: String, val host: String) {
        ACADEMIC("https://jwgl.usst.edu.cn/sso/jziotlogin", "jwgl.usst.edu.cn"),
        CLASSROOM("https://1906.usst.edu.cn/login", "1906.usst.edu.cn"),
        DORM("https://ssgl.usst.edu.cn/", "ssgl.usst.edu.cn");

        // 宿舍认证只允许其自己的 HTTPS 站点和统一身份认证，不扩大畅课、教务的信任范围。
        fun navigation(url: String): String? = if (this == DORM) {
            url.takeIf {
                trustedDorm(it) && URI(it).path.orEmpty().split('/').none { part -> part.equals("api", ignoreCase = true) }
            }
        } else schoolNavigation(url)

        fun returned(url: String): Boolean {
            if (navigation(url) != url) return false
            val uri = URI(url)
            if (uri.host != host || uri.port == 8600) return false
            return when (this) {
                ACADEMIC -> uri.path.orEmpty().startsWith("/jwglxt/") && "login" !in uri.path
                DORM -> uri.rawFragment == null && (uri.rawPath.isNullOrEmpty() || uri.rawPath == "/" ||
                    uri.rawPath.equals("/default.aspx", ignoreCase = true))
                CLASSROOM -> false
            }
        }
    }

    companion object {
        const val JWGL = "https://jwgl.usst.edu.cn"
        const val CLASSROOM = "https://1906.usst.edu.cn"
        private const val DORM = "https://ssgl.usst.edu.cn"
        const val DORM_FEES = "$DORM/api/Voucher/GetDormElectricityFees"
        // 宿舍首页匿名 302 返回的统一认证 service。外网时 WebView 只加载认证站。
        const val DORM_LOGIN = "https://ids6.usst.edu.cn/authserver/login?service=https%3A%2F%2Fssgl.usst.edu.cn%2Fdefault.aspx"
        internal const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private val hosts = setOf("jwgl.usst.edu.cn", "ids6.usst.edu.cn", "ehall.usst.edu.cn", "1906.usst.edu.cn")
        private val redirects = setOf(301, 302, 303, 307, 308)
        private fun dormCookieIsLocal(header: String): Boolean =
            header.split(';').drop(1).all { attribute ->
                !attribute.substringBefore('=').trim().equals("domain", ignoreCase = true) ||
                    attribute.substringAfter('=', "").trim().trim('"').removePrefix(".").equals(Service.DORM.host, ignoreCase = true)
            }

        private fun trustedDorm(url: String): Boolean = runCatching {
            val u = URI(url).parseServerAuthority()
            u.scheme == "https" && u.rawUserInfo == null && (u.port == -1 || u.port == 443) &&
                (u.host == Service.DORM.host ||
                    (u.host == "ids6.usst.edu.cn" && u.normalize().path.orEmpty().startsWith("/authserver/")))
        }.getOrDefault(false)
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
            // 畅课的 CAS 中间页使用独立端口，不能将它当成已登录的畅课首页。
            val broker = u.host == "1906.usst.edu.cn" && u.port == 8600 &&
                u.normalize().rawPath.startsWith("/auth/realms/usst/")
            u.scheme == "https" && u.host in hosts && u.rawUserInfo == null &&
                (u.port == -1 || u.port == 443 || broker)
        }.getOrDefault(false)
    }
}
