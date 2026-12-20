package top.nyqking.wallet

import java.net.URI
import java.net.URLDecoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive

/** Parse only a single device reference. Never navigate to a scanned URL or forward its other fields. */
class BathReference private constructor(val value: String, val mac: Boolean) {
    companion object {
        private val serial = Regex("[A-Za-z0-9][A-Za-z0-9_-]{2,63}")
        private val hardware = Regex("(?i)(?:[a-f0-9]{2}:){5}[a-f0-9]{2}|(?:[a-f0-9]{2}-){5}[a-f0-9]{2}")
        private val names = setOf("deviceid", "deviceno", "devicecode", "mac", "blemac", "devicemac", "id")

        fun parse(raw: String): BathReference? = runCatching {
            val text = raw.trim()
            require(text.length in 3..2048 && text.none(Char::isISOControl))
            if (hardware.matches(text)) return mac(text)
            if (serial.matches(text) && text.any(Char::isDigit) && !text.matches(Regex("1[0-9]{10}"))) {
                return BathReference(text, false)
            }
            val fields = when {
                text.startsWith("{") -> {
                    val obj = Json.parseToJsonElement(text) as kotlinx.serialization.json.JsonObject
                    obj.map { (k, v) -> k to (v as? JsonPrimitive)?.content.orEmpty() }
                }
                else -> {
                    val uri = URI(text)
                    val host = uri.host.orEmpty().lowercase()
                    require(uri.scheme in setOf("https", "http") && uri.rawUserInfo == null &&
                        uri.port in listOf(-1, 80, 443) &&
                        (host == "whxinna.com" || host.endsWith(".whxinna.com")))
                    val parts = listOfNotNull(uri.rawQuery, uri.rawFragment?.substringAfter('?', "")).filter { it.isNotBlank() }
                    if (parts.isEmpty()) {
                        val pair = uri.path.trim('/').split('/')
                        require(pair.size >= 2 && pair[pair.lastIndex - 1].lowercase() in setOf("device","bath","shower"))
                        listOf("deviceId" to pair.last())
                    } else parts.flatMap { query ->
                        query.split('&').map {
                            URLDecoder.decode(it.substringBefore('='), "UTF-8") to
                                URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
                        }
                    }
                }
            }
            val (key, value) = fields.map { it.first.lowercase().replace("_","") to it.second }
                .filter { it.first in names }.single()
            if (key.endsWith("mac")) mac(value) else {
                require(serial.matches(value) && value.any(Char::isDigit))
                BathReference(value, false)
            }
        }.getOrNull()

        private fun mac(text: String): BathReference {
            require(hardware.matches(text) || text.matches(Regex("(?i)[a-f0-9]{12}")))
            val hex = text.replace(":", "").replace("-", "").uppercase()
            require(hex != "000000000000" && hex != "FFFFFFFFFFFF")
            return BathReference(hex.chunked(2).joinToString(":"), true)
        }
    }
}

class BathDevice(val id: String, val name: String, val location: String, val status: String)

interface BathDeviceAccess {
    suspend fun findBathDevice(owner: WalletId, reference: BathReference): BathDevice
    fun savedBathId(owner: WalletId): String?
    fun saveBathDevice(owner: WalletId, device: BathDevice?)
}
