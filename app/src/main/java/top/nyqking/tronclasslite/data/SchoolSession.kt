package top.nyqking.tronclasslite.data

import java.net.URI
import java.nio.ByteBuffer
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * WebView 是唯一的 Cookie 仓库（含域、路径和到期时间）。持久化的只是预期账号，
 * 不是登录凭据。站点为 GCM 关联数据，不能把绑定搬到另一个学校或另一次安装。
 */
internal class SchoolBinding(private val key: (create: Boolean) -> SecretKey) {
    class Pending(val uid: Long, val ciphertext: String)

    // 新格式损坏时不降级到旧明文。仅迁移预期 ID；是否仍有有效会话必须由学校确认。
    fun recover(site: String, stored: String?, legacyId: Long?, hadCookie: Boolean): Pending? = runCatching {
        when {
            stored != null -> Pending(read(site, stored), stored)
            legacyId != null && hadCookie -> Pending(legacyId, seal(site, legacyId))
            else -> null
        }
    }.getOrNull()

    fun seal(site: String, uid: Long): String {
        require(uid > 0 && SchoolSession.validSite(site))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(true))
        cipher.updateAAD("school/v1:$site".toByteArray())
        check(cipher.iv.size == 12)
        return Base64.getEncoder().encodeToString(
            cipher.iv + cipher.doFinal(ByteBuffer.allocate(8).putLong(uid).array()),
        )
    }

    fun read(site: String, value: String): Long {
        require(value.length == 48 && SchoolSession.validSite(site))
        val data = Base64.getDecoder().decode(value)
        require(data.size == 36)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, data, 0, 12))
        cipher.updateAAD("school/v1:$site".toByteArray())
        return ByteBuffer.wrap(cipher.doFinal(data, 12, 24)).long.also { require(it > 0) }
    }
}

internal object SchoolSession {
    private fun origin(url: String): URI? = runCatching {
        URI(url).parseServerAuthority().takeIf {
            it.scheme.equals("https", true) && !it.host.isNullOrEmpty() &&
                it.rawUserInfo == null && (it.port == -1 || it.port in 1..65535)
        }
    }.getOrNull()

    fun validSite(site: String): Boolean {
        val uri = origin(site) ?: return false
        return uri.rawQuery == null && uri.rawFragment == null &&
            uri.rawPath.orEmpty().matches(Regex("(/[a-zA-Z0-9_-]+)*"))
    }

    fun sameOrigin(site: String, url: String): Boolean {
        val a = origin(site) ?: return false
        val b = origin(url) ?: return false
        return a.host.equals(b.host, true) && a.port.or443() == b.port.or443()
    }

    private fun Int.or443() = if (this == -1) 443 else this

    // 绝不把 5xx、限流、网关错误页、普通跳转当成登出。
    fun expired(code: Int, location: String?): Boolean {
        if (code == 401) return true
        if (code !in 300..399 || location.isNullOrBlank()) return false
        val path = runCatching { URI(location).path }.getOrNull() ?: return false
        return path.split('/').any { it.equals("login", true) || it.equals("auth", true) }
    }

    fun checkLoginPage(body: String) {
        if (body.trimStart().startsWith("<") &&
            Regex("""<form\b[^>]*(?:/login|/auth|loginForm)""", RegexOption.IGNORE_CASE).containsMatchIn(body) &&
            Regex("""<input\b[^>]*type=["']?password""", RegexOption.IGNORE_CASE).containsMatchIn(body)
        ) throw SessionExpiredException()
    }

    // WebView 可能先回调再提交 Cookie。只重试只读校验，仍须两个接口都验证成功。
    suspend fun verifyAfterReturn(verify: suspend () -> UserInfo): UserInfo {
        for (wait in listOf(450L, 1000L)) {
            try {
                return verify()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: SessionExpiredException) {
                // 会话尚未写入。
            } catch (_: ApiException) {
                // CAS 返回过程中可能暂时仍是重定向或中间页。
            }
            kotlinx.coroutines.delay(wait)
        }
        return verify()
    }

    fun profile(html: String, expected: Long?): UserInfo {
        val id = Regex("""\sid=["']userId["'][^>]*\sdata-id=["'](\d+)["']""").find(html)
            ?: Regex("""\sdata-id=["'](\d+)["'][^>]*\sid=["']userId["']""").find(html)
        val uid = id?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0 }
            ?: throw ApiException("暂时无法核实学校账号")
        if (expected != null && uid != expected) throw SessionExpiredException()
        val name = Regex("""id=["']userName["'][^>]*value=["']([^"']+)["']""").find(html)
            ?: Regex("""class=["'][^"']*user-name[^"']*["'][^>]*>([^<]+)<""").find(html)
        return UserInfo(id = uid, name = name?.groupValues?.get(1)?.trim().orEmpty().ifBlank { "同学" })
    }
}
