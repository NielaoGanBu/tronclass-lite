package com.whxinna.kmp.crypto

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.random.Random

/**
 * Protocol signing, parameter encoding, and response decoding for Whxinna (ZhuLiLife).
 *
 * Matches `index.C7GcmV4d.js` in ZhuLiLife H5 bundle:
 * - Platform secret: `6d5dbb85b949447a95ff8fda9a9b759b`
 * - Platform base URL: `https://pm.whxinna.com`
 * - Sign: `MD5(toQueryString(params without sign) + "&key=" + key).uppercase()`
 * - Object param encoding (`base64_<key>`): UTF-8 bytes of `JSON.stringify(obj)` -> Base64 URL-safe (`+`->`-`, `/`->`_`).
 * - Response `data` decoding: `_`->`/`, `-`->`+`, pad `=`, Base64 decode -> UTF-8 string -> JSON parse.
 */
object WhxinnaSigner {
    const val PLATFORM_SECRET: String = "6d5dbb85b949447a95ff8fda9a9b759b"
    const val PLATFORM_BASE_URL: String = "https://pm.whxinna.com"
    const val ALIPAY_MINI_APP_ID: String = "2021001155694496"

    /**
     * Builds the exact official H5 Alipay Mini-Program URL (`index.C7GcmV4d.js` `Gn()` + `qn()`)
     * for Alipay withhold / ZCard agreement signing.
     */
    fun buildAlipayWithholdSignUrl(
        userId: String,
        pid: String,
        phone: String,
        type: String = "alipayWithhold"
    ): String {
        val queryParams = mapOf(
            "LaunchType" to "App",
            "phone" to phone,
            "pid" to pid,
            "source" to "app",
            "type" to type,
            "userid" to userId
        )
        val rawQuery = toQueryString(queryParams)
        val encodedQuery = percentEncodeQuery(rawQuery)
        return "alipays://platformapi/startapp?appId=$ALIPAY_MINI_APP_ID&page=/pages/AppPaySign/AppPaySign&query=$encodedQuery"
    }

    private fun percentEncodeQuery(input: String): String {
        val hex = "0123456789ABCDEF"
        val sb = StringBuilder(input.length * 2)
        for (b in input.encodeToByteArray()) {
            val c = b.toInt() and 0xFF
            val isUnreserved = (c in 'A'.code..'Z'.code) ||
                (c in 'a'.code..'z'.code) ||
                (c in '0'.code..'9'.code) ||
                c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code
            if (isUnreserved) {
                sb.append(c.toChar())
            } else {
                sb.append('%')
                sb.append(hex[c ushr 4])
                sb.append(hex[c and 0x0F])
            }
        }
        return sb.toString()
    }

    private const val NONCE_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun generateNonceString(length: Int = 32): String {
        val sb = StringBuilder(length)
        repeat(length) {
            sb.append(NONCE_CHARS[Random.nextInt(NONCE_CHARS.length)])
        }
        return sb.toString()
    }

    fun generateTimestamp(): String = currentEpochSeconds().toString()

    /**
     * Sorts keys lexicographically, filters null/blank values, formats `k=JSON.stringify(v)`,
     * joins with `&`, and removes all `"` and spaces ` `.
     */
    fun toQueryString(params: Map<String, Any?>): String {
        val jsonMap = params.mapValues { (_, v) -> toJsonElement(v) }
        return toQueryStringFromJson(jsonMap)
    }

    fun toQueryStringFromJson(params: Map<String, JsonElement?>): String {
        return params.entries
            .asSequence()
            .filter { (_, v) -> !isNullOrBlankElement(v) }
            .sortedBy { it.key }
            .joinToString("&") { (k, v) -> "$k=${v.toString()}" }
            .replace("\"", "")
            .replace(" ", "")
    }

    /**
     * Computes `MD5(toQueryString(params without sign) + "&key=" + key).uppercase()`.
     */
    fun getSign(params: Map<String, Any?>, key: String): String {
        val filtered = params.filterKeys { it != "sign" }
        val query = toQueryString(filtered)
        return md5Hex("$query&key=$key").uppercase()
    }

    fun getSignFromJson(params: Map<String, JsonElement?>, key: String): String {
        val filtered = params.filterKeys { it != "sign" }
        val query = toQueryStringFromJson(filtered)
        return md5Hex("$query&key=$key").uppercase()
    }

    /**
     * Encodes a JSON string (or object) for `base64_<key>` query parameters.
     * In `index.C7GcmV4d.js`, `encode()` converts `encodeURIComponent` `%XX` back to raw UTF-8 bytes
     * before `btoa`, then replaces `+` -> `-` and `/` -> `_`.
     */
    @OptIn(ExperimentalEncodingApi::class)
    fun encodeObjectParam(jsonString: String): String {
        val bytes = jsonString.encodeToByteArray()
        return Base64.Default.encode(bytes)
            .replace('+', '-')
            .replace('/', '_')
    }

    fun encodeObjectParam(element: JsonElement): String = encodeObjectParam(element.toString())

    /**
     * Decodes a URL-safe Base64 string (`_`->`/`, `-`->`+`, padded with `=`) to UTF-8 text.
     */
    @OptIn(ExperimentalEncodingApi::class)
    fun decodeBase64UrlUtf8(encoded: String): String {
        val trimmed = encoded.trim()
        if (trimmed.isEmpty()) return ""
        val normalized = trimmed
            .replace('_', '/')
            .replace('-', '+')
        val padded = when (normalized.length % 4) {
            2 -> "$normalized=="
            3 -> "$normalized="
            else -> normalized
        }
        val bytes = Base64.Default.decode(padded)
        return bytes.decodeToString()
    }

    /**
     * Decodes response `data` field from Base64 URL-safe UTF-8 into a [JsonElement].
     * If the decoded string is not valid JSON, returns it wrapped as a [JsonPrimitive].
     */
    fun decodeData(data: String): JsonElement {
        val decoded = decodeBase64UrlUtf8(data)
        if (decoded.isEmpty()) return JsonPrimitive("")
        return try {
            json.parseToJsonElement(decoded)
        } catch (_: Exception) {
            JsonPrimitive(decoded)
        }
    }

    /**
     * Verifies the response `sign` for project API responses.
     * Matches `checkSign(resp)` in `index.C7GcmV4d.js`:
     * - If `sign` is absent/empty -> returns true.
     * - Requires valid numeric `timestamp` and non-blank `secretKey`.
     * - Compares `getSign(resp without sign, secretKey)` with `resp.sign`.
     */
    fun checkSign(responseJsonObject: JsonObject, secretKey: String): Boolean {
        val sign = responseJsonObject["sign"]?.let {
            if (it is JsonPrimitive) it.contentOrNull else null
        }
        if (sign.isNullOrBlank()) return true

        val tsStr = responseJsonObject["timestamp"]?.let {
            if (it is JsonPrimitive) it.contentOrNull else null
        } ?: return false
        if (tsStr.toLongOrNull() == null) return false
        if (secretKey.isBlank()) return false

        val expected = getSignFromJson(responseJsonObject, secretKey)
        return expected.equals(sign, ignoreCase = true)
    }

    /**
     * Prepares request parameters:
     * 1. Converts any object-valued entries ([JsonObject], [JsonArray], or [Map]) to `base64_<key>`.
     * 2. Injects `timestamp`, `noncestr`, and computes `sign` if [secretKey] is non-blank.
     */
    fun signRequestParams(
        rawParams: Map<String, Any?>,
        secretKey: String,
        timestamp: String = generateTimestamp(),
        nonceStr: String = generateNonceString()
    ): Map<String, String> {
        val processed = linkedMapOf<String, JsonElement>()
        for ((k, v) in rawParams) {
            if (v == null) continue
            when (v) {
                is JsonObject -> processed["base64_$k"] = JsonPrimitive(encodeObjectParam(v))
                is JsonArray -> processed["base64_$k"] = JsonPrimitive(encodeObjectParam(v))
                is Map<*, *> -> {
                    val obj = toJsonElement(v)
                    processed["base64_$k"] = JsonPrimitive(encodeObjectParam(obj))
                }
                is String -> if (v.isNotBlank()) processed[k] = JsonPrimitive(v)
                else -> processed[k] = toJsonElement(v)
            }
        }
        processed["timestamp"] = JsonPrimitive(timestamp)
        processed["noncestr"] = JsonPrimitive(nonceStr)
        if (secretKey.isNotBlank()) {
            processed["sign"] = JsonPrimitive(getSignFromJson(processed, secretKey))
        }
        return processed.mapValues { (_, v) ->
            if (v is JsonPrimitive) v.content else v.toString()
        }
    }

    private fun isNullOrBlankElement(element: JsonElement?): Boolean {
        if (element == null || element is JsonNull) return true
        if (element is JsonPrimitive && element.isString && element.content.isEmpty()) return true
        return false
    }

    private fun toJsonElement(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is JsonElement -> value
        is String -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is Map<*, *> -> JsonObject(
            value.entries
                .filter { it.key != null }
                .associate { (k, v) -> k.toString() to toJsonElement(v) }
        )
        is Iterable<*> -> JsonArray(value.map { toJsonElement(it) })
        else -> JsonPrimitive(value.toString())
    }

    /**
     * Pure Kotlin RFC 1321 MD5 implementation (cross-platform, zero external dependencies).
     */
    fun md5Hex(input: String): String {
        val digest = md5Bytes(input.encodeToByteArray())
        val hexChars = "0123456789abcdef"
        val sb = StringBuilder(32)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            sb.append(hexChars[v ushr 4])
            sb.append(hexChars[v and 0x0F])
        }
        return sb.toString()
    }

    private val md5Shift = intArrayOf(
        7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22,
        5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20,
        4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23,
        6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21
    )

    private val md5K = intArrayOf(
        0xd76aa478.toInt(), 0xe8c7b756.toInt(), 0x242070db, 0xc1bdceee.toInt(),
        0xf57c0faf.toInt(), 0x4787c62a, 0xa8304613.toInt(), 0xfd469501.toInt(),
        0x698098d8, 0x8b44f7af.toInt(), 0xffff5bb1.toInt(), 0x895cd7be.toInt(),
        0x6b901122, 0xfd987193.toInt(), 0xa679438e.toInt(), 0x49b40821,
        0xf61e2562.toInt(), 0xc040b340.toInt(), 0x265e5a51, 0xe9b6c7aa.toInt(),
        0xd62f105d.toInt(), 0x02441453, 0xd8a1e681.toInt(), 0xe7d3fbc8.toInt(),
        0x21e1cde6, 0xc33707d6.toInt(), 0xf4d50d87.toInt(), 0x455a14ed,
        0xa9e3e905.toInt(), 0xfcefa3f8.toInt(), 0x676f02d9, 0x8d2a4c8a.toInt(),
        0xfffa3942.toInt(), 0x8771f681.toInt(), 0x6d9d6122, 0xfde5380c.toInt(),
        0xa4beea44.toInt(), 0x4bdecfa9, 0xf6bb4b60.toInt(), 0xbebfbc70.toInt(),
        0x289b7ec6, 0xeaa127fa.toInt(), 0xd4ef3085.toInt(), 0x04881d05,
        0xd9d4d039.toInt(), 0xe6db99e5.toInt(), 0x1fa27cf8, 0xc4ac5665.toInt(),
        0xf4292244.toInt(), 0x432aff97, 0xab9423a7.toInt(), 0xfc93a039.toInt(),
        0x655b59c3, 0x8f0ccc92.toInt(), 0xffeff47d.toInt(), 0x85845dd1.toInt(),
        0x6fa87e4f, 0xfe2ce6e0.toInt(), 0xa3014314.toInt(), 0x4e0811a1,
        0xf7537e82.toInt(), 0xbd3af235.toInt(), 0x2ad7d2bb, 0xeb86d391.toInt()
    )

    private fun md5Bytes(message: ByteArray): ByteArray {
        val msgLen = message.size
        val numBlocks = ((msgLen + 8) ushr 6) + 1
        val totalLen = numBlocks shl 6
        val padded = ByteArray(totalLen)
        message.copyInto(padded)
        padded[msgLen] = 0x80.toByte()

        val bitLen = msgLen.toLong() shl 3
        for (i in 0 until 8) {
            padded[totalLen - 8 + i] = ((bitLen ushr (8 * i)) and 0xFFL).toByte()
        }

        var a0 = 0x67452301
        var b0 = 0xefcdab89.toInt()
        var c0 = 0x98badcfe.toInt()
        var d0 = 0x10325476

        val m = IntArray(16)
        for (block in 0 until numBlocks) {
            val offset = block shl 6
            for (j in 0 until 16) {
                val idx = offset + (j shl 2)
                m[j] = (padded[idx].toInt() and 0xFF) or
                    ((padded[idx + 1].toInt() and 0xFF) shl 8) or
                    ((padded[idx + 2].toInt() and 0xFF) shl 16) or
                    ((padded[idx + 3].toInt() and 0xFF) shl 24)
            }

            var a = a0
            var b = b0
            var c = c0
            var d = d0

            for (i in 0 until 64) {
                val f: Int
                val g: Int
                when {
                    i < 16 -> {
                        f = (b and c) or (b.inv() and d)
                        g = i
                    }
                    i < 32 -> {
                        f = (d and b) or (d.inv() and c)
                        g = (5 * i + 1) and 15
                    }
                    i < 48 -> {
                        f = b xor c xor d
                        g = (3 * i + 5) and 15
                    }
                    else -> {
                        f = c xor (b or d.inv())
                        g = (7 * i) and 15
                    }
                }
                val temp = d
                d = c
                c = b
                b += (a + f + md5K[i] + m[g]).rotateLeft(md5Shift[i])
                a = temp
            }

            a0 += a
            b0 += b
            c0 += c
            d0 += d
        }

        val out = ByteArray(16)
        val state = intArrayOf(a0, b0, c0, d0)
        for (i in 0 until 4) {
            val v = state[i]
            out[i * 4] = (v and 0xFF).toByte()
            out[i * 4 + 1] = ((v ushr 8) and 0xFF).toByte()
            out[i * 4 + 2] = ((v ushr 16) and 0xFF).toByte()
            out[i * 4 + 3] = ((v ushr 24) and 0xFF).toByte()
        }
        return out
    }
}
