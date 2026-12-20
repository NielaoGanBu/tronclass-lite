package top.nyqking.kb

import android.content.Context
import android.security.KeyChain
import androidx.core.content.edit
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager

/** 拨号地址和 TLS 身份是两件事。地址可绕开普通网站的 CDN，永远不作为 SNI 或证书名。 */
internal class DormEndpoint private constructor(
    val host: String,
    val port: Int,
    val ipv4: String?,
) {
    fun resolve(): InetSocketAddress {
        val address = if (ipv4 != null) {
            InetAddress.getByAddress(ipv4.split('.').map { it.toInt().toByte() }.toByteArray())
        } else {
            // 同一次解析后直接使用地址对象拨号，防止二次解析变成内网目标。
            InetAddress.getAllByName(host).firstOrNull { it is Inet4Address && publicIpv4(it.hostAddress.orEmpty()) }
                ?: throw IOException("未解析到公网 IPv4")
        }
        return InetSocketAddress(address, port)
    }

    companion object {
        private val label = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
        private val octet = Regex("0|[1-9][0-9]{0,2}")

        fun publicIpv4(input: String): Boolean {
            val parts = input.split('.')
            if (parts.size != 4 || parts.any { !octet.matches(it) || it.toInt() > 255 }) return false
            val (a, b, c) = parts.map(String::toInt)
            return when (a) {
                0, 10, 127 -> false
                100 -> b !in 64..127
                169 -> b != 254
                172 -> b !in 16..31
                192 -> b != 168 && !(b == 0 && c in setOf(0, 2)) && !(b == 88 && c == 99)
                198 -> b !in 18..19 && !(b == 51 && c == 100)
                203 -> !(b == 0 && c == 113)
                else -> a < 224
            }
        }

        fun parse(name: String, port: String, ipv4: String): DormEndpoint? {
            val host = name.trim().lowercase(java.util.Locale.ROOT)
            val labels = host.split('.')
            if (host.length > 253 || labels.size < 2 || !labels.all(label::matches) ||
                !labels.last().matches(Regex("[a-z]{2,63}")) ||
                labels.last() in setOf("localhost", "local", "lan", "internal", "arpa") ||
                host == "usst.edu.cn" || host.endsWith(".usst.edu.cn")
            ) return null
            if (!port.matches(Regex("[1-9][0-9]{0,4}")) || port.toInt() !in 1..65535) return null
            val address = ipv4.trim().ifEmpty { null }
            if (address != null && !publicIpv4(address)) return null
            return DormEndpoint(host, port.toInt(), address)
        }
    }
}

internal sealed interface DormNetwork {
    data object Direct : DormNetwork
    data object Invalid : DormNetwork
    sealed interface Relay : DormNetwork { val endpoint: DormEndpoint }
    class Automatic(override val endpoint: DormEndpoint, val profile: String) : Relay {
        init {
            require(profile.isNotBlank() && endpoint.port == 9443 && endpoint.ipv4 != null)
        }
    }
    class Private(override val endpoint: DormEndpoint, val alias: String) : Relay {
        init { require(alias.isNotBlank()) }
    }
}

internal class DormAccessFailure(val problem: DormProblem) : IOException("宿舍专用连接失败 ($problem)")

/** 只存用户在系统选择的证书别名和非敏感连接参数。没有证书密码、PKCS#12 文件或校方凭据。 */
internal object DormNetworkStore {
    private fun prefs(context: Context) = context.getSharedPreferences("dorm_transport", Context.MODE_PRIVATE)

    @Synchronized
    fun endpointFor(context: Context, digest: String): DormEndpoint? {
        if (digest.isEmpty()) return null
        val saved = prefs(context).all
        if (saved["automatic"] == true) {
            val host = saved["host"] as? String
            val ip = saved["address"] as? String
            if (host != null && ip != null) {
                val matched = RelayProfile.parse("$host|$ip", digest)
                if (matched != null) {
                    runCatching { RelayProfile.save(context, matched) }.onSuccess {
                        prefs(context).edit {
                            remove("host"); remove("address"); remove("port")
                            putString("endpointId", digest)
                        }
                    }
                    return matched
                }
            }
        }
        return RelayProfile.load(context, digest)
    }

    fun read(context: Context, profile: String?, provisioned: DormEndpoint? = null): DormNetwork {
        val settings = prefs(context).all
        if (profile.isNullOrBlank() || settings["owner"] != profile) return DormNetwork.Direct
        if (settings["automatic"] == true) {
            // 新版本替换接入服务后重新征得同意，旧的动态设备证书不发给新地址。
            if (provisioned == null) return DormNetwork.Direct
            val id = settings["endpointId"] as? String
            if (id != null) {
                if (id != RelayProfile.digest(provisioned)) return DormNetwork.Direct
            } else if (settings["host"] != provisioned.host ||
                settings["address"] != provisioned.ipv4) return DormNetwork.Direct
            return DormNetwork.Automatic(provisioned, profile)
        }
        val endpoint = DormEndpoint.parse(
            settings["host"] as? String ?: "", settings["port"] as? String ?: "", settings["address"] as? String ?: "",
        ) ?: return DormNetwork.Invalid
        val alias = (settings["alias"] as? String)?.takeIf(String::isNotBlank) ?: return DormNetwork.Invalid
        return DormNetwork.Private(endpoint, alias)
    }

    @Synchronized
    fun save(context: Context, profile: String, choice: DormNetwork) {
        require(profile.isNotBlank() && choice != DormNetwork.Invalid)
        if (choice !is DormNetwork.Automatic) DormEnrollment.clearSession(context)
        prefs(context).edit {
            clear()
            if (choice is DormNetwork.Relay) {
                putString("owner", profile)
                when (choice) {
                    is DormNetwork.Automatic -> {
                        require(choice.profile == profile)
                        putBoolean("automatic", true)
                        putString("endpointId", RelayProfile.digest(choice.endpoint))
                    }
                    is DormNetwork.Private -> {
                        putString("host", choice.endpoint.host)
                        putString("port", choice.endpoint.port.toString())
                        putString("address", choice.endpoint.ipv4)
                        putString("alias", choice.alias)
                    }
                }
            }
        }
    }

    @Synchronized
    fun clear(context: Context) {
        prefs(context).edit { clear() }
        DormEnrollment.clearSession(context)
    }
}

/** 系统密钥句柄不导出、不写文件，也绝不向校方内层提供设备身份。 */
internal class DormDeviceIdentity(
    private val key: PrivateKey,
    private val chain: Array<X509Certificate>,
) : X509ExtendedKeyManager() {
    init {
        require(chain.isNotEmpty() && chain.first().basicConstraints < 0)
        chain.first().checkValidity()
        val purposes = chain.first().extendedKeyUsage
        require(purposes == null || "1.3.6.1.5.5.7.3.2" in purposes)
    }

    private fun supports(type: String?, issuers: Array<out Principal>?): Boolean =
        type != null && type.substringBefore('_').equals(key.algorithm, ignoreCase = true) &&
            (issuers.isNullOrEmpty() || chain.any { it.issuerX500Principal in issuers })

    override fun getClientAliases(type: String?, issuers: Array<out Principal>?) =
        if (supports(type, issuers)) arrayOf("device") else null

    override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) =
        "device".takeIf { types?.any { supports(it, issuers) } == true }

    override fun chooseEngineClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) =
        chooseClientAlias(types, issuers, null)

    override fun getCertificateChain(alias: String?) = arrayOf(chain.first()).takeIf { alias == "device" }
    override fun getPrivateKey(alias: String?) = key.takeIf { alias == "device" }
    override fun getServerAliases(type: String?, issuers: Array<out Principal>?): Array<String>? = null
    override fun chooseServerAlias(type: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null

    companion object {
        /** 仅从 IO 线程调用。选择被撤销、过期或系统拒绝时，提示重新选择，绝不静默降级。 */
        fun contextFor(context: Context, alias: String): SSLContext = try {
            val key = checkNotNull(KeyChain.getPrivateKey(context, alias))
            val chain = checkNotNull(KeyChain.getCertificateChain(context, alias))
            SSLContext.getInstance("TLS").apply { init(arrayOf(DormDeviceIdentity(key, chain)), null, null) }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw kotlinx.coroutines.CancellationException("设备证书读取已取消")
        } catch (_: Exception) {
            throw DormAccessFailure(DormProblem.DEVICE_CERTIFICATE)
        }
    }
}
