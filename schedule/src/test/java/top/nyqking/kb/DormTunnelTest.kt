package top.nyqking.kb

import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.math.BigInteger
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Signature
import java.security.cert.X509Certificate
import java.time.Instant
import java.util.Date
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.ExtendedSSLSession
import javax.net.ssl.KeyManager
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.conscrypt.Conscrypt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** 真实 TCP 和两次 TLS 握手。全部服务只绑定 IPv4 回环，证书在内存随机生成。 */
class DormTunnelTest {
    private class Identity(
        val name: String,
        device: Boolean = false,
        lifetimeSeconds: Long = 86_400,
        val pair: java.security.KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair(),
    ) {
        private val subject = X500Name("CN=$name")
        val cert: X509Certificate = JcaX509CertificateConverter().getCertificate(
            JcaX509v3CertificateBuilder(
                subject, BigInteger.ONE, Date.from(Instant.now().minusSeconds(60)),
                Date.from(Instant.now().plusSeconds(lifetimeSeconds)), subject, pair.public,
            )
                .addExtension(Extension.basicConstraints, true, BasicConstraints(false))
                .addExtension(Extension.subjectAlternativeName, false, GeneralNames(GeneralName(GeneralName.dNSName, name)))
                .addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(
                    if (device) KeyPurposeId.id_kp_clientAuth else KeyPurposeId.id_kp_serverAuth,
                ))
                .build(JcaContentSignerBuilder("SHA256withECDSA").build(pair.private)),
        )
    }

    private companion object {
        val loopback: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val relayId = Identity("relay.example.org")
        val schoolId = Identity("ssgl.usst.edu.cn")
        val badId = Identity("wrong.invalid")
        val phoneId = Identity("device.example.org", device = true)
        const val SESSION = "session=synthetic-secret"
        val challenge = "a1".repeat(32)
        fun json(text: String, status: Int = 200) =
            UsstPortal.Response(status, null, text, contentType = "application/json; charset=utf-8")
        fun leaf(identity: Identity) = Base64.getEncoder().encodeToString(identity.cert.encoded)
        const val RESULT = """{"Status":200,"Success":true,"Data":{"StudentId":"sample","SurplusZM":"2.00 度"}}"""

        fun trustFor(identity: Identity): javax.net.ssl.X509TrustManager {
            val store = KeyStore.getInstance("PKCS12").apply {
                load(null, null)
                setCertificateEntry("local", identity.cert)
            }
            return TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
                init(store)
            }.trustManagers.filterIsInstance<javax.net.ssl.X509TrustManager>().single()
        }

        fun context(identity: Identity?, trust: Identity, client: Boolean = false, conscrypt: Boolean = false): SSLContext {
            val keyManagers: Array<out KeyManager>? = when {
                identity == null -> emptyArray()
                client -> arrayOf(DormDeviceIdentity(identity.pair.private, arrayOf(identity.cert)))
                else -> {
                    val keys = KeyStore.getInstance("PKCS12").apply {
                        load(null, null)
                        setKeyEntry("server", identity.pair.private, charArrayOf(), arrayOf(identity.cert))
                    }
                    KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).run {
                        init(keys, charArrayOf())
                        keyManagers
                    }
                }
            }
            val trusted = KeyStore.getInstance("PKCS12").apply {
                load(null, null)
                setCertificateEntry("local", trust.cert)
            }
            // 使用与引擎配套的信任管理器，JDK 的 X509TrustManagerImpl 假定特有的握手会话实现。
            val provider = if (conscrypt) Conscrypt.newProviderBuilder().provideTrustManager(true).build()
                else java.security.Security.getProvider("SunJSSE")
            val trustManagers = TrustManagerFactory.getInstance("PKIX", provider).run {
                init(trusted)
                trustManagers
            }
            // 服务端用 SunJSSE 读取客户端 SNI。Conscrypt 服务端不暴露 requestedServerNames。
            val context = SSLContext.getInstance("TLS", provider)
            return context.apply { init(keyManagers, trustManagers, null) }
        }

        fun SSLContext.listen() = (serverSocketFactory.createServerSocket(0, 1, loopback) as SSLServerSocket)
            .apply { soTimeout = 12_000 }

        fun SSLSocket.sni() = ((session as ExtendedSSLSession).requestedServerNames.single() as SNIHostName).asciiName
    }

    private class PairOfServers(
        val relay: Identity = relayId,
        val school: Identity = schoolId,
        val requireCertificate: Boolean = true,
        val body: String = RESULT,
    ) : Closeable {
        val endpoint = checkNotNull(DormEndpoint.parse(relayId.name, "9443", "8.8.8.8"))
        val campusListener = context(school, phoneId).listen()
        val relayListener = context(relay, phoneId).listen().apply { needClientAuth = requireCertificate }
        val pool = Executors.newFixedThreadPool(4)
        val captures = ByteArrayOutputStream()
        val hits = AtomicInteger()
        @Volatile var seenBySchool = ""
        @Volatile var relaySni = ""
        @Volatile var schoolSni = ""
        @Volatile var hasDeviceIdentity = false

        val campusDone: java.util.concurrent.Future<*>

        init {
            campusDone = pool.submit {
                runCatching {
                    (campusListener.accept() as SSLSocket).use { socket ->
                        socket.soTimeout = 7000
                        socket.startHandshake()
                        schoolSni = socket.sni()
                        val lines = socket.inputStream.bufferedReader(Charsets.US_ASCII)
                        // A rejected hostname can finish TLS and then close without HTTP.
                        // Count even one application byte, but never count EOF as a request.
                        lines.mark(1)
                        if (lines.read() == -1) return@use
                        hits.incrementAndGet()
                        lines.reset()
                        seenBySchool = generateSequence { lines.readLine() }.takeWhile { it.isNotEmpty() }.joinToString("\n")
                        val bytes = body.toByteArray()
                        val header = "HTTP/1.1 200 OK\r\nContent-Type: application/json; charset=utf-8\r\n" +
                            "Content-Length: ${bytes.size}\r\nConnection: close\r\nSet-Cookie: local=example; Secure\r\n\r\n"
                        socket.outputStream.write(header.toByteArray() + bytes)
                        socket.outputStream.flush()
                    }
                }
            }
            pool.submit {
                runCatching {
                    (relayListener.accept() as SSLSocket).use { inbound ->
                        inbound.soTimeout = 7000
                        inbound.startHandshake()
                        relaySni = inbound.sni()
                        hasDeviceIdentity = runCatching { inbound.session.peerCertificates.first() == phoneId.cert }.getOrDefault(false)
                        // 固定去往唯一模拟校方，绝不解析或执行客户端的转发命令。
                        Socket(loopback, campusListener.localPort).use { upstream ->
                            upstream.soTimeout = 7000
                            pool.submit {
                                runCatching {
                                    val bytes = ByteArray(8192)
                                    while (true) {
                                        val n = inbound.inputStream.read(bytes)
                                        if (n < 0) break
                                        captures.write(bytes, 0, n)
                                        upstream.outputStream.write(bytes, 0, n)
                                    }
                                }
                                runCatching { upstream.shutdownOutput() }
                            }
                            upstream.inputStream.copyTo(inbound.outputStream)
                        }
                    }
                }
            }
        }

        fun request(
            client: Identity? = phoneId,
            outerTrust: Identity = relay,
            innerTrust: Identity = school,
            target: String = UsstPortal.DORM_FEES,
            enrolled: SSLContext? = null,
            conscrypt: Boolean = false,
        ): UsstPortal.Response {
            val dial = InetSocketAddress(loopback, relayListener.localPort)
            val tunnel = DormTunnel(
                endpoint, dial, enrolled ?: context(client, outerTrust, true, conscrypt),
                context(null, innerTrust, conscrypt = conscrypt),
            ) {}
            return tunnel.get(target, SESSION)
        }

        override fun close() {
            campusListener.close()
            relayListener.close()
            pool.shutdownNow()
            pool.awaitTermination(3, TimeUnit.SECONDS)
        }
    }

    @Test fun fallbackOnlyForChallengeNeverReplaysEnrollment() {
        val calls = mutableListOf<String>()
        val route = EnrollmentRoute(DormIssuer { path, _ ->
            calls.add("primary$path")
            throw DormAccessFailure(DormProblem.ENROLL_NETWORK)
        }, DormIssuer { path, _ ->
            calls.add("secondary$path")
            if (path.endsWith("enroll")) throw DormAccessFailure(DormProblem.ENROLL_TIMEOUT)
            json("{}")
        })
        route.post("/v1/challenge", "{}")
        assertThrows(DormAccessFailure::class.java) { route.post("/v1/enroll", "{}") }
        assertThrows(IllegalStateException::class.java) { route.post("/v1/enroll", "{}") }
        assertEquals(listOf("primary/v1/challenge", "secondary/v1/challenge", "secondary/v1/enroll"), calls)
    }

    @Test fun primaryDenialNeverSwitchesRoute() {
        for (code in listOf(403, 429)) {
            val route = EnrollmentRoute(DormIssuer { _, _ -> json("{}", code) },
                DormIssuer { _, _ -> error("unexpected fallback") })
            assertEquals(code, route.post("/v1/challenge", "{}").status)
        }
    }

    @Test fun enrollmentNeverPostsToTrustedCertificateForWrongHost() {
        val listener = context(badId, phoneId).listen()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val received = executor.submit<Boolean> {
                (listener.accept() as SSLSocket).use { socket ->
                    socket.soTimeout = 4000
                    runCatching { socket.startHandshake(); socket.inputStream.read() >= 0 }.getOrDefault(false)
                }
            }
            val client = DeviceIssuer(relayId.name, InetSocketAddress(loopback, listener.localPort),
                {}, trustFor(badId))
            val failure = assertThrows(DormAccessFailure::class.java) { client.post("/v1/challenge", "{}") }
            assertEquals(DormProblem.ENROLL_TLS, failure.problem)
            assertFalse(received.get(6, TimeUnit.SECONDS))
        } finally {
            listener.close()
            executor.shutdownNow()
        }
    }

    @Test fun challengeEnrollmentAndRelayHandshakeAreOneFlowWithoutSchoolInformation() {
        val issuer = context(relayId, phoneId).listen()
        val executor = Executors.newSingleThreadExecutor()
        val requests = executor.submit {
            repeat(2) { i ->
                (issuer.accept() as SSLSocket).use { socket ->
                    socket.soTimeout = 5_000
                    socket.startHandshake()
                    assertEquals(relayId.name, socket.sni())
                    val reader = socket.inputStream.bufferedReader(Charsets.US_ASCII)
                    val path = if (i == 0) "/v1/challenge" else "/v1/enroll"
                    assertEquals("POST $path HTTP/1.1", reader.readLine())
                    val headers = generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }
                        .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                    assertEquals("${relayId.name}:${issuer.localPort}", headers["host"])
                    assertEquals("application/json", headers["content-type"])
                    for (name in listOf("cookie", "authorization", "referer", "origin", "user-agent")) {
                        assertFalse(name in headers)
                    }
                    val size = checkNotNull(headers["content-length"]).toInt()
                    assertTrue(size in 2..4096)
                    val body = buildString { repeat(size) { append(reader.read().toChar()) } }
                    val response = if (i == 0) {
                        assertEquals("{}", body)
                        """{"challenge":"$challenge"}"""
                    } else {
                        val obj = JsonParser.parseString(body).asJsonObject
                        assertEquals(setOf("publicKey", "challenge", "signature", "code"), obj.keySet())
                        assertEquals(challenge, obj["challenge"].asString)
                        assertEquals("abcd0123456789abcdef", obj["code"].asString)
                        assertEquals(Base64.getEncoder().encodeToString(phoneId.pair.public.encoded), obj["publicKey"].asString)
                        val valid = Signature.getInstance("SHA256withECDSA").run {
                            initVerify(phoneId.pair.public)
                            update("usst-dorm-v1:$challenge".toByteArray(Charsets.UTF_8))
                            verify(Base64.getDecoder().decode(obj["signature"].asString))
                        }
                        assertTrue(valid)
                        """{"certificate":"${leaf(phoneId)}"}"""
                    }
                    val head = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                        "Set-Cookie: ignored=1\r\nContent-Length: ${response.length}\r\nConnection: close\r\n\r\n"
                    socket.outputStream.write((head + response).toByteArray())
                    socket.outputStream.flush()
                }
            }
        }
        try {
            PairOfServers().use { pair ->
                val client = DeviceIssuer(
                    pair.endpoint.host, InetSocketAddress(loopback, issuer.localPort), {}, trustFor(relayId),
                )
                var cached: String? = null
                val cert = DormPairing.acquire(
                    phoneId.pair, client, null, "ABCD 0123 4567 89AB CDEF", System::currentTimeMillis, {},
                ) { cached = it }
                requests.get(8, TimeUnit.SECONDS)
                assertEquals(leaf(phoneId), cached)
                val manager = DormDeviceIdentity(phoneId.pair.private, arrayOf(cert))
                assertEquals(1, manager.getCertificateChain("device")?.size)
                val trusted = KeyStore.getInstance("PKCS12").apply {
                    load(null, null)
                    setCertificateEntry("relay", relayId.cert)
                }
                val trust = TrustManagerFactory.getInstance("PKIX", "SunJSSE").apply { init(trusted) }
                val tls = SSLContext.getInstance("TLS", "SunJSSE").apply { init(arrayOf(manager), trust.trustManagers, null) }
                assertEquals(RESULT, pair.request(enrolled = tls).body)
                assertTrue(pair.hasDeviceIdentity)
                assertFalse(pair.captures.toByteArray().toString(Charsets.ISO_8859_1).contains(SESSION))
            }
        } finally {
            issuer.close()
            executor.shutdownNow()
        }
    }

    @Test fun renewalRunsBeforeExpiryWithoutPersistingOrSendingCodesAgain() {
        val encoded = leaf(phoneId)
        val expiry = phoneId.cert.notAfter.time
        val calls = mutableListOf<String>()
        val signup = DormIssuer { path, json ->
            calls += path
            if (path == "/v1/challenge") json("""{"challenge":"$challenge"}""")
            else {
                val fields = JsonParser.parseString(json).asJsonObject.keySet()
                assertEquals(setOf("challenge", "publicKey", "signature"), fields)
                json("""{"certificate":"$encoded"}""")
            }
        }
        var checkedAt = expiry - DormPairing.RENEW_BEFORE_MS - 1
        assertEquals(phoneId.cert, DormPairing.acquire(phoneId.pair, signup, encoded, "", { checkedAt }, {}) {})
        assertTrue(calls.isEmpty())
        checkedAt += 1
        // 服务若在临近到期时原样退回旧证书，也不能冒充已续签。
        val failed = assertThrows(DormAccessFailure::class.java) {
            DormPairing.acquire(phoneId.pair, signup, encoded, "", { checkedAt }, {}) { error("stale leaf saved") }
        }
        assertEquals(DormProblem.ENROLL_FAILED, failed.problem)
        assertEquals(listOf("/v1/challenge", "/v1/enroll"), calls)
        assertEquals(phoneId.cert, DormPairing.acquire(phoneId.pair, signup, "stale", "", System::currentTimeMillis, {}) {})
        assertEquals(4, calls.size)
    }

    @Test fun authorizationDenialRateLimitMalformedChallengeAndUntrustedLeafFailClosed() {
        fun run(issuer: DormIssuer, code: String = "") = assertThrows(DormAccessFailure::class.java) {
            DormPairing.acquire(phoneId.pair, issuer, null, code, System::currentTimeMillis, {}) { error("must not cache") }
        }.problem
        for ((status, problem) in listOf(
            403 to DormProblem.PAIRING_REQUIRED, 429 to DormProblem.RATE_LIMITED,
            302 to DormProblem.ENROLL_FAILED, 503 to DormProblem.ENROLL_FAILED,
        )) {
            assertEquals(problem, run(DormIssuer { _, _ -> json("{}", status) }))
            assertEquals(problem, run(DormIssuer { path, _ ->
                if (path == "/v1/challenge") json("""{"challenge":"$challenge"}""") else json("{}", status)
            }))
        }
        for (invalid in listOf(
            "{}", "{'challenge':'$challenge'}", """{"challenge":"bad"}""", """{"challenge":"${challenge.uppercase()}"}""",
            """{"challenge":"$challenge","challenge":"$challenge"}""", """{"challenge":"$challenge"}{}""",
        )) {
            assertEquals(DormProblem.ENROLL_FAILED, run(DormIssuer { path, _ ->
                assertEquals("/v1/challenge", path)
                json(invalid)
            }))
        }
        for (wrong in listOf(leaf(Identity("other-device", true)), "invalid", leaf(phoneId) + "AAAA")) {
            assertEquals(DormProblem.ENROLL_FAILED, run(DormIssuer { path, _ ->
                if (path == "/v1/challenge") json("""{"challenge":"$challenge"}""") else json("""{"certificate":"$wrong"}""")
            }))
        }
        val expired = Identity("expired", true, -1)
        assertNull(DormPairing.leaf(leaf(expired), expired.pair.public.encoded, System.currentTimeMillis()))
        val long = Identity("too-long", true, 86_400 * 3L)
        assertNull(DormPairing.leaf(leaf(long), long.pair.public.encoded, System.currentTimeMillis()))
        assertNull(DormPairing.leaf(leaf(schoolId), schoolId.pair.public.encoded, System.currentTimeMillis()))
        assertEquals(DormProblem.PAIRING_REQUIRED, run(DormIssuer { _, _ -> error("invalid code posted") }, "not-a-code"))
    }

    @Test fun renewalReusesTheDeviceKeyButSendsNoPairingCodeAfterInitialConsent() {
        val nearExpiry = Identity("near-expiry", true, 3600, phoneId.pair)
        val valid = leaf(phoneId)
        var cached = leaf(nearExpiry)
        var calls = 0
        val issuer = DormIssuer { path, body ->
            calls++
            if (path == "/v1/challenge") json("""{"challenge":"$challenge"}""")
            else {
                assertEquals("/v1/enroll", path)
                val obj = JsonParser.parseString(body).asJsonObject
                assertFalse(obj.has("code"))
                assertEquals(Base64.getEncoder().encodeToString(nearExpiry.pair.public.encoded), obj["publicKey"].asString)
                json("""{"certificate":"$valid"}""")
            }
        }
        repeat(2) {
            val cert = DormPairing.acquire(phoneId.pair, issuer, cached, "", System::currentTimeMillis, {}) { cached = it }
            assertEquals(phoneId.cert, cert)
        }
        assertEquals(valid, cached)
        assertEquals(2, calls)
    }

    @Test fun canceledEnrollmentDropsTheLeafBeforeSavingIt() {
        var active = true
        val issuer = DormIssuer { path, _ ->
            if (path == "/v1/challenge") json("""{"challenge":"$challenge"}""")
            else {
                active = false
                json("""{"certificate":"${leaf(phoneId)}"}""")
            }
        }
        assertThrows(java.util.concurrent.CancellationException::class.java) {
            DormPairing.acquire(phoneId.pair, issuer, null, "", System::currentTimeMillis, {
                if (!active) throw java.util.concurrent.CancellationException()
            }) { error("late leaf persisted") }
        }
    }

    @Test fun fingerprintIsSpkiHexAndKeysDoNotFollowAnotherUserOrService() {
        val key = phoneId.pair.public
        assertEquals(MessageDigest.getInstance("SHA-256").digest(key.encoded).toHexString(), DormPairing.fingerprint(key.encoded))
        assertTrue(DormPairing.fingerprint(key.encoded).matches(Regex("[a-f0-9]{64}")))
        val first = checkNotNull(DormEndpoint.parse("first.example.org", "9443", "8.8.8.8"))
        val second = checkNotNull(DormEndpoint.parse("second.example.org", "9443", "8.8.8.8"))
        val alias = DormPairing.keyAlias("synthetic-user", first)
        assertFalse(alias.contains("synthetic-user"))
        assertFalse(alias == DormPairing.keyAlias("other", first))
        assertFalse(alias == DormPairing.keyAlias("synthetic-user", second))
        assertEquals("", DormPairing.normalizeCode(" "))
        assertNull(DormPairing.normalizeCode("a".repeat(19)))
        assertNull(DormPairing.normalizeCode("a".repeat(21)))
        assertNull(DormPairing.normalizeCode("g".repeat(20)))
    }

    @Test fun bothTlsNamesAreVerifiedIndependentlyAndOnlySchoolGetsTheCookie() {
        PairOfServers().use { pair ->
            val reply = pair.request()
            assertEquals(200, reply.status)
            assertEquals(RESULT, reply.body)
            assertEquals("local=example; Secure", reply.setCookies.single())
            assertEquals(relayId.name, pair.relaySni)
            assertEquals(schoolId.name, pair.schoolSni)
            assertTrue(pair.hasDeviceIdentity)
            assertTrue(pair.seenBySchool.startsWith("GET /api/Voucher/GetDormElectricityFees HTTP/1.1\n"))
            assertTrue(pair.seenBySchool.contains("host: ssgl.usst.edu.cn", ignoreCase = true))
            assertTrue(pair.seenBySchool.contains(SESSION))
            val bytes = pair.captures.toByteArray()
            assertEquals(22, bytes.first().toInt())
            val opaque = bytes.toString(Charsets.ISO_8859_1)
            for (secret in listOf(SESSION, "GetDormElectricityFees", "CONNECT ", "GET /", "StudentId")) {
                assertFalse(opaque.contains(secret))
            }
        }
    }

    @Test fun conscryptClientAlsoSupportsNestedTlsAndRejectsBothWrongNames() {
        PairOfServers().use { pair ->
            assertEquals(RESULT, pair.request(conscrypt = true).body)
            assertEquals(1, pair.hits.get())
            assertEquals(relayId.name, pair.relaySni)
            assertEquals(schoolId.name, pair.schoolSni)
            assertTrue(pair.hasDeviceIdentity)
        }
        PairOfServers(relay = badId).use { pair ->
            assertThrows(DormAccessFailure::class.java) { pair.request(conscrypt = true) }
            assertEquals(0, pair.hits.get())
        }
        PairOfServers(school = badId).use { pair ->
            assertThrows(DormAccessFailure::class.java) { pair.request(conscrypt = true) }
            pair.campusDone.get(10, TimeUnit.SECONDS)
            assertEquals(0, pair.hits.get())
        }
    }

    @Test fun callbackUsesTheSameInnerTlsAndIsNeverAPlaintextRedirectThroughTheRelay() {
        PairOfServers().use { pair ->
            pair.request(target = "https://ssgl.usst.edu.cn/default.aspx?ticket=sample-one-time")
            assertTrue(pair.seenBySchool.startsWith("GET /default.aspx?ticket=sample-one-time HTTP/1.1"))
            assertFalse(pair.captures.toByteArray().toString(Charsets.ISO_8859_1).contains("sample-one-time"))
        }
    }

    @Test fun noCertificateAndAnOrdinaryHttpsWebsiteCannotBeUsedAsAForwarder() {
        PairOfServers().use { pair ->
            assertThrows(DormAccessFailure::class.java) { pair.request(client = null) }
            assertEquals(0, pair.hits.get())
        }
        PairOfServers(requireCertificate = false).use { pair ->
            val rejected = assertThrows(DormAccessFailure::class.java) { pair.request() }
            assertEquals(DormProblem.RELAY_NO_IDENTITY, rejected.problem)
            assertEquals(0, pair.hits.get())
            assertEquals(0, pair.captures.size())
        }
    }

    @Test fun validButWrongHostnameAndUnknownCaFailOnEitherLayerBeforeHttp() {
        PairOfServers(relay = badId).use { pair ->
            assertEquals(DormProblem.RELAY_TRUST, assertThrows(DormAccessFailure::class.java) { pair.request() }.problem)
            assertEquals(0, pair.hits.get())
        }
        PairOfServers(school = badId).use { pair ->
            assertEquals(DormProblem.SCHOOL_TLS, assertThrows(DormAccessFailure::class.java) { pair.request() }.problem)
            assertEquals(0, pair.hits.get())
        }
        PairOfServers().use { pair ->
            assertThrows(DormAccessFailure::class.java) { pair.request(outerTrust = badId) }
            assertEquals(0, pair.hits.get())
        }
        PairOfServers().use { pair ->
            assertThrows(DormAccessFailure::class.java) { pair.request(innerTrust = badId) }
            assertEquals(0, pair.hits.get())
        }
    }

    @Test fun neverForwardsLoginPagesArbitraryApisOrExternalDestinations() {
        PairOfServers().use { pair ->
            for (target in listOf(
                UsstPortal.DORM_LOGIN, "http://ssgl.usst.edu.cn/", "https://ssgl.usst.edu.cn/api/other",
                "https://ssgl.usst.edu.cn/other", UsstPortal.DORM_FEES + "?student=1",
                "https://ssgl.usst.edu.cn:8080/", "https://other.invalid/", "https://a@ssgl.usst.edu.cn/",
            )) assertThrows(IllegalArgumentException::class.java) { pair.request(target = target) }
            assertEquals(0, pair.hits.get())
        }
    }

    @Test fun importedProfileMustMatchTheProvisionedDigest() {
        val endpoint = checkNotNull(DormEndpoint.parse("relay.example.org", "9443", "8.8.8.8"))
        val digest = RelayProfile.digest(endpoint)
        assertEquals(endpoint.host, RelayProfile.parse("relay.example.org|8.8.8.8", digest)?.host)
        assertNull(RelayProfile.parse("relay.example.org|8.8.4.4", digest))
        assertNull(RelayProfile.parse("other.example.org|8.8.8.8", digest))
        assertNull(RelayProfile.parse("relay.example.org|8.8.8.8|123", digest))
    }

    @Test fun endpointIsANameAndOptionalPublicIpv4NeverChangesTheTlsName() {
        val endpoint = checkNotNull(DormEndpoint.parse(" Relay.Example.ORG ", "9443", "8.8.8.8"))
        assertEquals("relay.example.org", endpoint.host)
        assertEquals("8.8.8.8", endpoint.resolve().address.hostAddress)
        assertEquals(9443, endpoint.resolve().port)
        assertNull(DormEndpoint.parse("relay.example.org", "443", "")?.ipv4)
        for (address in listOf(
            "0.0.0.0", "127.0.0.1", "10.0.0.42", "224.0.0.1", "192.168.1.1", "172.20.1.1", "169.254.1.2",
            "192.0.2.3", "100.64.0.1", "198.18.0.1", "203.0.113.1", "255.255.255.255",
            "::1", "00.1.1.1", "1234", "25.256.7.8", "127.1", "example.org", "8.8.8.8:443",
        )) assertNull(address, DormEndpoint.parse("relay.example.org", "443", address))
        for (name in listOf(
            "http://relay.example.org", "relay.example.org:443", "user@relay.example.org", "relay.local", "ssgl.usst.edu.cn",
            "relay.example.org/path", "127.0.0.1", "localhost", "relay..example.org", "foo.-bar.net", "bad.host?x=1",
        )) assertNull(name, DormEndpoint.parse(name, "443", ""))
        for (port in listOf("0", "65536", "80x", "-1", " 443", "1.0")) assertNull(DormEndpoint.parse("relay.example.org", port, ""))
    }
}
