package top.nyqking.kb.ui

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/** Only observe the foreground campus page. Ignore initial registration and noisy capability changes. */
@Composable
internal fun rememberCampusConnectivity(enabled: Boolean): Int {
    val context = LocalContext.current.applicationContext
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(enabled, context) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        if (!enabled || manager == null) return@DisposableEffect onDispose {}
        val main = Handler(Looper.getMainLooper())
        var live = true
        var last = runCatching { manager.activeNetwork }.getOrNull()
        var validated = runCatching {
            last?.let { manager.getNetworkCapabilities(it) }
                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        }.getOrDefault(false)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) {
                if (network == last) validated = false
            }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (!live) return
                val ready = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                if (ready && (!validated || last != network)) revision++
                last = network
                validated = ready
            }
        }
        val registered = runCatching { manager.registerDefaultNetworkCallback(callback, main) }.isSuccess
        onDispose {
            live = false
            if (registered) runCatching { manager.unregisterNetworkCallback(callback) }
        }
    }
    return revision
}
