package top.nyqking.kb

import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import javax.net.ssl.X509TrustManager
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Only a fresh challenge may switch routes. Never replay an enrollment or a pairing code. */
internal class EnrollmentRoute(
    private val primary: DormIssuer,
    private val alternate: DormIssuer,
) : DormIssuer {
    private var chosen: DormIssuer? = null

    override fun post(path: String, json: String): UsstPortal.Response {
        if (path == "/v1/enroll") {
            val issuer = checkNotNull(chosen)
            chosen = null
            return issuer.post(path, json)
        }
        require(path == "/v1/challenge" && json == "{}")
        chosen = null
        val reply = try {
            primary.post(path, json)
        } catch (e: DormAccessFailure) {
            if (e.problem !in setOf(DormProblem.ENROLL_NETWORK, DormProblem.ENROLL_TIMEOUT,
                    DormProblem.ENROLL_TLS, DormProblem.ENROLL_FAILED)) throw e
            null
        }
        if (reply != null && (reply.status == 403 || reply.status == 429 ||
                (reply.status == 200 && reply.contentType?.substringBefore(';')?.trim().equals("application/json", true)))) {
            chosen = primary
            return reply
        }
        return alternate.post(path, json).also { chosen = alternate }
    }
}

/** Device registration has an isolated HTTP stack with no shared cookies or credentials. */
internal class DeviceIssuer(
    private val host: String,
    address: InetSocketAddress?,
    private val guard: () -> Unit,
    trust: X509TrustManager? = null,
) : DormIssuer {
    private val port = address?.port ?: 443
    private val prefix = if (address == null) "/usst-device" else ""
    private val client = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .cookieJar(CookieJar.NO_COOKIES)
        .protocols(listOf(Protocol.HTTP_1_1))
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .apply {
            if (address != null) dns(object : Dns {
                override fun lookup(hostname: String) = listOf(checkNotNull(address.address)).also {
                    require(hostname == host)
                }
            })
            if (trust != null) {
                val ctx = javax.net.ssl.SSLContext.getInstance("TLS")
                ctx.init(emptyArray(), arrayOf(trust), null)
                sslSocketFactory(ctx.socketFactory, trust)
            }
        }
        .addNetworkInterceptor { chain ->
            guard()
            chain.proceed(chain.request().newBuilder().removeHeader("User-Agent").build())
        }
        .build()

    override fun post(path: String, json: String): UsstPortal.Response {
        val bytes = json.toByteArray(Charsets.UTF_8)
        require(path in setOf("/v1/challenge", "/v1/enroll") && bytes.size in 1..4096)
        guard()
        val request = Request.Builder().url("https://$host:$port$prefix$path")
            .header("Cache-Control", "no-store").header("Accept", "application/json")
            .header("Accept-Encoding", "identity").header("Connection", "close")
            .post(bytes.toRequestBody("application/json".toMediaType())).build()
        try {
            client.newCall(request).execute().use { reply ->
                guard()
                val data = if (reply.code == 200 || reply.code == 202) {
                    val source = checkNotNull(reply.body).source()
                    if (source.request(16385L)) throw DormAccessFailure(DormProblem.ENROLL_FAILED)
                    source.readUtf8().removePrefix("\uFEFF")
                } else ""
                guard()
                return UsstPortal.Response(reply.code, null, data, contentType = reply.header("Content-Type"))
            }
        } catch (e: DormAccessFailure) {
            throw e
        } catch (_: InterruptedIOException) {
            throw DormAccessFailure(DormProblem.ENROLL_TIMEOUT)
        } catch (_: SSLException) {
            throw DormAccessFailure(DormProblem.ENROLL_TLS)
        } catch (_: IOException) {
            throw DormAccessFailure(DormProblem.ENROLL_NETWORK)
        }
    }
}
