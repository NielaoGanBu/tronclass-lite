package top.nyqking.tronclasslite.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RollcallAlertsTest {
    private fun live(id: Long) = RollcallItem(id = id, status = "in_progress", studentStatus = "absent")

    @Test fun firstRoundIsSilentAndPartialResultsNeverRepeatAcrossPollers() {
        val alerts = RollcallAlerts()
        assertTrue(alerts.observe(listOf(live(1)), baselineOnly = true).isEmpty())
        assertEquals(listOf(live(2)), alerts.observe(listOf(live(1), live(2), live(2))))
        alerts.observe(emptyList())
        assertTrue(alerts.observe(listOf(live(2), live(1))).isEmpty())
        assertEquals(listOf(live(1)), RollcallAlerts().observe(listOf(live(1))))
    }

    @Test fun neverNotifyAnsweredExcusedFinishedOrInvalidRecords() {
        val alerts = RollcallAlerts()
        val excluded = listOf("on_call", "on_call_fine", "attended", "late", "on_leave")
            .mapIndexed { i, status -> live(i + 1L).copy(studentStatus = status) }
        assertTrue(alerts.observe(excluded + live(0) + live(7).copy(status = "finished")).isEmpty())
        assertEquals(listOf(live(7)), alerts.observe(listOf(live(7))))
    }
}
