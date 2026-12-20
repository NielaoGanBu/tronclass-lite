package top.nyqking.kb

import android.content.Context
import io.netty.bootstrap.Bootstrap
import io.netty.buffer.Unpooled
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelInboundHandlerAdapter
import io.netty.channel.ChannelInitializer
import io.netty.channel.ChannelOption
import io.netty.channel.SimpleChannelInboundHandler
import io.netty.channel.nio.NioEventLoopGroup
import io.netty.channel.socket.nio.NioSocketChannel
import io.netty.handler.codec.http.DefaultFullHttpRequest
import io.netty.handler.codec.http.FullHttpResponse
import io.netty.handler.codec.http.HttpClientCodec
import io.netty.handler.codec.http.HttpHeaderNames
import io.netty.handler.codec.http.HttpHeaderValues
import io.netty.handler.codec.http.HttpMethod
import io.netty.handler.codec.http.HttpObjectAggregator
import io.netty.handler.codec.http.HttpVersion
import io.netty.handler.ssl.SslHandler
import io.netty.util.concurrent.Future
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * 固定宿舍目的地的 TCP 双层 TLS。外层只做个人设备认证，内层是手机与学校的 HTTPS。
 * 两次握手都成功后才创建 HTTP 请求。无全局代理、无本地监听，目标地址不来自外部 Intent。
 */
internal class DormTunnel(
    private val endpoint: DormEndpoint,
    private val address: InetSocketAddress,
    private val deviceTls: SSLContext,
    private val schoolTls: SSLContext?,
    private val guard: () -> Unit,
) {
    private fun tls(context: SSLContext, name: String, port: Int): SslHandler {
        val engine = context.createSSLEngine(name, port)
        engine.useClientMode = true
        engine.sslParameters = engine.sslParameters.apply {
            endpointIdentificationAlgorithm = "HTTPS"
            serverNames = listOf(SNIHostName(name))
            protocols = protocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }.toTypedArray()
        }
        return SslHandler(engine).apply { handshakeTimeoutMillis = 7_000 }
    }

    private fun waitFor(future: Future<*>, deadline: Long) {
        while (!future.await(100, TimeUnit.MILLISECONDS)) {
            guard()
            if (System.nanoTime() > deadline) throw TimeoutException()
        }
        guard()
        if (!future.isSuccess) throw IOException("连接失败")
    }

    fun get(url: String, cookies: String): UsstPortal.Response {
        check(schoolTls != null)
        val uri = URI(url)
        require(url == UsstPortal.DORM_FEES || UsstPortal.Service.DORM.returned(url))
        require(uri.rawFragment == null && '\n' !in cookies && '\r' !in cookies)
        val api = url == UsstPortal.DORM_FEES
        val path = uri.rawPath.ifEmpty { "/" } + (uri.rawQuery?.let { "?$it" } ?: "")
        return exchange(path, cookies, null, if (api) 128 * 1024 else 2 * 1024 * 1024, api)
    }

    /** 签发请求与学校访问显式互斥，签发站只接受固定的两种 POST，无 Cookie、凭据或跳转。 */
    private fun exchange(
        path: String,
        cookies: String,
        json: String?,
        limit: Int,
        api: Boolean,
    ): UsstPortal.Response {
        val enrolling = json != null
        check((schoolTls == null) == enrolling)
        if (json != null) require(cookies.isEmpty() && path in setOf("/v1/challenge", "/v1/enroll") &&
            endpoint.port == 9444 && json.toByteArray(Charsets.UTF_8).size <= 4096)
        val host = if (enrolling) "${endpoint.host}:9444" else UsstPortal.Service.DORM.host
        val result = CompletableFuture<UsstPortal.Response>()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        var problem = DormProblem.RELAY_UNREACHABLE
        guard()
        val group = NioEventLoopGroup(1)
        try {
            val outer = tls(deviceTls, endpoint.host, endpoint.port)
            val connect = Bootstrap()
                .group(group)
                .channelFactory { NioSocketChannel() }
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 5_000)
                .handler(object : ChannelInitializer<NioSocketChannel>() {
                    override fun initChannel(channel: NioSocketChannel) {
                        channel.pipeline().addLast("device", outer)
                        // 只传播固定错误类别。解码和 TLS 异常可能包含报文片段。
                        channel.pipeline().addLast("end", object : ChannelInboundHandlerAdapter() {
                            override fun exceptionCaught(ctx: ChannelHandlerContext, cause: Throwable) {
                                result.completeExceptionally(IOException())
                                ctx.close()
                            }
                            override fun channelInactive(ctx: ChannelHandlerContext) {
                                result.completeExceptionally(IOException())
                            }
                        })
                    }
                }).connect(address)
            val channel = connect.channel()
            try {
                waitFor(connect, deadline)
                problem = if (enrolling) DormProblem.ENROLL_TLS else DormProblem.RELAY_TLS
                waitFor(outer.handshakeFuture(), deadline)
                val pipeline = channel.pipeline()
                if (schoolTls != null) {
                    // 普通网站无法充当专用入口，外层必须实际使用设备证书。
                    if (outer.engine().session.localCertificates.isNullOrEmpty()) throw DormAccessFailure(problem)
                    problem = DormProblem.SCHOOL_TLS
                    val school = tls(schoolTls, host, 443)
                    pipeline.addBefore("end", "school", school)
                    waitFor(school.handshakeFuture(), deadline)
                    check(school.engine().session.localCertificates.isNullOrEmpty())
                } else {
                    check(outer.engine().session.localCertificates.isNullOrEmpty())
                }

                problem = if (enrolling) DormProblem.ENROLL_FAILED else DormProblem.RELAY_UNREACHABLE
                pipeline.addBefore("end", "http", HttpClientCodec())
                pipeline.addBefore("end", "limit", HttpObjectAggregator(limit))
                pipeline.addBefore("end", "reply", object : SimpleChannelInboundHandler<FullHttpResponse>(FullHttpResponse::class.java) {
                    override fun channelRead0(ctx: ChannelHandlerContext, reply: FullHttpResponse) {
                        if (!reply.decoderResult().isSuccess) throw IOException()
                        val status = reply.status().code()
                        val headers = reply.headers()
                        val body = if (status == 200 || (enrolling && status == 202)) {
                            reply.content().toString(Charsets.UTF_8).removePrefix("\uFEFF")
                        } else ""
                        result.complete(UsstPortal.Response(
                            status, if (enrolling) null else headers.get(HttpHeaderNames.LOCATION), body,
                            if (enrolling) emptyList() else headers.getAll(HttpHeaderNames.SET_COOKIE),
                            headers.get(HttpHeaderNames.CONTENT_TYPE),
                        ))
                    }
                })
                guard()
                val request = if (json == null) DefaultFullHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, path)
                else DefaultFullHttpRequest(
                    HttpVersion.HTTP_1_1, HttpMethod.POST, path, Unpooled.copiedBuffer(json, Charsets.UTF_8),
                )
                request.headers().apply {
                    set(HttpHeaderNames.HOST, host)
                    set(HttpHeaderNames.CONNECTION, HttpHeaderValues.CLOSE)
                    set(HttpHeaderNames.ACCEPT_ENCODING, "identity")
                    set(HttpHeaderNames.CACHE_CONTROL, "no-store")
                    set(HttpHeaderNames.ACCEPT, if (api) "application/json" else "text/html")
                    if (enrolling) {
                        set(HttpHeaderNames.CONTENT_TYPE, "application/json")
                        setInt(HttpHeaderNames.CONTENT_LENGTH, request.content().readableBytes())
                    } else set(HttpHeaderNames.USER_AGENT, UsstPortal.USER_AGENT)
                    if (cookies.isNotBlank()) set(HttpHeaderNames.COOKIE, cookies)
                }
                waitFor(channel.writeAndFlush(request), deadline)
                while (true) {
                    guard()
                    try {
                        return result.get(100, TimeUnit.MILLISECONDS).also { guard() }
                    } catch (_: TimeoutException) {
                        if (System.nanoTime() > deadline) throw DormAccessFailure(problem)
                    }
                }
            } finally {
                channel.close()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw CancellationException("查询已取消")
        } catch (_: Exception) {
            throw DormAccessFailure(problem)
        } finally {
            group.shutdownGracefully(0, 1, TimeUnit.SECONDS)
        }
    }

    companion object {
        fun issuer(
            target: DormEndpoint,
            guard: () -> Unit,
            tls: SSLContext = SSLContext.getInstance("TLS").apply { init(emptyArray(), null, null) },
            address: InetSocketAddress = InetSocketAddress(target.resolve().address, 9444),
        ): DormIssuer {
            require(target.ipv4 != null)
            val endpoint = checkNotNull(DormEndpoint.parse(target.host, "9444", target.ipv4))
            val connection = DormTunnel(endpoint, address, tls, null, guard)
            return DormIssuer { path, json -> connection.exchange(path, "", json, 16 * 1024, true) }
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
