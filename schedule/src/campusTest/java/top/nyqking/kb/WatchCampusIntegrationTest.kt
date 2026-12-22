package top.nyqking.kb

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Looper
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.android.controller.ServiceController

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WatchCampusIntegrationTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val main get() = shadowOf(Looper.getMainLooper())
    private val manager get() = shadowOf(app.getSystemService(NotificationManager::class.java))
    private val state get() = checkNotNull(WatchDemo.display.value)
    private var service: ServiceController<SelectionWatchService>? = null

    @Before fun setup() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        manager.setNotificationsEnabled(true)
        val launcher = ComponentName(app.packageName, "org.example.LauncherActivity")
        shadowOf(app.packageManager).apply {
            addActivityIfNotPresent(launcher)
            addIntentFilterForActivity(launcher, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
        }
        WatchDemo.clear(app)
    }

    @After fun cleanup() {
        WatchDemo.clear(app)
        service?.destroy()
    }

    private fun grant(vararg indices: Int) = WatchGrant(SampleRegistrar.identity, indices.map(SampleRegistrar.catalog::get), 60)

    private fun deliver(): SelectionWatchService {
        val token = checkNotNull(shadowOf(app).nextStartedService)
        assertEquals(SelectionWatchService::class.java.name, token.component!!.className)
        assertNull(token.extras)
        service = Robolectric.buildService(SelectionWatchService::class.java).create()
        val instance = service!!.get()
        assertEquals(Service.START_NOT_STICKY, instance.onStartCommand(token, 0, 1))
        main.idle()
        return instance
    }

    private fun awaitPhase(phase: WatchPhase) {
        val end = System.nanoTime() + 5_000_000_000L
        while (state.phase != phase && System.nanoTime() < end) {
            main.idle()
            Thread.sleep(5)
        }
        assertEquals(phase, state.phase)
    }

    @Test fun foregroundNotificationPauseResumeRejectsStaleActionsAndStops() {
        assertTrue(WatchDemo.start(app, grant(0, 1)))
        assertFalse(WatchDemo.start(app, grant(1)))
        val first = deliver()
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, first.foregroundServiceType)
        val notification = shadowOf(first).lastForegroundNotification
        assertTrue(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals(ScheduleNavigation.SELECTION, shadowOf(notification.contentIntent).savedIntent.action)
        assertEquals(listOf("暂停", "停止"), notification.actions.map { it.title })
        assertEquals(WatchOutcome.FULL, state.rows[0].outcome)
        assertEquals(WatchOutcome.WAITING, state.rows[1].outcome)
        val old = state.id
        val receiver = WatchControlReceiver()
        receiver.onReceive(app, shadowOf(notification.actions[0].actionIntent).savedIntent)
        assertEquals(WatchPhase.PAUSED, state.phase)
        service!!.destroy()
        assertTrue(WatchDemo.resume(app, old))
        val second = deliver()
        assertEquals(1, state.rows.sumOf { it.checks })
        assertTrue(state.nextAt > android.os.SystemClock.elapsedRealtime())
        receiver.onReceive(app, shadowOf(notification.actions[1].actionIntent).savedIntent)
        assertEquals(WatchPhase.RUNNING, state.phase)
        receiver.onReceive(app, shadowOf(shadowOf(second).lastForegroundNotification.actions[1].actionIntent).savedIntent)
        assertEquals(WatchPhase.STOPPED, state.phase)
        assertFalse(WatchDemo.resume(app, state.id))
    }

    @Test fun vacancyOnSecondCheckIsSelectedWithoutFurtherConfirmation() {
        assertTrue(WatchDemo.start(app, grant(0)))
        deliver()
        main.idleFor(Duration.ofSeconds(59))
        assertEquals(WatchOutcome.FULL, state.rows.single().outcome)
        main.idleFor(Duration.ofSeconds(2))
        awaitPhase(WatchPhase.DONE)
        assertEquals(WatchOutcome.ADDED, state.rows.single().outcome)
        assertEquals(2, state.rows.single().checks)
        val result = manager.allNotifications.single { it.channelId == WatchNotifications.OUTCOME }
        assertEquals(Notification.VISIBILITY_PRIVATE, result.visibility)
        assertFalse(result.extras.toString().contains("工程光学"))
        assertTrue(result.extras.getString(Notification.EXTRA_TITLE)!!.contains("模拟选课"))
    }

    @Test fun unknownResponseStopsEntireGroupAndCannotResume() {
        assertTrue(WatchDemo.start(app, grant(2, 1)))
        deliver()
        awaitPhase(WatchPhase.BLOCKED)
        assertEquals(WatchOutcome.UNCERTAIN, state.rows[0].outcome)
        assertEquals(WatchOutcome.WAITING, state.rows[1].outcome)
        assertFalse(WatchDemo.resume(app, state.id))
        assertFalse(WatchDemo.start(app, grant(2)))
        assertTrue(state.message.contains("禁止重试"))
    }

    @Test fun revokedPermissionsTimeoutLogoutAndStaleDeliveryCannotRestart() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertFalse(WatchDemo.start(app, grant(0)))
        assertNull(shadowOf(app).nextStartedService)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        manager.setNotificationsEnabled(false)
        assertFalse(WatchDemo.start(app, grant(0)))
        manager.setNotificationsEnabled(true)
        assertTrue(WatchDemo.start(app, grant(0)))
        val first = deliver()
        first.onTimeout(1, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        assertEquals(WatchPhase.BLOCKED, state.phase)
        assertTrue(shadowOf(first).isStoppedBySelf)
        WatchDemo.clear(app)
        assertTrue(WatchDemo.start(app, grant(0)))
        val stale = shadowOf(app).nextStartedService
        SelectionStore.detach(app, true)
        assertNull(WatchDemo.display.value)
        assertEquals(Service.START_NOT_STICKY, first.onStartCommand(stale, 0, 2))
        assertNull(WatchDemo.display.value)
        assertTrue(manager.allNotifications.isEmpty())
    }

    @Test fun pausedTaskCannotResumeAfterOriginalTimeLimit() {
        assertTrue(WatchDemo.start(app, grant(0)))
        deliver()
        WatchDemo.finish(app, state.id, WatchPhase.PAUSED)
        main.idleFor(Duration.ofMinutes(30))
        assertFalse(WatchDemo.resume(app, state.id))
        assertEquals(WatchPhase.PAUSED, state.phase)
        assertEquals(1, state.rows.single().checks)
    }

    @Test fun notificationRevocationDuringRunAndLateSessionChangeCancelMonitoring() {
        assertTrue(WatchDemo.start(app, grant(0)))
        deliver()
        manager.setNotificationsEnabled(false)
        main.idleFor(Duration.ofSeconds(6))
        assertEquals(WatchPhase.BLOCKED, state.phase)
        assertEquals(1, state.rows.single().checks)
        manager.setNotificationsEnabled(true)
        SelectionStore.activate(app, "9".repeat(64))
        assertNull(WatchDemo.display.value)
        assertTrue(manager.allNotifications.isEmpty())
    }

    @Test fun realScopeReadOnlyJobDelaysFirstCheckNotifiesOnceAndDetachesOnGradeChange() {
        val grant = ReadFixture.grant()
        SelectionStore.activate(app, ReadFixture.scope.profile)
        SelectionStore.save(app, ReadFixture.scope, SelectionPlan(grant.grade))
        val calls = mutableListOf<String>()
        val monitor = VacancyWatch(grant, VacancyReader { item, _ ->
            calls.add(item.target.jxbId)
            VacancyResult(SeatCount(40, 39), WatchOutcome.AVAILABLE)
        }, { ReadFixture.opening })
        assertTrue(WatchJobs.start(app, monitor))
        val service = deliver()
        val notification = shadowOf(service).lastForegroundNotification
        assertTrue(notification.extras.getString(Notification.EXTRA_TITLE)!!.contains("只读"))
        assertFalse(notification.extras.toString().contains("演示"))
        assertTrue(calls.isEmpty())
        main.idleFor(Duration.ofSeconds(61))
        assertEquals(listOf("T1"), calls)
        assertEquals(WatchOutcome.AVAILABLE, state.rows.first().outcome)
        assertTrue(manager.allNotifications.any { it.channelId == WatchNotifications.OUTCOME })
        assertEquals(ReadFixture.scope, state.owner)
        SelectionStore.save(app, ReadFixture.scope, SelectionPlan(SelectionRound.Grade.G2025))
        assertNull(WatchJobs.display.value)
        main.idleFor(Duration.ofMinutes(2))
        assertEquals(listOf("T1"), calls)
        assertTrue(manager.allNotifications.isEmpty())
    }

    @Test fun pendingAndVerifiedProductionReservationsSurviveLogoutAndRecreation() {
        val f = SelectionAutoFixture()
        val target = f.grant().task.items.single().target
        val records = WatchReservations(app, false)
        assertNull(records.problem(f.scope, target))
        records.reserve(f.scope, target)
        SelectionStore.detach(app, true)
        val restored = WatchReservations(app, false)
        assertEquals(WatchBlock.PENDING, restored.problem(f.scope, target))
        assertNull(restored.problem(SelectionScope("b".repeat(64)), target))
        restored.verified(f.scope, target)
        assertEquals(WatchBlock.DUPLICATE, WatchReservations(app, false).problem(f.scope, target))
        assertEquals(WatchBlock.DUPLICATE, restored.problem(f.scope, target.copy(jxbId = "changed")))
        assertEquals(WatchBlock.DUPLICATE, restored.problem(f.scope, target.copy(kchId = "changed")))
        val dump = app.getSharedPreferences("selection_watch_claims", 0).all.toString()
        assertFalse(listOf("fixture", "C1", "J1", "建筑", "csrftoken", "original").any { it in dump })
    }

    @Test fun automaticJobUsesDistinctNotificationsAndOnlySyntheticSession() {
        val f = SelectionAutoFixture()
        SelectionStore.activate(app, f.scope.profile)
        SelectionStore.save(app, f.scope, SelectionPlan(f.grade))
        val engine = f.watch(ledger = WatchReservations(app, false))
        assertTrue(WatchJobs.start(app, engine))
        val instance = deliver()
        assertTrue(state.automatic)
        assertTrue(shadowOf(instance).lastForegroundNotification.extras.getString(Notification.EXTRA_TITLE)!!.contains("自动加选"))
        assertFalse(WatchJobs.start(app, f.watch()))
        f.elapsed += 60_000
        main.idleFor(Duration.ofSeconds(6))
        awaitPhase(WatchPhase.DONE)
        assertEquals(listOf("C1"), f.clicked)
        assertEquals(WatchOutcome.ADDED, state.rows.single().outcome)
        assertEquals(WatchBlock.DUPLICATE, WatchReservations(app, false).problem(f.scope, state.rows.single().target))
        val result = manager.allNotifications.single { it.channelId == WatchNotifications.OUTCOME }
        assertFalse(result.extras.toString().contains("建筑与艺术"))
        assertTrue(result.extras.getString(Notification.EXTRA_TEXT)!!.contains("加选已核实 1 / 1"))
        SelectionStore.detach(app, true)
        assertNull(WatchJobs.display.value)
    }

    @Test fun reservationsSurviveRecreationAreScopedAndDoNotStoreIdentifiers() = runBlocking {
        val identity = SampleRegistrar.identity
        val target = SampleRegistrar.catalog.first()
        assertTrue(WatchReservations(app, true).claim(identity, target))
        val recreated = WatchReservations(app, true)
        assertFalse(recreated.claim(identity, target.copy(jxbId = "other")))
        assertFalse(recreated.claim(identity, target.copy(kchId = "other")))
        assertTrue(recreated.claim(identity.copy(scope = SelectionScope("2".repeat(64))), target))
        val stored = app.getSharedPreferences("selection_watch_demo_claims", 0).all
        assertTrue(stored.keys.all { it.matches(Regex("[0-9a-f]{64}")) })
        assertTrue(stored.values.all { it == true })
    }
}
