package top.nyqking.kb

import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink

/** 仅用于一次正式加选。客户端不重定向、不重试，网络拦截器和一次性请求体各自拒绝重放。 */
internal object SelectionPost {
    const val MODULE = "?gnmkdm=N253512"
    const val PREFIX = "/jwglxt/xsxk/"
    const val TITLE = PREFIX + "zzxkyzb_cxXkTitleMsg.html" + MODULE
    const val CONFLICT = PREFIX + "zzxkyzb_cxCtKcZyZzxkYzb.html" + MODULE
    const val ADD = PREFIX + "zzxkyzbjk_xkBcZyZzxkYzb.html" + MODULE

    private val client = OkHttpClient.Builder()
        .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
        .connectTimeout(4, TimeUnit.SECONDS).readTimeout(6, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .addNetworkInterceptor { chain ->
            val body = chain.request().body as? Once ?: throw IOException("无加选授权")
            if (!body.started.compareAndSet(false, true)) throw IOException("禁止重试")
            body.guard()
            chain.proceed(chain.request())
        }.build()

    private class Once(val bytes: ByteArray, val guard: () -> Unit) : RequestBody() {
        val started = AtomicBoolean()
        private val sent = AtomicBoolean()
        override fun contentType() = "application/x-www-form-urlencoded; charset=UTF-8".toMediaType()
        override fun contentLength() = bytes.size.toLong()
        override fun isOneShot() = true
        override fun writeTo(sink: BufferedSink) {
            if (!sent.compareAndSet(false, true)) throw IOException("禁止重复发送")
            guard()
            sink.write(bytes)
        }
    }

    fun send(url: String, form: String, cookies: String, guard: () -> Unit): UsstPortal.Response {
        require(url == UsstPortal.JWGL + ADD && cookies.isNotBlank())
        return execute(Request.Builder().url(url).header("Cookie", cookies), form, guard)
    }

    // 生产入口固定目标主机。测试只构造回环请求以检验 HTTP 断线和重定向行为。
    internal fun execute(builder: Request.Builder, form: String, guard: () -> Unit): UsstPortal.Response {
        val request = builder.header("Accept", "application/json")
            .header("User-Agent", UsstPortal.USER_AGENT).header("X-Requested-With", "XMLHttpRequest")
            .header("Cache-Control", "no-store").header("Origin", UsstPortal.JWGL)
            .header("Referer", SelectionRound.ENTRY)
            .post(Once(form.toByteArray(), guard)).build()
        require(request.url.toString() == UsstPortal.JWGL + ADD ||
            (request.url.host == "127.0.0.1" && request.header("Cookie") == null))
        guard()
        return client.newCall(request).execute().use { reply ->
            guard()
            val data = if (reply.code == 200) {
                val source = checkNotNull(reply.body).source()
                if (source.request(65_537L)) throw IOException("回执过大")
                source.readUtf8().removePrefix("\uFEFF")
            } else ""
            UsstPortal.Response(reply.code, null, data, reply.headers("Set-Cookie"), reply.header("Content-Type"))
        }
    }
}
