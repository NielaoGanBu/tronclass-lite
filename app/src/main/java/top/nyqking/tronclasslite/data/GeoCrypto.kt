package top.nyqking.tronclasslite.data

import java.security.MessageDigest
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 雷达点名所需的本地算法：
 * 1) WGS-84 -> GCJ-02 坐标转换（国内有效，境外原样返回）；
 * 2) 正版 TronClass 蓝牙雷达签名：md5(message + deviceId + userId + timestamp) + "," + timestamp。
 */
object GeoCrypto {
    private const val EARTH_A = 6378137.0
    private const val EE = 0.006693421622965943

    private fun outOfChina(lat: Double, lng: Double): Boolean =
        lng < 72.004 || lng > 137.8347 || lat < 0.8293 || lat > 55.8271

    private fun transform(x: Double, y: Double): Pair<Double, Double> {
        val xy = x * y
        val sqrtX = sqrt(abs(x))
        val radX = x * PI
        val radY = y * PI
        val base = 20.0 * sin(6.0 * radX) + 20.0 * sin(2.0 * radX)
        var dLat = base + 20.0 * sin(radY) + 40.0 * sin(radY / 3.0)
        var dLng = base + 20.0 * sin(radX) + 40.0 * sin(radX / 3.0)
        dLat += 160.0 * sin(radY / 12.0) + 320.0 * sin(radY / 30.0)
        dLng += 150.0 * sin(radX / 12.0) + 300.0 * sin(radX / 30.0)
        dLat *= 2.0 / 3.0
        dLng *= 2.0 / 3.0
        dLat += 2.0 * x - 100.0 + 3.0 * y + 0.2 * y * y + 0.1 * xy + 0.2 * sqrtX
        dLng += 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * xy + 0.1 * sqrtX
        return dLat to dLng
    }

    fun toGcj02(lat: Double, lng: Double): Pair<Double, Double> {
        if (outOfChina(lat, lng)) return lat to lng
        val (rawLat, rawLng) = transform(lng - 105.0, lat - 35.0)
        val rad = lat / 180.0 * PI
        var magic = sin(rad)
        magic = 1.0 - EE * magic * magic
        val sqrtMagic = sqrt(magic)
        val dLat = (rawLat * 180.0) / (((EARTH_A * (1.0 - EE)) / (magic * sqrtMagic)) * PI)
        val dLng = (rawLng * 180.0) / ((EARTH_A / sqrtMagic) * cos(rad) * PI)
        return (lat + dLat) to (lng + dLng)
    }

    fun md5Hex(input: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun radarSignalOf(
        beaconMessage: String,
        deviceId: String,
        userId: Long,
        timestampMs: Long,
    ): String {
        val hash = md5Hex("$beaconMessage$deviceId$userId$timestampMs")
        return "$hash,$timestampMs"
    }
}
