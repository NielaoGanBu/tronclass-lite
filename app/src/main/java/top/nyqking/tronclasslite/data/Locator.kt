package top.nyqking.tronclasslite.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat

/** 前台单次定位。所有系统版本都使用独立的 listener，便于同时竞速和统一注销。 */
internal class Locator(private val context: Context) : LocationSource {
    private val manager = context.getSystemService(LocationManager::class.java)

    override fun access(): LocationAccess = when {
        granted(Manifest.permission.ACCESS_FINE_LOCATION) -> LocationAccess.PRECISE
        granted(Manifest.permission.ACCESS_COARSE_LOCATION) -> LocationAccess.APPROXIMATE
        else -> LocationAccess.NONE
    }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun hasPermission() = access() != LocationAccess.NONE

    override fun locationEnabled() = manager?.let(LocationManagerCompat::isLocationEnabled) == true

    override fun fusedProvider(): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return LocationManager.FUSED_PROVIDER.takeIf { manager?.allProviders?.contains(it) == true }
    }

    override fun enabled(provider: String) = manager?.isProviderEnabled(provider) == true

    override fun nowMs() = SystemClock.elapsedRealtime()

    // 由 locate() 在读取缓存和注册前检查权限，竞态撤权由每个来源独立处理。
    @SuppressLint("MissingPermission")
    override fun cached(provider: String) = manager?.getLastKnownLocation(provider)?.sample()

    @SuppressLint("MissingPermission")
    override fun listen(provider: String, receive: (LocationSample?) -> Unit): () -> Unit {
        val lm = requireNotNull(manager)
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) = receive(location.sample())
            override fun onProviderDisabled(provider: String) = receive(null)
            override fun onProviderEnabled(provider: String) = Unit
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
        lm.requestLocationUpdates(provider, 1_000L, 0f, listener, Looper.getMainLooper())
        return { lm.removeUpdates(listener) }
    }
}

/** 保留原始 WGS-84 坐标和可选传感器值，仍由提交层转换为 GCJ-02。 */
private fun Location.sample() = LocationSample(
    elapsedMs = elapsedRealtimeNanos / 1_000_000,
    fix = RadarFix(
        latitude = latitude,
        longitude = longitude,
        accuracy = accuracy,
        altitude = if (hasAltitude()) altitude else null,
        altitudeAccuracy = if (hasVerticalAccuracy()) verticalAccuracyMeters else null,
        heading = if (hasBearing()) bearing else null,
        speed = if (hasSpeed()) speed else null,
    ),
)
