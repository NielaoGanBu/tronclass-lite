package top.nyqking.tronclasslite.data

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * 教室蓝牙广播（Beacon）被动扫描：
 * 厂商数据 manufacturerId = 0xFFFF，内容 ASCII "WG" + 至多 11 位报文；设备名以 "WG" 开头时亦识别。
 */
class BeaconScanner(private val context: Context) {
    data class Hit(
        val message: String,
        val rollcallId: Long,
        val nonce: String,
        val timestamp: Long,
        val rssi: Int,
    )

    private var callback: ScanCallback? = null

    companion object {
        const val MANUFACTURER_ID = 0xFFFF
        const val PREFIX = "WG"
        const val MESSAGE_MAX = 11
        private const val ALPHABET = "2O9AuFNPDx4gtJwS3ye7l1Mq0dEB5HsaKInikRmLhjpG6b8fzQrCcvo"

        fun isNonceLetter(c: Char) = c in 'T'..'Z'

        fun decode56(s: String): Long {
            var v = 0L
            for (c in s) {
                val i = ALPHABET.indexOf(c)
                if (i < 0) return 0L
                v = v * ALPHABET.length + i
            }
            return v
        }

        fun messageOf(bytes: ByteArray?): String? {
            if (bytes == null) return null
            if (bytes.size < PREFIX.length + 1 || bytes.size > PREFIX.length + MESSAGE_MAX) return null
            if (bytes[0] != 'W'.code.toByte() || bytes[1] != 'G'.code.toByte()) return null
            return String(bytes, PREFIX.length, bytes.size - PREFIX.length, Charsets.US_ASCII)
        }

        fun messageOfDeviceName(name: String?): String? {
            if (name == null || !name.startsWith(PREFIX)) return null
            if (name.length > PREFIX.length + MESSAGE_MAX) return null
            return name.substring(PREFIX.length)
        }

        fun parseMessage(message: String): Pair<Long, String>? {
            for (i in message.indices) {
                if (isNonceLetter(message[i])) {
                    return decode56(message.substring(0, i)) to message.substring(i)
                }
            }
            return null
        }
    }

    private val adapter
        get() = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    fun hasPermission(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) ==
            PackageManager.PERMISSION_GRANTED
    } else {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    fun readyProblem(): String? {
        val a = adapter ?: return "这台设备不支持蓝牙，无法完成蓝牙雷达点名"
        if (!a.isEnabled) return "请先打开系统蓝牙，再点一次签到"
        if (!hasPermission()) return "未授予蓝牙扫描权限"
        return null
    }

    @SuppressLint("MissingPermission")
    fun start(onHit: (Hit) -> Unit): String? {
        readyProblem()?.let { return it }
        val scanner = adapter?.bluetoothLeScanner ?: return "蓝牙扫描器不可用"
        stop()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .build()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val record = result.scanRecord ?: return
                val message = messageOf(record.getManufacturerSpecificData(MANUFACTURER_ID))
                    ?: messageOfDeviceName(record.deviceName)
                    ?: return
                val parsed = parseMessage(message) ?: return
                onHit(Hit(message, parsed.first, parsed.second, System.currentTimeMillis(), result.rssi))
            }

            override fun onScanFailed(errorCode: Int) {
                stop()
            }
        }
        callback = cb
        runCatching { scanner.startScan(null, settings, cb) }
            .onFailure {
                callback = null
                return "蓝牙扫描启动失败，请确认蓝牙已开启"
            }
        return null
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        val cb = callback ?: return
        callback = null
        runCatching { adapter?.bluetoothLeScanner?.stopScan(cb) }
    }
}
