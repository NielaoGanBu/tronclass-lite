package top.nyqking.tronclasslite.data

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.net.NetworkCapabilities
import android.app.job.JobScheduler
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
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
import top.nyqking.tronclasslite.MainActivity
import top.nyqking.tronclasslite.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NoticeCampusIntegrationTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val scheduler get() = app.getSystemService(JobScheduler::class.java)!!
    private val manager get() = app.getSystemService(NotificationManager::class.java)!!
    private var now = 10000L
    private val item = AppNotice(1, "功能公告", "合成内容", "https://proj.knie.dev/", 9900, 1_000_000)
    private val events = MutableSharedFlow<Long>(extraBufferCapacity = 10)
    private var fetches = 0
    private var broken = false
    private var defer: CompletableDeferred<Unit>? = null
    private var feed = NoticeFeed(0, now, emptyList())
    private val fake = object : NoticeTransport {
        override fun changes() = events
        override suspend fun feed(): NoticeFeed {
            fetches++
            val snapshot = feed
            defer?.await()
            if (broken) throw IOException("simulated outage")
            return snapshot
        }
        override suspend fun test(code: String) = item.copy(id = -7, expiresAtMs = now + 1000)
    }
    private lateinit var service: NoticeCenter

    @Before fun start() {
        app.getSharedPreferences("public_notices", 0).edit().clear().apply()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(manager).setNotificationsEnabled(true)
        service = NoticeCenter(app, fake) { now }
    }

    @After fun clear() { service.subscribe(false) }

    @Test fun optInSchedulesOnlyTheDedicatedNetworkJobAndDenialLeavesTheInboxAvailable() = runBlocking {
        assertNull(scheduler.getPendingJob(NoticeDelivery.JOB))
        assertFalse(service.alerts(true))
        service.refresh()
        assertEquals(0, fetches)
        service.subscribe(true)
        val job = checkNotNull(scheduler.getPendingJob(NoticeDelivery.JOB))
        assertTrue(job.isPeriodic && job.isPersisted)
        assertTrue(checkNotNull(job.requiredNetwork).hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
        assertTrue(job.intervalMillis >= 900000L)
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertFalse(service.alerts(true))
        service.refresh()
        feed = NoticeFeed(1, now, listOf(item))
        service.refresh()
        assertEquals(setOf(1L), service.inbox.value.unread)
        assertTrue(manager.activeNotifications.isEmpty())
        service.subscribe(false)
        assertNull(scheduler.getPendingJob(NoticeDelivery.JOB))
        assertEquals(NoticeInbox(), NoticeCenter(app, fake) { now }.inbox.value)
    }

    @Test fun silentBaselineDeduplicationDeepLinkAndWithdrawalPreserveUnrelatedAlerts() = runBlocking {
        manager.createNotificationChannel(NotificationChannel("unrelated", "其他提醒", NotificationManager.IMPORTANCE_LOW))
        manager.notify("other", 4491, Notification.Builder(app, "unrelated")
            .setSmallIcon(R.drawable.ic_launcher_monochrome).setContentTitle("签到测试").build())
        service.subscribe(true)
        assertTrue(service.alerts(true))
        feed = NoticeFeed(1, now, listOf(item))
        service.refresh()
        assertEquals(1, manager.activeNotifications.size)
        feed = NoticeFeed(3, now, listOf(item, item.copy(id = 2), item.copy(id = 3)))
        repeat(2) { service.refresh() }
        val delivered = manager.activeNotifications.single { it.tag != "other" }.notification
        assertEquals(NoticeDelivery.CHANNEL, delivered.channelId)
        val open = shadowOf(delivered.contentIntent).savedIntent
        assertEquals(MainActivity::class.java.name, open.component?.className)
        assertEquals(NoticeDelivery.ACTION, open.action)
        assertEquals(3L, open.getLongExtra(NoticeDelivery.ID, 0L))
        assertEquals(setOf(NoticeDelivery.ID), open.extras!!.keySet())
        assertEquals(setOf(2L, 3L), service.inbox.value.unread)
        service.mark(3)
        assertEquals(1, manager.activeNotifications.size)
        service = NoticeCenter(app, fake) { now }
        service.refresh()
        assertEquals(setOf(2L), service.inbox.value.unread)
        assertEquals(1, manager.activeNotifications.size)
        feed = NoticeFeed(4, now, emptyList())
        service.refresh()
        assertTrue(service.inbox.value.items.isEmpty())
        assertTrue(service.inbox.value.unread.isEmpty())
        service.subscribe(false)
        assertEquals("other", manager.activeNotifications.single().tag)
        manager.cancel("other", 4491)
    }

    @Test fun offlineFailuresDoNotWipeCacheAndExpiredContentDoesNotResurface() = runBlocking {
        service.subscribe(true)
        service.refresh()
        feed = NoticeFeed(1, now, listOf(item))
        service.refresh()
        broken = true
        assertFalse(service.refresh())
        assertTrue(service.unavailable.value)
        assertEquals(listOf(item), service.inbox.value.items)
        now = item.expiresAtMs
        service.reconcile()
        assertTrue(service.inbox.value.items.isEmpty())
        broken = false
        service.refresh()
        assertFalse(service.unavailable.value)
        assertTrue(service.inbox.value.items.isEmpty())
    }

    @Test fun lateFetchCannotReactivateAfterUnsubscribeAndReenable() = runTest {
        service.subscribe(true)
        val block = CompletableDeferred<Unit>().also { defer = it }
        feed = NoticeFeed(1, now, listOf(item))
        val job = async { service.refresh() }
        job.start()
        kotlinx.coroutines.yield()
        assertEquals(1, fetches)
        service.subscribe(false)
        service.subscribe(true)
        block.complete(Unit)
        job.await()
        assertTrue(service.inbox.value.items.isEmpty())
        assertEquals(-1, service.inbox.value.revision)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun streamAndPollingFillGapsAndStopWhenForegroundLeaves() = runTest {
        service.subscribe(true)
        val task = launch { service.foreground() }
        runCurrent()
        assertEquals(1, fetches)
        feed = NoticeFeed(1, now, listOf(item))
        events.emit(1)
        runCurrent()
        assertEquals(2, fetches)
        events.emit(1)
        runCurrent()
        assertEquals(2, fetches)
        feed = NoticeFeed(2, now, listOf(item.copy(id = 2)))
        advanceTimeBy(66000)
        runCurrent()
        assertEquals(3, fetches)
        assertEquals(2L, service.inbox.value.revision)
        task.cancel()
        runCurrent()
        advanceTimeBy(120000)
        events.emit(4)
        assertEquals(3, fetches)
        assertEquals(0, events.subscriptionCount.value)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun sseArrivingDuringAnOlderFetchIsHandledImmediatelyAfterIt() = runTest {
        service.subscribe(true)
        val block = CompletableDeferred<Unit>().also { defer = it }
        val task = launch { service.foreground() }
        runCurrent()
        assertEquals(1, fetches)
        feed = NoticeFeed(1, now, listOf(item))
        events.emit(1)
        runCurrent()
        assertEquals(1, fetches)
        block.complete(Unit)
        runCurrent()
        assertEquals(2, fetches)
        assertEquals(setOf(1L), service.inbox.value.unread)
        task.cancel()
    }

    @Test fun testCodeNeverEntersPersistedInboxOrThePublicSequence() = runBlocking {
        val code = "b".repeat(24)
        assertNull(service.trial(code))
        service.subscribe(true)
        service.refresh()
        service.alerts(true)
        assertEquals(-7L, service.trial(code))
        assertEquals(0L, service.inbox.value.revision)
        assertFalse(app.getSharedPreferences("public_notices", 0).all.toString().contains(code))
        service.mark()
        assertEquals(-7L, service.trial(code))
        assertTrue(service.inbox.value.unread.isEmpty())
        assertTrue(manager.activeNotifications.isEmpty())
        now += 1000
        service.reconcile()
        assertTrue(service.inbox.value.items.isEmpty())
    }
}
