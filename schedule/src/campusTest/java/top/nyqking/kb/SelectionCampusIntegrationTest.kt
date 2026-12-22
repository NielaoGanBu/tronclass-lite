package top.nyqking.kb

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import java.time.Instant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SelectionCampusIntegrationTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java))
    private val manager get() = shadowOf(app.getSystemService(NotificationManager::class.java))
    private val scope = SelectionScope("a".repeat(64))
    private val other = SelectionScope("b".repeat(64))
    private val plan = SelectionPlan(
        grade = SelectionRound.Grade.G2025,
        candidates = listOf(Candidate(TeachingClass("合成测试班"), favorite = true, planned = true)),
    )
    private val opening = Instant.parse("2026-12-22T04:30:00Z")
    private val before = opening.minusSeconds(2000)

    @Before fun setUp() {
        SelectionStore.detach(app, clear = true)
        SelectionStore.activate(app, scope.profile)
        assertTrue(SelectionStore.save(app, scope, plan))
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        manager.setNotificationsEnabled(true)
        val launcher = ComponentName(app.packageName, "org.example.LauncherActivity")
        shadowOf(app.packageManager).apply {
            addActivityIfNotPresent(launcher)
            addIntentFilterForActivity(launcher, IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            })
        }
    }

    @After fun cleanup() { SelectionStore.detach(app, clear = true) }

    @Test fun accountAndTermAreIndependentAndStaleCallbacksCannotWrite() {
        val next = scope.copy(term = "2027-2028-1")
        assertEquals(SelectionPlan(), SelectionStore.read(app, next))
        assertTrue(SelectionStore.save(app, next, SelectionPlan(SelectionRound.Grade.G2023)))
        assertEquals(plan, SelectionStore.read(app, scope))
        assertTrue(SelectionStore.enable(app, scope, opening, before))
        SelectionStore.activate(app, other.profile)
        assertNull(SelectionStore.read(app, scope))
        assertEquals(SelectionPlan(), SelectionStore.read(app, other))
        assertFalse(SelectionStore.save(app, scope, SelectionPlan()))
        assertFalse(SelectionStore.enable(app, scope, opening, before))
        assertTrue(alarms.scheduledAlarms.isEmpty())
        SelectionStore.activate(app, scope.profile)
        assertEquals(plan, SelectionStore.read(app, scope))
        assertNull(SelectionStore.reminder(app, scope))
        CampusSession.clearBrowserSession(app)
        SelectionStore.activate(app, scope.profile)
        assertEquals(SelectionPlan(), SelectionStore.read(app, scope))
        assertEquals(SelectionPlan(), SelectionStore.read(app, next))
    }

    @Test fun noOptInNoNotificationAndNoPermissionNoAlarm() {
        assertTrue(alarms.scheduledAlarms.isEmpty())
        assertFalse(SelectionStore.enable(app, scope, opening.plusSeconds(10), before))
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertFalse(SelectionStore.enable(app, scope, opening, before))
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        manager.setNotificationsEnabled(false)
        assertFalse(SelectionStore.enable(app, scope, opening, before))
        assertTrue(alarms.scheduledAlarms.isEmpty())
        assertNull(SelectionStore.reminder(app, scope))
    }

    @Test fun onePendingIntentAcrossRebootAndOnePrivateNotificationAtOpening() {
        repeat(2) { assertTrue(SelectionStore.enable(app, scope, opening, before)) }
        SelectionStore.reconcile(app, before.plusSeconds(100))
        assertEquals(opening.toEpochMilli(), alarms.scheduledAlarms.single().triggerAtMs)
        SelectionStore.reconcile(app, opening, firedAt = 1234)
        assertTrue(manager.allNotifications.isEmpty())
        assertEquals(opening, SelectionStore.reminder(app, scope))
        repeat(2) { SelectionStore.reconcile(app, opening, opening.toEpochMilli()) }
        val notification = manager.allNotifications.single()
        assertEquals(SelectionAlarms.CHANNEL, notification.channelId)
        assertEquals(ScheduleNavigation.SELECTION, shadowOf(notification.contentIntent).savedIntent.action)
        assertFalse(notification.extras.toString().contains("合成测试班"))
        assertNull(SelectionStore.reminder(app, scope))
        assertTrue(alarms.scheduledAlarms.isEmpty())
        CampusSession.forgetLocalProfile(app)
        assertTrue(manager.allNotifications.isEmpty())
    }

    @Test fun gradeChangePermissionRevocationLateBroadcastAndLogoutCancel() {
        fun arm() {
            SelectionStore.save(app, scope, plan)
            assertTrue(SelectionStore.enable(app, scope, opening, before))
        }
        arm()
        SelectionStore.save(app, scope, plan.copy(grade = SelectionRound.Grade.G2024))
        assertTrue(alarms.scheduledAlarms.isEmpty())
        arm()
        SelectionStore.disable(app, scope)
        assertNull(SelectionStore.reminder(app, scope))
        arm()
        SelectionStore.reconcile(app, opening.plusSeconds(901))
        assertTrue(manager.allNotifications.isEmpty())
        arm()
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        SelectionStore.reconcile(app, opening)
        assertTrue(manager.allNotifications.isEmpty())
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        arm()
        CampusSession.expireOnlineSession(app)
        assertTrue(alarms.scheduledAlarms.isEmpty())
        assertNull(SelectionStore.read(app, scope))
        SelectionStore.activate(app, scope.profile)
        assertEquals(plan, SelectionStore.read(app, scope))
        arm()
        CampusSession.forgetLocalProfile(app)
        assertTrue(alarms.scheduledAlarms.isEmpty())
        assertFalse(SelectionStore.enable(app, scope, opening, before))
        SelectionStore.activate(app, scope.profile)
        assertEquals(SelectionPlan(), SelectionStore.read(app, scope))
    }
}
