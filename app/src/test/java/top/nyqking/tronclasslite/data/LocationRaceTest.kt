package top.nyqking.tronclasslite.data

import android.location.LocationManager.FUSED_PROVIDER
import android.location.LocationManager.GPS_PROVIDER
import android.location.LocationManager.NETWORK_PROVIDER
import android.location.LocationManager.PASSIVE_PROVIDER
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LocationRaceTest {
    private val live = listOf(FUSED_PROVIDER, NETWORK_PROVIDER, GPS_PROVIDER)

    private class FakeSource(val scope: TestScope) : LocationSource {
        var permission = LocationAccess.PRECISE
        var serviceOn = true
        var fusedAvailable = true
        val disabled = mutableSetOf<String>()
        val cache = mutableMapOf<String, LocationSample>()
        val reads = mutableListOf<String>()
        val failures = mutableMapOf<String, RuntimeException>()
        val listeners = mutableMapOf<String, (LocationSample?) -> Unit>()
        val removed = mutableListOf<String>()
        var onRead: (String) -> Unit = {}

        override fun access() = permission
        override fun locationEnabled() = serviceOn
        override fun fusedProvider() = FUSED_PROVIDER.takeIf { fusedAvailable }
        override fun enabled(provider: String) = provider !in disabled
        override fun nowMs() = 1_000_000L + scope.currentTime

        fun sample(accuracy: Float, ageMs: Long = 0) =
            LocationSample(nowMs() - ageMs, RadarFix(31.0, 121.0, accuracy))

        override fun cached(provider: String): LocationSample? {
            reads += provider
            onRead(provider)
            return cache[provider]
        }

        override fun listen(provider: String, receive: (LocationSample?) -> Unit): () -> Unit {
            failures[provider]?.let { throw it }
            listeners[provider] = receive
            return {
                removed += provider
                listeners.remove(provider)
            }
        }

        fun emit(provider: String, sample: LocationSample?) = listeners.getValue(provider)(sample)
    }

    @Test
    fun coarseNeverQueriesGpsAndAcceptsApproximateFusedFix() = runTest {
        val source = FakeSource(this)
        source.permission = LocationAccess.APPROXIMATE
        val pending = async { source.locate() }
        runCurrent()
        assertEquals(listOf(FUSED_PROVIDER, NETWORK_PROVIDER), source.listeners.keys.toList())
        assertFalse(GPS_PROVIDER in source.reads)
        val sample = source.sample(1_800f)
        source.emit(FUSED_PROVIDER, sample)
        assertEquals(LocationResult.Found(sample.fix, false, LocationAccess.APPROXIMATE), pending.await())
        assertEquals(1_000L, currentTime)
        assertTrue(source.listeners.isEmpty())
    }

    @Test
    fun missingFusedAndDisabledGpsLeaveNetworkOnOlderDevices() = runTest {
        val source = FakeSource(this)
        source.fusedAvailable = false
        source.disabled += GPS_PROVIDER
        val pending = async { source.locate() }
        runCurrent()
        assertEquals(listOf(NETWORK_PROVIDER), source.listeners.keys.toList())
        assertEquals(listOf(NETWORK_PROVIDER, PASSIVE_PROVIDER), source.reads)
        source.emit(NETWORK_PROVIDER, source.sample(20f))
        assertTrue(pending.await() is LocationResult.Found)
        assertEquals(0L, currentTime)
    }

    @Test
    fun registrationErrorsAreIsolatedAndDoNotCancelNetwork() = runTest {
        val source = FakeSource(this)
        source.failures[FUSED_PROVIDER] = IllegalArgumentException()
        source.failures[GPS_PROVIDER] = SecurityException()
        val pending = async { source.locate() }
        runCurrent()
        source.emit(NETWORK_PROVIDER, source.sample(25f))
        assertTrue(pending.await() is LocationResult.Found)
        assertEquals(listOf(NETWORK_PROVIDER), source.removed)
    }

    @Test
    fun silentGpsDoesNotBlockIndoorNetworkAndEveryListenerIsRemoved() = runTest {
        val source = FakeSource(this)
        val pending = async { source.locate() }
        runCurrent()
        assertEquals(live, source.listeners.keys.toList())
        advanceTimeBy(200)
        val network = source.sample(90f)
        source.emit(NETWORK_PROVIDER, network)
        assertEquals(LocationResult.Found(network.fix, false, LocationAccess.PRECISE), pending.await())
        assertEquals(1_200L, currentTime)
        assertEquals(live, source.removed)
    }

    @Test
    fun betterFixWinsWithoutResettingTheGracePeriod() = runTest {
        val source = FakeSource(this)
        val pending = async { source.locate() }
        runCurrent()
        source.emit(NETWORK_PROVIDER, source.sample(140f))
        advanceTimeBy(800)
        val fused = source.sample(40f)
        source.emit(FUSED_PROVIDER, fused)
        source.emit(GPS_PROVIDER, source.sample(80f))
        assertEquals(fused.fix, (pending.await() as LocationResult.Found).fix)
        assertEquals(1_000L, currentTime)
    }

    @Test
    fun freshAccurateCacheReturnsImmediatelyDespiteAnotherCacheReadFailing() = runTest {
        val source = FakeSource(this)
        source.onRead = { if (it == GPS_PROVIDER) throw SecurityException() }
        source.cache[NETWORK_PROVIDER] = source.sample(100f)
        val fused = source.sample(12f, 60_000)
        source.cache[FUSED_PROVIDER] = fused
        assertEquals(LocationResult.Found(fused.fix, true, LocationAccess.PRECISE), source.locate())
        assertEquals(0L, currentTime)
        assertTrue(source.removed.isEmpty())
    }

    @Test
    fun timeoutRereadsPassiveAndBalancesAgeAgainstPrecision() = runTest {
        val source = FakeSource(this)
        source.cache[GPS_PROVIDER] = source.sample(4f, 240_000)
        source.cache[NETWORK_PROVIDER] = source.sample(250f)
        val pending = async { source.locate(timeoutMs = 4_000) }
        runCurrent()
        val passive = source.sample(35f, 80_000)
        source.cache[PASSIVE_PROVIDER] = passive
        assertEquals(LocationResult.Found(passive.fix, true, LocationAccess.PRECISE), pending.await())
        assertEquals(4_000L, currentTime)
        assertEquals(live, source.removed)
        assertEquals(2, source.reads.count { it == PASSIVE_PROVIDER })
    }

    @Test
    fun staleFutureOrInvalidFixesAreNotUsable() = runTest {
        val source = FakeSource(this)
        source.cache[PASSIVE_PROVIDER] = source.sample(1f, 301_000)
        source.cache[GPS_PROVIDER] = source.sample(1f, -60_000)
        source.cache[NETWORK_PROVIDER] = source.sample(Float.NaN)
        val pending = async { source.locate(timeoutMs = 2_000) }
        runCurrent()
        source.emit(GPS_PROVIDER, source.sample(10f, 400_000))
        source.emit(FUSED_PROVIDER, source.sample(0f))
        source.emit(NETWORK_PROVIDER, LocationSample(source.nowMs(), RadarFix(91.0, 0.0, 20f)))
        assertEquals(LocationProblem.TIMEOUT, pending.await())
        assertEquals(2_000L, currentTime)
    }

    @Test
    fun noPermissionOrDisabledServiceSkipsEvenFreshCache() = runTest {
        val source = FakeSource(this)
        source.cache[PASSIVE_PROVIDER] = source.sample(20f)
        source.serviceOn = false
        assertEquals(LocationProblem.DISABLED, source.locate())
        source.permission = LocationAccess.NONE
        assertEquals(LocationProblem.PERMISSION_REQUIRED, source.locate())
        assertTrue(source.reads.isEmpty())
    }

    @Test
    fun revocationWhileAwaitingProvidersSkipsFallbackCache() = runTest {
        val source = FakeSource(this)
        source.cache[GPS_PROVIDER] = source.sample(10f, 90_000)
        val pending = async { source.locate() }
        runCurrent()
        source.permission = LocationAccess.NONE
        assertEquals(LocationProblem.PERMISSION_REQUIRED, pending.await())
        assertEquals(1, source.reads.count { it == GPS_PROVIDER })
        assertEquals(live, source.removed)
    }

    @Test
    fun switchTurnedOffDuringCacheReadInvalidatesResult() = runTest {
        val source = FakeSource(this)
        source.cache[PASSIVE_PROVIDER] = source.sample(30f)
        source.onRead = { if (it == PASSIVE_PROVIDER) source.serviceOn = false }
        assertEquals(LocationProblem.DISABLED, source.locate())
    }

    @Test
    fun downgradeToCoarseRejectsAlreadyCollectedPreciseLocation() = runTest {
        val source = FakeSource(this)
        val pending = async { source.locate() }
        runCurrent()
        source.emit(GPS_PROVIDER, source.sample(4f))
        source.permission = LocationAccess.APPROXIMATE
        assertEquals(LocationProblem.PERMISSION_CHANGED, pending.await())
        assertEquals(live, source.removed)
    }

    @Test
    fun allProvidersUnavailableDoesNotWaitForTimeout() = runTest {
        val source = FakeSource(this)
        source.disabled.addAll(live)
        assertEquals(LocationProblem.NO_PROVIDER, source.locate())
        assertEquals(0L, currentTime)
    }

    @Test
    fun disabledCallbacksEndRaceAndReportSystemSwitch() = runTest {
        val source = FakeSource(this)
        val pending = async { source.locate() }
        runCurrent()
        source.serviceOn = false
        live.forEach { source.emit(it, null) }
        assertEquals(LocationProblem.DISABLED, pending.await())
        assertEquals(0L, currentTime)
        assertEquals(live, source.removed)
    }

    @Test
    fun fixJustBeforeDeadlineIsKeptWithoutExtendingTimeout() = runTest {
        val source = FakeSource(this)
        val pending = async { source.locate(timeoutMs = 2_000) }
        advanceTimeBy(1_950)
        val network = source.sample(80f)
        source.emit(NETWORK_PROVIDER, network)
        assertEquals(LocationResult.Found(network.fix, false, LocationAccess.PRECISE), pending.await())
        assertEquals(2_000L, currentTime)
        assertEquals(live, source.removed)
    }

    @Test
    fun noRegistrationsCanStillUseRecentPassiveCacheWithoutWaiting() = runTest {
        val source = FakeSource(this)
        live.forEach { source.failures[it] = SecurityException() }
        val passive = source.sample(40f, 90_000)
        source.cache[PASSIVE_PROVIDER] = passive
        assertEquals(LocationResult.Found(passive.fix, true, LocationAccess.PRECISE), source.locate())
        assertTrue(source.removed.isEmpty())
        assertEquals(0L, currentTime)
    }

    @Test
    fun cancellationDuringGracePeriodRemovesAllListenersAndIgnoresLateCallbacks() = runTest {
        val source = FakeSource(this)
        val pending = async { source.locate() }
        runCurrent()
        val late = source.listeners.getValue(GPS_PROVIDER)
        source.emit(NETWORK_PROVIDER, source.sample(80f))
        runCurrent()
        pending.cancelAndJoin()
        late(source.sample(10f))
        assertTrue(pending.isCancelled)
        assertTrue(source.listeners.isEmpty())
        assertEquals(live, source.removed)
        assertEquals(0L, currentTime)
    }
}
