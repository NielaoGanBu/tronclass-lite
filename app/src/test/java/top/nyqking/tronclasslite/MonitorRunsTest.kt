package top.nyqking.tronclasslite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class MonitorRunsTest {
    private val runs = MonitorRuns<Any>()
    private val watch = Any()
    private val events = mutableListOf<String>()

    private fun deliver(id: Long, valid: Boolean = true) = runs.delivered(
        id, { events += "promote $id" }, { valid }, { events += "stop $id" },
    )

    @Test fun cancelledBeforeDeliveryStillPromotesBeforeStopping() {
        val id = runs.begin(watch)
        assertEquals(MonitorRuns.Phase.STARTING, runs.active.value?.phase)
        runs.stop(id)
        assertNull(runs.active.value)
        assertNull(deliver(id))
        assertEquals(listOf("promote 1", "stop 1"), events)
    }

    @Test fun expiredAtDeliveryAndLostProcessStateBothPromoteThenExit() {
        assertNull(deliver(runs.begin(watch), valid = false))
        assertNull(runs.active.value)
        assertNull(deliver(91))
        assertEquals(listOf("promote 1", "stop 1", "promote 91", "stop 91"), events)
    }

    @Test fun rapidRestartIgnoresOldDeliveryDestroyTimeoutAndStopAction() {
        val first = runs.begin(watch)
        runs.stop(first)
        val second = runs.begin(watch)
        assertNull(deliver(first))
        assertSame(watch, deliver(second))
        runs.destroyed(first)
        runs.stop(first)
        assertEquals(second, runs.active.value?.generation)
        assertEquals(MonitorRuns.Phase.RUNNING, runs.active.value?.phase)
        runs.stop(second)
        val third = runs.begin(watch)
        runs.destroyed(second)
        assertSame(watch, deliver(third))
        runs.stop(second)
        assertEquals(third, runs.active.value?.generation)
        assertEquals(listOf("promote 1", "stop 1", "promote 2", "stop 2", "promote 3"), events)
    }
}
