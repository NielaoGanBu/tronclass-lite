package top.nyqking.tronclasslite.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RollcallNavigationTest {
    @Test fun notificationWaitsForUpdateDismissalAndIsConsumedOnlyOnce() {
        val navigation = RollcallNavigation()
        assertFalse(navigation.consume(0, signedIn = true, updateVisible = false))
        assertFalse(navigation.consume(1, signedIn = true, updateVisible = true))
        assertFalse(navigation.consume(2, signedIn = true, updateVisible = true))
        assertTrue(navigation.consume(2, signedIn = true, updateVisible = false))
        assertFalse(navigation.consume(2, signedIn = true, updateVisible = false))
        assertFalse(navigation.consume(1, signedIn = true, updateVisible = false))
    }

    @Test fun coldLaunchWaitsForAccountAndAnyForcedUpdate() {
        val navigation = RollcallNavigation()
        assertFalse(navigation.consume(1, signedIn = false, updateVisible = false))
        assertFalse(navigation.consume(1, signedIn = true, updateVisible = true))
        assertTrue(navigation.consume(1, signedIn = true, updateVisible = false))
        assertTrue(navigation.consume(2, signedIn = true, updateVisible = false))
    }
}
