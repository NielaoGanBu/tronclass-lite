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
        private val unrelated = setOf("rollcallid", "courseid", "activityid", "share", "shareid", "accesscode")
        private val displayCode = Regex(""" *http://zhuli\.whxinna\.com/#([0-9]{7})""")
        private val jsonKey = Regex(""""(?:\\.|[^"\\])*"\s*:""")

        /** Only the unambiguous vendor screen code is eligible for the shared scanner. */
        fun display(raw: String): BathReference? = if (raw.length > 2048) null
            else displayCode.matchEntire(raw)?.let { BathReference(it.groupValues[1], false) }

        fun parse(raw: String): BathReference? = runCatching {
            require(raw.length in 3..2048 && raw.none(Char::isISOControl))
            display(raw)?.let { return it }
            val text = raw.trim()
            if (hardware.matches(text)) return mac(text)
            if (serial.matches(text) && text.any(Char::isDigit) && !text.matches(Regex("1[0-9]{10}"))) {
                return BathReference(text, false)
            }
            val fields = when {
                text.startsWith("{") -> {
                    val obj = Json.parseToJsonElement(text) as kotlinx.serialization.json.JsonObject
                    // A JSON map would silently collapse duplicate identifiers.
                    require(jsonKey.findAll(text).count() == obj.size)
                    obj.map { (k, v) -> k to (v as? JsonPrimitive)?.content.orEmpty() }
                }
                else -> {
                    val uri = URI(text)
                    val host = uri.host.orEmpty().lowercase()
                    require(uri.scheme in setOf("https", "http") && uri.rawUserInfo == null &&
                        uri.port in listOf(-1, 80, 443) &&
                        (host == "whxinna.com" || host.endsWith(".whxinna.com")))
                    // Only the legacy routed query form may use a fragment. In particular a
                    // malformed display code must not fall through to a different query ID.
                    uri.rawFragment?.let {
                        val route = it.substringBefore('?').trim('/').lowercase()
                        require('?' in it && (route.isEmpty() || route.first() in 'a'..'z') &&
                            route !in setOf("j", "scanner-jumper", "s", "share"))
                    }
                    require(uri.path !in setOf("/j", "/scanner-jumper", "/s", "/s/"))
                    val parts = listOfNotNull(uri.rawQuery, uri.rawFragment?.substringAfter('?', "")).filter { it.isNotBlank() }
                    val pair = uri.path.trim('/').split('/')
                    val fromPath = pair.size >= 2 && pair[pair.lastIndex - 1].lowercase() in setOf("device","bath","shower")
                    val queryFields = parts.flatMap { query ->
                        query.split('&').map {
                            URLDecoder.decode(it.substringBefore('='), "UTF-8") to
                                URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
                        }
                    }
                    if (fromPath) queryFields + ("deviceId" to pair.last()) else queryFields
                }
            }
            val (key, value) = fields.map { it.first.lowercase().replace("_","") to it.second }
                .also { all -> require(all.none { it.first in unrelated }) }
                .filter { it.first in names }.single()
            if (key.endsWith("mac")) mac(value) else {
                require(serial.matches(value) && value.any(Char::isDigit) && !value.matches(Regex("1[0-9]{10}")))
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
