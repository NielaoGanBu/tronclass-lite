package top.nyqking.kb

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.core.content.edit
import com.google.gson.JsonObject
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.ByteArrayInputStream
import java.io.StringReader
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** 仅签发端可用的无状态 JSON POST。没有 Cookie、学号、用户 ID、设备序列号或学校票据。 */
internal fun interface DormIssuer {
    fun post(path: String, json: String): UsstPortal.Response
}

/** 仅本次显式授权操作持有此循环，不登记后台任务。每次 probe 都走一次新的 challenge。 */
internal object DormApproval {
    const val INTERVAL_MS = 12_000L
    const val TIMEOUT_MS = 120_000L
    private class Outcome(val problem: DormProblem?)

    suspend fun request(
        code: String,
        pending: () -> Unit,
        probe: suspend (String) -> DormProblem?,
    ): DormProblem? {
        val result = withTimeoutOrNull(TIMEOUT_MS) {
            var previous: DormProblem?
            do {
                currentCoroutineContext().ensureActive()
                previous = probe(code)
                currentCoroutineContext().ensureActive()
                if (previous == DormProblem.PENDING_APPROVAL) {
                    if (code.isNotEmpty()) return@withTimeoutOrNull Outcome(DormProblem.ENROLL_FAILED)
                    pending()
                    delay(INTERVAL_MS)
                }
            } while (previous == DormProblem.PENDING_APPROVAL)
            Outcome(previous)
        } ?: return DormProblem.APPROVAL_TIMEOUT
        return result.problem
    }
}

internal object DormPairing {
    const val RENEW_BEFORE_MS = 2 * 60 * 60 * 1000L
    private const val DAY_MS = 24 * 60 * 60 * 1000L
    private val challengeFormat = Regex("[0-9a-f]{64}")
    private val codeFormat = Regex("[0-9a-f]{20}")

    fun normalizeCode(text: String): String? = text.filterNot(Char::isWhitespace)
        .lowercase(Locale.ROOT).takeIf { it.isEmpty() || codeFormat.matches(it) }

    fun fingerprint(publicKey: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(publicKey).toHexString()

    fun keyAlias(profile: String, endpoint: DormEndpoint): String {
        require(profile.isNotBlank())
        return "usst_dorm_v1_" + fingerprint("$profile|${endpoint.host}|${endpoint.ipv4}".toByteArray(Charsets.UTF_8))
    }

    private fun field(response: UsstPortal.Response, name: String, acceptPending: Boolean = false): String {
        when (response.status) {
            403 -> throw DormAccessFailure(DormProblem.PAIRING_REQUIRED)
            429 -> throw DormAccessFailure(DormProblem.RATE_LIMITED)
            202 -> require(acceptPending)
            200 -> Unit
            else -> throw DormAccessFailure(DormProblem.ENROLL_FAILED)
        }
        require(response.contentType?.substringBefore(';')?.trim().equals("application/json", ignoreCase = true))
        require(response.body.length <= 16 * 1024)
        return JsonReader(StringReader(response.body)).use { reader ->
            reader.strictness = Strictness.STRICT
            reader.beginObject()
            if (response.status == 202) {
                require(reader.nextName() == "pending" && reader.peek() == JsonToken.BOOLEAN && reader.nextBoolean())
                reader.endObject()
                require(reader.peek() == JsonToken.END_DOCUMENT)
                throw DormAccessFailure(DormProblem.PENDING_APPROVAL)
            }
            var result: String? = null
            while (reader.hasNext()) {
                if (reader.nextName() == name) {
                    require(result == null && reader.peek() == JsonToken.STRING)
                    result = reader.nextString()
                } else reader.skipValue()
            }
            reader.endObject()
            require(reader.peek() == JsonToken.END_DOCUMENT)
            checkNotNull(result)
        }
    }

    /** 除系统的 HTTPS 服务端验证外，还要验证证书是当前设备对应的、有效的短期客户端叶证书。 */
    fun leaf(encoded: String, publicKey: ByteArray, now: Long): X509Certificate? = runCatching {
        require(encoded.length in 32..12_288)
        val bytes = Base64.getDecoder().decode(encoded)
        require(Base64.getEncoder().encodeToString(bytes) == encoded)
        val cert = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(bytes)) as X509Certificate
        require(cert.encoded.contentEquals(bytes) && cert.publicKey.encoded.contentEquals(publicKey))
        require(cert.basicConstraints < 0)
        require(cert.extendedKeyUsage?.contains("1.3.6.1.5.5.7.3.2") != false)
        require(cert.keyUsage?.firstOrNull() != false)
        cert.checkValidity(Date(now))
        // 允许签发端为时钟偏差回退开始时间，禁止误存长期设备证书。
        require(cert.notAfter.time - now <= DAY_MS + 15 * 60_000L)
        cert
    }.getOrNull()

    fun acquire(
        key: KeyPair,
        issuer: DormIssuer,
        stored: String?,
        code: String,
        now: () -> Long,
        guard: () -> Unit,
        save: (String) -> Unit,
    ): X509Certificate {
        try {
            guard()
            val normalized = normalizeCode(code) ?: throw DormAccessFailure(DormProblem.PAIRING_REQUIRED)
            val publicKey = key.public.encoded
            val previous = stored?.let { leaf(it, publicKey, now()) }
            if (normalized.isEmpty() && previous != null && previous.notAfter.time - now() > RENEW_BEFORE_MS) return previous
            val challenge = field(issuer.post("/v1/challenge", "{}"), "challenge")
            require(challengeFormat.matches(challenge))
            guard()
            val signature = Signature.getInstance("SHA256withECDSA").run {
                initSign(key.private)
                update("usst-dorm-v1:$challenge".toByteArray(Charsets.UTF_8))
                sign()
            }
            val body = JsonObject().apply {
                addProperty("challenge", challenge)
                addProperty("publicKey", Base64.getEncoder().encodeToString(publicKey))
                addProperty("signature", Base64.getEncoder().encodeToString(signature))
                if (normalized.isNotEmpty()) addProperty("code", normalized)
            }.toString()
            require(body.toByteArray(Charsets.UTF_8).size <= 4096)
            guard()
            val reply = issuer.post("/v1/enroll", body)
            guard()
            val encoded = field(reply, "certificate", acceptPending = normalized.isEmpty())
            guard()
            val verified = checkNotNull(leaf(encoded, publicKey, now()))
            require(verified.notAfter.time - now() > RENEW_BEFORE_MS)
            save(encoded)
            return verified
        } catch (e: CancellationException) {
            throw e
        } catch (e: DormAccessFailure) {
            throw e
        } catch (_: Exception) {
            throw DormAccessFailure(DormProblem.ENROLL_FAILED)
        }
    }
}

/** 只在授权或本人主动查询时工作。用户的 EC 私钥始终留在系统 AndroidKeyStore。 */
internal object DormEnrollment {
    private val generation = AtomicLong()
    private val enrollmentLock = Any()
    private const val STORE = "AndroidKeyStore"
    private fun prefs(context: Context) = context.getSharedPreferences("dorm_device_leaf", Context.MODE_PRIVATE)

    @Synchronized
    fun clearSession(context: Context) {
        generation.incrementAndGet()
        prefs(context).edit { clear() }
    }

    private fun loadOrGenerate(alias: String): KeyPair = try {
        val store = KeyStore.getInstance(STORE).apply { load(null) }
        val existing = store.getKey(alias, null) as? PrivateKey
        if (existing != null) {
            KeyPair(checkNotNull(store.getCertificate(alias)).publicKey, existing)
        } else {
            val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                // SHA256withECDSA 用于挑战签名，系统 TLS 提供者也可使用预散列的握手签名。
                .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_NONE)
                .build()
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, STORE).apply {
                initialize(spec)
            }.generateKeyPair()
        }
    } catch (_: Exception) {
        throw DormAccessFailure(DormProblem.DEVICE_KEY)
    }

    suspend fun fingerprint(network: DormNetwork.Automatic): String = withContext(Dispatchers.IO) {
        synchronized(enrollmentLock) {
            val identity = loadOrGenerate(DormPairing.keyAlias(network.profile, network.endpoint))
            DormPairing.fingerprint(identity.public.encoded)
        }
    }

    suspend fun forget(context: Context, network: DormNetwork.Automatic): Boolean = withContext(Dispatchers.IO) {
        clearSession(context)
        synchronized(enrollmentLock) {
            runCatching {
                val alias = DormPairing.keyAlias(network.profile, network.endpoint)
                KeyStore.getInstance(STORE).apply { load(null) }.deleteEntry(alias)
            }.isSuccess
        }
    }

    /** 每次查询只准备一次外层 SSLContext，所有 CAS 回跳使用同一对设备密钥和经核对的叶证书。 */
    fun client(
        context: Context,
        network: DormNetwork.Automatic,
        valid: () -> Unit,
        code: String = "",
    ): SSLContext {
        val epoch = generation.get()
        fun guard() {
            valid()
            if (generation.get() != epoch) throw CancellationException("接入配置已变更")
        }
        return synchronized(enrollmentLock) {
            guard()
            val alias = DormPairing.keyAlias(network.profile, network.endpoint)
            val key = loadOrGenerate(alias)
            val previous = prefs(context).getString(alias, null)
            val certificate = DormPairing.acquire(
                key, DormTunnel.issuer(network.endpoint, ::guard, code.isNotBlank()), previous, code, System::currentTimeMillis, ::guard,
            ) { encoded ->
                synchronized(this@DormEnrollment) {
                    guard()
                    prefs(context).edit {
                        clear()
                        putString(alias, encoded)
                    }
                }
            }
            guard()
            // 叶证书来自专用设备 CA。服务端预置其 CA，客户端无需发送根证书。
            val manager = DormDeviceIdentity(key.private, arrayOf(certificate))
            SSLContext.getInstance("TLS").apply { init(arrayOf(manager), null, null) }
        }
    }
}
