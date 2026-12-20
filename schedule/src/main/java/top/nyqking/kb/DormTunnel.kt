package top.nyqking.kb

import android.content.Context
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request

/** The first socket authenticates the device. OkHttp sees only its encrypted streams,
 * and establishes an independent HTTPS connection to the fixed school host. */
internal class DormTunnel(
    private val endpoint: DormEndpoint,
    private val address: InetSocketAddress,
    private val deviceTls: SSLContext,
    private val schoolTls: SSLContext,
    private val guard: () -> Unit,
) {
    private val school = UsstPortal.Service.DORM.host

    private inner class RelaySocket : Socket(Proxy.NO_PROXY) {
        private val raw = Socket(Proxy.NO_PROXY)
        private var outer: SSLSocket? = null
        @Volatile var problem = DormProblem.RELAY_UNREACHABLE
            private set

        override fun connect(destination: SocketAddress, timeout: Int) {
            require(destination is InetSocketAddress && destination.port == 443 &&
                destination.address == address.address)
            guard()
            raw.connect(address, timeout)
            raw.soTimeout = 9000
            guard()
            problem = DormProblem.RELAY_TLS
            val tls = deviceTls.socketFactory.createSocket(raw, endpoint.host, endpoint.port, true) as SSLSocket
            outer = tls
            tls.useClientMode = true
            tls.soTimeout = 9000
            tls.sslParameters = tls.sslParameters.apply {
                endpointIdentificationAlgorithm = "HTTPS"
                serverNames = listOf(SNIHostName(endpoint.host))
                // Complete client authentication before the school handshake starts.
                protocols = arrayOf("TLSv1.2")
            }
            tls.startHandshake()
            guard()
            if (tls.session.localCertificates.isNullOrEmpty()) throw DormAccessFailure(DormProblem.RELAY_NO_IDENTITY)
            problem = DormProblem.SCHOOL_TLS
        }

        override fun getInputStream() = checkNotNull(outer).inputStream
        override fun getOutputStream() = checkNotNull(outer).outputStream
        override fun isConnected() = raw.isConnected
        override fun isClosed() = raw.isClosed
        override fun isBound() = raw.isBound
        override fun getPort() = raw.port
        override fun getInetAddress(): InetAddress? = raw.inetAddress
        override fun getRemoteSocketAddress(): SocketAddress? = raw.remoteSocketAddress
        override fun getLocalAddress(): InetAddress = raw.localAddress
        override fun getLocalPort() = raw.localPort
        override fun setSoTimeout(timeout: Int) {
            raw.soTimeout = timeout
            outer?.soTimeout = timeout
        }
        override fun getSoTimeout() = outer?.soTimeout ?: raw.soTimeout
        override fun close() {
            try { outer?.close() } finally {
                try { raw.close() } finally { super.close() }
            }
        }
    }

    fun get(url: String, cookies: String): UsstPortal.Response {
        val uri = URI(url)
        require(url == UsstPortal.DORM_FEES || UsstPortal.Service.DORM.returned(url))
        require(uri.rawFragment == null && '\n' !in cookies && '\r' !in cookies)
        val api = url == UsstPortal.DORM_FEES
        val limit = if (api) 128 * 1024L else 2 * 1024 * 1024L
        guard()
        val socket = RelaySocket()
        var requestSent = false
        try {
            val factory = object : SocketFactory() {
                override fun createSocket(): Socket = socket
                override fun createSocket(h: String, p: Int): Socket = throw IOException()
                override fun createSocket(h: String, p: Int, l: InetAddress, lp: Int): Socket = throw IOException()
                override fun createSocket(h: InetAddress, p: Int): Socket = throw IOException()
                override fun createSocket(h: InetAddress, p: Int, l: InetAddress, lp: Int): Socket = throw IOException()
            }
            val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
                init(null as KeyStore?)
            }.trustManagers.filterIsInstance<X509TrustManager>().single()
            val client = OkHttpClient.Builder()
                .socketFactory(factory)
                .sslSocketFactory(schoolTls.socketFactory, trust)
                .dns(object : Dns {
                    override fun lookup(hostname: String): List<InetAddress> {
                        require(hostname == school)
                        return listOf(address.address)
                    }
                })
                .cookieJar(CookieJar.NO_COOKIES).proxy(Proxy.NO_PROXY)
                .protocols(listOf(Protocol.HTTP_1_1))
                .connectTimeout(6, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS)
                .callTimeout(25, TimeUnit.SECONDS)
                .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
                .addNetworkInterceptor { chain ->
                    guard()
                    val handshake = checkNotNull(chain.connection()?.handshake())
                    check(handshake.localCertificates.isEmpty())
                    requestSent = true
                    chain.proceed(chain.request())
                }.build()
            val request = Request.Builder().url(url)
                .header("Connection", "close").header("Cache-Control", "no-store")
                .header("Accept-Encoding", "identity").header("User-Agent", UsstPortal.USER_AGENT)
                .header("Accept", if (api) "application/json" else "text/html")
                .apply { if (cookies.isNotBlank()) header("Cookie", cookies) }.build()
            client.newCall(request).execute().use { response ->
                guard()
                val body = if (response.code == 200) {
                    val source = checkNotNull(response.body).source()
                    if (source.request(limit + 1)) throw DormAccessFailure(DormProblem.INVALID_RESPONSE)
                    source.readUtf8().removePrefix("\uFEFF")
                } else ""
                guard()
                return UsstPortal.Response(response.code, response.header("Location"), body,
                    response.headers("Set-Cookie"), response.header("Content-Type"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: DormAccessFailure) {
            throw e
        } catch (_: SocketTimeoutException) {
            throw DormAccessFailure(DormProblem.RELAY_TIMEOUT)
        } catch (e: Exception) {
            guard()
            val issue = when {
                requestSent -> DormProblem.RELAY_UNREACHABLE
                socket.problem == DormProblem.RELAY_TLS && generateSequence<Throwable>(e) { it.cause }
                    .take(8).any { it is java.security.cert.CertificateException } -> DormProblem.RELAY_TRUST
                else -> socket.problem
            }
            throw DormAccessFailure(issue)
        } finally {
            runCatching { socket.close() }
        }
    }

    companion object {
        fun issuer(target: DormEndpoint, guard: () -> Unit, pairingCode: Boolean = false): DormIssuer {
            require(target.ipv4 != null)
            val direct = DeviceIssuer(target.host, InetSocketAddress(target.resolve().address, 9444), guard)
            // A one-time code must never pass through the domain CDN.
            if (pairingCode) return direct
            return EnrollmentRoute(DeviceIssuer(target.host, null, guard), direct)
        }

        /** 匿名诊断只验证两层 TLS 和校方登录跳转。不接触 CookieManager，也不落盘响应。 */
        suspend fun probe(
            context: Context,
            choice: DormNetwork.Relay,
            pairingCode: String = "",
        ): DormProblem? = withContext(Dispatchers.IO) {
            val job = currentCoroutineContext()
            try {
                val reply = create(context, choice, { job.ensureActive() }, pairingCode)
                    .get(UsstPortal.Service.DORM.entry, "")
                val location = reply.location?.let(UsstPortal.Service.DORM::navigation)?.let(::URI)
                if (reply.status in setOf(301, 302, 303, 307, 308) && location?.host == "ids6.usst.edu.cn" &&
                    location.path == "/authserver/login"
                ) null else DormProblem.INVALID_RESPONSE
            } catch (e: CancellationException) {
                throw e
            } catch (e: DormAccessFailure) {
                e.problem
            } catch (_: Exception) {
                DormProblem.RELAY_UNREACHABLE
            }
        }

        fun create(context: Context, network: DormNetwork.Relay, guard: () -> Unit, pairingCode: String = ""): DormTunnel {
            guard()
            val tls = when (network) {
                is DormNetwork.Private -> DormDeviceIdentity.contextFor(context, network.alias)
                is DormNetwork.Automatic -> DormEnrollment.client(context, network, guard, pairingCode)
            }
            guard()
            val address = try {
                network.endpoint.resolve()
            } catch (_: IOException) {
                throw DormAccessFailure(DormProblem.RELAY_UNREACHABLE)
            }
            val school = SSLContext.getInstance("TLS").apply { init(emptyArray(), null, null) }
            return DormTunnel(network.endpoint, address, tls, school, guard)
        }
    }
}
