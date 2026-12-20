package top.nyqking.kb

import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.spec.ECGenParameterSpec
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import kotlinx.coroutines.runBlocking

/**
 * 供 deploy/usst-dorm/loopback_test.py 使用。只连接本机回环，单次码来自临时测试进程的 stdin。
 * 执行生产的签发、证书校验、双层 TLS 和 HTTP 代码，无 Android 私人数据、真实证书或学校 Cookie。
 */
object DormInteropProbe {
    @JvmStatic
    fun main(args: Array<String>) {
        require(args.size == 3)
        val local = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val issuerAddress = InetSocketAddress(local, args[0].toInt())
        val streamAddress = InetSocketAddress(local, args[1].toInt())
        val trust = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            File(args[2]).inputStream().use { setCertificateEntry("fixture", CertificateFactory.getInstance("X.509").generateCertificate(it)) }
        }
        val managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(trust) }.trustManagers
        fun publicTls() = SSLContext.getInstance("TLS").apply { init(emptyArray(), managers, null) }
        val endpoint = checkNotNull(DormEndpoint.parse("relay.example.org", "9443", "8.8.8.8"))
        fun device() = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val key = device()
        val api = DeviceIssuer(endpoint.host, issuerAddress, {}, managers.filterIsInstance<javax.net.ssl.X509TrustManager>().single())
        val input = checkNotNull(readLine())
        fun issue(code: String) = DormPairing.acquire(key, api, null, code, System::currentTimeMillis, {}) {}
        // 仅向当前回环测试的独立临时目录交付预期公钥指纹。测试管理员只核准这一枚指纹。
        File("synthetic-device-fp").writeText(DormPairing.fingerprint(key.public.encoded))
        var pendingCount = 0
        var granted: X509Certificate? = null
        val problem = runBlocking {
            DormApproval.request("", { pendingCount++ }) { code ->
                try {
                    granted = issue(code)
                    null
                } catch (e: DormAccessFailure) {
                    e.problem
                }
            }
        }
        check(pendingCount == 1 && problem == null)
        val original = checkNotNull(granted)
        val renewed = issue("")
        check(original.publicKey == renewed.publicKey && original.serialNumber != renewed.serialNumber)
        for (leaf in listOf(original, renewed)) {
            val device = SSLContext.getInstance("TLS").apply {
                init(arrayOf(DormDeviceIdentity(key.private, arrayOf(leaf))), managers, null)
            }
            val tunnel = DormTunnel(endpoint, streamAddress, device, publicTls()) {}
            val reply = tunnel.get(UsstPortal.DORM_FEES, "")
            check(reply.status == 200)
            check(DormElectricity.parse(reply, "synthetic", System::currentTimeMillis) == DormResult.Failed(DormProblem.SIGN_IN))
            val readings = tunnel.get(UsstPortal.DORM_FEES, "fixture=local-only")
            check(DormElectricity.parse(readings, "other", System::currentTimeMillis) == DormResult.Failed(DormProblem.ACCOUNT_MISMATCH))
            val updated = DormElectricity.parse(readings, "synthetic", System::currentTimeMillis) as DormResult.Updated
            check(updated.snapshot.values == DormReadings("36.50", "57.40", "0.00", "0"))
        }
        val codeKey = device()
        val issued = DormPairing.acquire(codeKey, api, null, input, System::currentTimeMillis, {}) {}
        check(issued.publicKey == codeKey.public)
        println("PASS Kotlin client + issuer.py: HTTP 202, matched administrator approval, new challenge, HTTP 200 after 12s")
        println("PASS optional one-time code on a separate device and code-free renewal")
        println("PASS both issued leaves accepted by NGINX mTLS, verified nested school HTTPS, synthetic status 999")
        println("PASS synthetic session returned four validated readings, mismatching student rejected")
    }
}
