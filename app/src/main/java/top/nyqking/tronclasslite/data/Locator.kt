package top.nyqking.tronclasslite.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * 手机前台单次 GPS/网络定位：拿到原始 WGS-84 坐标，提交前由 GeoCrypto 转换为 GCJ-02。
 */
class Locator(private val context: Context) {
    fun hasPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        return fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED
    }

    suspend fun locate(timeoutMs: Long = 20_000): Location? {
        if (!hasPermission()) return null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val enabled = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        if (enabled.isEmpty()) return null

        val fresh = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<Result<Location>> { cont ->
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        runCatching { lm.removeUpdates(this) }
                        if (cont.isActive) cont.resume(Result.success(location))
                    }

                    override fun onProviderEnabled(provider: String) = Unit
                    override fun onProviderDisabled(provider: String) = Unit
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                }
                val provider = if (LocationManager.GPS_PROVIDER in enabled) {
                    LocationManager.GPS_PROVIDER
                } else {
                    enabled.first()
                }
                try {
                    lm.requestLocationUpdates(provider, 1_000L, 0f, listener, Looper.getMainLooper())
                } catch (e: SecurityException) {
                    // A revoked permission must not turn into a timeout and a cached-location fallback.
                    if (cont.isActive) cont.resume(Result.failure(e))
                } catch (e: IllegalArgumentException) {
                    if (cont.isActive) cont.resume(Result.failure(e))
                }
                cont.invokeOnCancellation { runCatching { lm.removeUpdates(listener) } }
            }
        }
        if (!hasPermission()) return null
        if (fresh != null) return fresh.getOrNull()

        val recent = enabled.mapNotNull { provider ->
            try {
                lm.getLastKnownLocation(provider)
            } catch (_: SecurityException) {
                return null
            } catch (_: IllegalArgumentException) {
                null
            }
        }.maxByOrNull { it.time }
        return recent?.takeIf { hasPermission() && System.currentTimeMillis() - it.time < 10 * 60_000 }
    }
}
