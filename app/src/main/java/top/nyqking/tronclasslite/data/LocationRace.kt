package top.nyqking.tronclasslite.data

import android.location.LocationManager.GPS_PROVIDER
import android.location.LocationManager.NETWORK_PROVIDER
import android.location.LocationManager.PASSIVE_PROVIDER
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

internal enum class LocationAccess { NONE, APPROXIMATE, PRECISE }

internal sealed interface LocationResult {
    data class Found(val fix: RadarFix, val cached: Boolean, val access: LocationAccess) : LocationResult
}

internal enum class LocationProblem : LocationResult {
    PERMISSION_REQUIRED, PERMISSION_CHANGED, DISABLED, NO_PROVIDER, TIMEOUT
}

internal data class LocationSample(val elapsedMs: Long, val fix: RadarFix)

internal interface LocationSource {
    fun access(): LocationAccess
    fun locationEnabled(): Boolean
    fun fusedProvider(): String?
    fun enabled(provider: String): Boolean
    fun nowMs(): Long
    fun cached(provider: String): LocationSample?

    /** null 表示此来源已关闭。返回注销函数。 */
    fun listen(provider: String, receive: (LocationSample?) -> Unit): () -> Unit
}

private const val FRESH_MS = 60_000L
private const val MAX_CACHE_MS = 5 * 60_000L
private const val IMPROVEMENT_MS = 1_000L

// 单个来源不可访问或在查询期间消失，不应终止其余来源，也不能吞掉协程取消。
private inline fun <T> tryProvider(block: () -> T): T? = try {
    block()
} catch (_: SecurityException) {
    null
} catch (_: IllegalArgumentException) {
    null
}

internal fun LocationSource.problemFor(original: LocationAccess): LocationProblem? {
    val current = access()
    return when {
        current == LocationAccess.NONE -> LocationProblem.PERMISSION_REQUIRED
        current == LocationAccess.APPROXIMATE && original == LocationAccess.PRECISE ->
            LocationProblem.PERMISSION_CHANGED
        tryProvider { locationEnabled() } != true -> LocationProblem.DISABLED
        else -> null
    }
}

private fun LocationSample.valid(now: Long, maxAge: Long) =
    elapsedMs > 0 && now - elapsedMs in 0..maxAge &&
        fix.latitude in -90.0..90.0 && fix.longitude in -180.0..180.0 &&
        fix.accuracy.isFinite() && fix.accuracy > 0

private fun LocationSource.bestCache(providers: List<String>, freshOnly: Boolean): LocationSample? {
    val samples = providers.mapNotNull { tryProvider { cached(it) } }
    val now = nowMs()
    // 按步行约 1 米/秒估算旧位置增加的误差，避免几分钟以前的 GPS 压过近期网络定位。
    return samples.filter {
        if (freshOnly) it.valid(now, FRESH_MS) && it.fix.accuracy <= 150f
        else it.valid(now, MAX_CACHE_MS)
    }.minByOrNull { it.fix.accuracy + (now - it.elapsedMs) / 1_000.0 }
}

internal suspend fun LocationSource.locate(timeoutMs: Long = 12_000): LocationResult {
    val original = access()
    problemFor(original)?.let { return it }
    val providers = buildList {
        tryProvider { fusedProvider() }?.let { add(it) }
        add(NETWORK_PROVIDER)
        if (original == LocationAccess.PRECISE) add(GPS_PROVIDER)
        add(PASSIVE_PROVIDER)
    }.filter { tryProvider { enabled(it) } == true }

    fun checked(sample: LocationSample, cached: Boolean): LocationResult =
        problemFor(original) ?: LocationResult.Found(sample.fix, cached, original)

    bestCache(providers, freshOnly = true)?.let { return checked(it, cached = true) }
    problemFor(original)?.let { return it }

    val updates = Channel<Pair<String, LocationSample?>>(Channel.UNLIMITED)
    val cleanup = mutableListOf<() -> Unit>()
    val active = mutableSetOf<String>()
    var best: LocationSample? = null

    suspend fun nextUpdate() {
        val (provider, sample) = updates.receive()
        if (sample == null) {
            active.remove(provider)
        } else if (provider in active && sample.valid(nowMs(), FRESH_MS) &&
            sample.fix.accuracy < (best?.fix?.accuracy ?: Float.POSITIVE_INFINITY)
        ) {
            best = sample
        }
    }

    try {
        for (provider in providers) {
            if (provider == PASSIVE_PROVIDER) continue
            currentCoroutineContext().ensureActive()
            val stop = tryProvider {
                listen(provider) { updates.trySend(provider to it) }
            } ?: continue
            cleanup.add(stop)
            active.add(provider)
        }
        withTimeoutOrNull(timeoutMs) {
            while (active.isNotEmpty() && best == null) nextUpdate()
            // 首个可用结果最多再等一秒，慢 GPS 不会拖住网络或融合定位。
            withTimeoutOrNull(IMPROVEMENT_MS) {
                while (active.isNotEmpty() && (best?.fix?.accuracy ?: 0f) > 30f) nextUpdate()
            }
        }
    } finally {
        updates.cancel()
        cleanup.forEach { stop -> tryProvider { stop() } }
    }
    currentCoroutineContext().ensureActive()
    best?.let { return checked(it, cached = false) }
    problemFor(original)?.let { return it }

    // 实时请求期间系统缓存可能已更新，重新读取，包括只接收其他应用定位的 passive。
    val available = providers.filter { tryProvider { enabled(it) } == true }
    bestCache(available, freshOnly = false)?.let { return checked(it, cached = true) }
    return problemFor(original) ?: if (active.isEmpty()) LocationProblem.NO_PROVIDER else LocationProblem.TIMEOUT
}
