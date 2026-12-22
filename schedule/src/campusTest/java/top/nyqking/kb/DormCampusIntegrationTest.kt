package top.nyqking.kb

import android.content.Context
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import org.robolectric.annotation.Config

/** 真实 Android 私有存储与不同账号代次，传输层只返回合成数据。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DormCampusIntegrationTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("usst_sso", Context.MODE_PRIVATE)
    private val student = "00002468"
    private val profile = "example-classroom"
    private val verified = checkNotNull(DormElectricity.owner(profile, student))

    private class Fake(val response: () -> String) : UsstPortal.Transport {
        var calls = 0
        var cookieUpdates = 0
        override fun getCookies(url: String) = ""
        override fun setCookie(url: String, value: String) { cookieUpdates++ }
        override fun send(url: String, body: String?, cookies: String): UsstPortal.Response {
            assertEquals(UsstPortal.DORM_FEES, url)
            assertNull(body)
            calls++
            return UsstPortal.Response(200, null, response(), listOf("example"), "application/json")
        }
    }

    private fun success(owner: String = student, money: String = "31.25") =
        """{"Success":true,"Status":"200","Data":{"StudentId":"$owner","SurplusZMMoney":"$money 元","SurplusKT":0,"Name":"不保存姓名","Room":"不保存房间"}}"""

    @Before fun setup() {
        CampusSession.clearBrowserSession(app)
        ScheduleStore.save(app, ScheduleApi.demo(app), student)
        // 模拟已成功同步过教务数据的冷启动场景。必须复用已核实的账号绑定，不触发学校网络。
        prefs.edit().putBoolean("verified_school_session", true)
            .putString("classroom_profile", profile).putString("verified_dorm_owner", verified).apply()
        runBlocking {
            assertNull(CampusSession.linkClassroom(app, profile, fresh = false) { true })
        }
    }

    @After fun tearDown() {
        CampusSession.clearBrowserSession(app)
        CampusSession.forgetLocalProfile(app)
        ScheduleStore.clear(app)
    }

    private suspend fun query(fake: Fake, account: String = profile, username: String = student) =
        CampusSession.refreshDorm(app, account, username, afterWebLogin = true, transport = fake)

    @Test fun directAndRelayShareOnlyTheVerifiedOwnersSchoolSession() = runBlocking {
        val endpoint = checkNotNull(DormEndpoint.parse("relay.example.org", "9443", "8.8.8.8"))
        var cookie = ""
        val seen = mutableListOf<String>()
        val transport = object : UsstPortal.Transport {
            override fun getCookies(url: String) = cookie
            override fun setCookie(url: String, value: String) { cookie = value }
            override fun send(url: String, body: String?, cookies: String): UsstPortal.Response {
                assertEquals(UsstPortal.DORM_FEES, url)
                seen += cookies
                return UsstPortal.Response(200, null, success(), listOf("session=synthetic"), "application/json")
            }
        }
        suspend fun read(network: DormNetwork) =
            CampusSession.refreshDorm(app, profile, student, false, transport, network)
        assertTrue(read(DormNetwork.Direct) is DormResult.Updated)
        assertTrue(read(DormNetwork.Automatic(endpoint, profile)) is DormResult.Updated)
        assertTrue(read(DormNetwork.Private(endpoint, "demo")) is DormResult.Updated)
        assertEquals(DormResult.Failed(DormProblem.INVALID_NETWORK), read(DormNetwork.Automatic(endpoint, "other")))
        assertEquals(listOf("", "session=synthetic", "session=synthetic"), seen)
        assertFalse(prefs.all.values.any { it.toString().contains("session=synthetic") })
        assertFalse(Backup.exportJson(app).contains("session=synthetic"))
        CampusSession.clearBrowserSession(app)
        assertEquals(DormResult.Failed(DormProblem.VERIFY_STUDENT), read(DormNetwork.Direct))
        assertEquals(3, seen.size)
    }

    @Test fun privateRouteAndWalletAreScopedByAccountAndNeverPartOfTheBackup() {
        val first = checkNotNull(DormEndpoint.parse("relay.example.org", "9443", "8.8.8.8"))
        val changed = checkNotNull(DormEndpoint.parse("relay.example.org", "9443", "8.8.4.4"))
        assertEquals(DormNetwork.Direct, DormNetworkStore.read(app, profile, first))
        DormNetworkStore.save(app, profile, DormNetwork.Automatic(first, profile))
        assertTrue(DormNetworkStore.read(app, profile, first) is DormNetwork.Automatic)
        assertEquals(DormNetwork.Direct, DormNetworkStore.read(app, profile, changed))
        assertEquals(DormNetwork.Direct, DormNetworkStore.read(app, profile))
        assertEquals(DormNetwork.Direct, DormNetworkStore.read(app, "other", first))
        val entries = listOf(WalletEntry(WalletKind.BALANCE, 815, 7055, WalletSource.SCREENSHOT))
        ZhuliWallet.write(app, profile, entries)
        assertEquals(entries, ZhuliWallet.read(app, profile))
        assertTrue(ZhuliWallet.read(app, "other").isEmpty())
        assertTrue(ZhuliWallet.read(app, null).isEmpty())
        val backup = Backup.exportJson(app)
        assertFalse(backup.contains("relay.example.org"))
        assertFalse(backup.contains("SCREENSHOT"))
        assertFalse(backup.contains("dorm_transport"))
        CampusSession.expireOnlineSession()
        assertEquals(entries, ZhuliWallet.read(app, profile))
        CampusSession.clearBrowserSession(app)
        assertEquals(DormNetwork.Direct, DormNetworkStore.read(app, profile, first))
        assertTrue(ZhuliWallet.read(app, profile).isEmpty())
    }

    @Test fun manualRouteKeepsOnlyItsEndpointAndAliasAndRejectsCorruptConfiguration() {
        val endpoint = checkNotNull(DormEndpoint.parse("relay.example.org", "9443", "8.8.8.8"))
        DormNetworkStore.save(app, profile, DormNetwork.Private(endpoint, "synthetic-alias"))
        val config = DormNetworkStore.read(app, profile) as DormNetwork.Private
        assertEquals(endpoint.host, config.endpoint.host)
        assertEquals(endpoint.ipv4, config.endpoint.ipv4)
        assertEquals(endpoint.port, config.endpoint.port)
        assertEquals("synthetic-alias", config.alias)
        val fields = app.getSharedPreferences("dorm_transport", Context.MODE_PRIVATE)
        assertEquals(setOf("host", "address", "port", "owner", "alias"), fields.all.keys)
        fields.edit().putString("address", "127.0.0.1").apply()
        assertEquals(DormNetwork.Invalid, DormNetworkStore.read(app, profile))
        DormNetworkStore.save(app, profile, DormNetwork.Direct)
        assertTrue(fields.all.isEmpty())
    }

    @Test fun lastSnapshotIsLocalToBothOwnersNeverExportedAndRemovedOnLogout() = runBlocking {
        val answer = query(Fake { success() }) as DormResult.Updated
        assertTrue(answer.snapshot.checkedAt > 0)
        assertEquals(DormReadings("31.25", null, null, "0"), answer.snapshot.values)
        assertEquals(answer.snapshot, CampusSession.dormAccess(app, profile, student)?.last)
        assertNull(CampusSession.dormAccess(app, "another", student))
        assertNull(CampusSession.dormAccess(app, profile, "2468"))
        assertFalse(prefs.all.values.any { it.toString().contains("不保存") || it.toString().contains("StudentId") })
        val backup = Backup.exportJson(app)
        assertFalse(backup.contains("31.25"))
        assertFalse(backup.contains(verified))
        CampusSession.expireOnlineSession()
        assertEquals(answer.snapshot, CampusSession.dormAccess(app, profile, student)?.last)
        val denied = Fake { success() }
        assertEquals(DormResult.Failed(DormProblem.VERIFY_STUDENT), query(denied))
        assertEquals(0, denied.calls)
        CampusSession.clearBrowserSession(app)
        assertNull(CampusSession.dormAccess(app, profile, student))
        assertFalse(prefs.contains("last_dorm_reading"))
        assertFalse(prefs.contains("verified_dorm_owner"))
    }

    @Test fun networkFailureEmptyResponseAndWrongAccountPreserveLastVerifiedTimestamp() = runBlocking {
        val first = query(Fake { success() }) as DormResult.Updated
        assertEquals(DormResult.Failed(DormProblem.UNREACHABLE), query(Fake { throw SocketTimeoutException() }))
        assertEquals(DormResult.Failed(DormProblem.NO_READINGS), query(Fake {
            """{"Success":true,"Status":200,"Data":{"StudentId":"$student","SurplusZMMoney":null}}"""
        }))
        assertEquals(DormResult.Failed(DormProblem.ACCOUNT_MISMATCH), query(Fake { success("other", "965.13") }))
        assertEquals(first.snapshot, CampusSession.dormAccess(app, profile, student)?.last)
        assertFalse(prefs.all.values.any { it.toString().contains("965.13") })
        val updated = query(Fake { success(money = "0") }) as DormResult.Updated
        assertEquals("0", updated.snapshot.values.lightMoney)
        assertEquals(updated.snapshot, CampusSession.dormAccess(app, profile, student)?.last)
    }

    @Test fun importedStudentOrDifferentProfileCannotStartARequest() = runBlocking {
        val transport = Fake { success() }
        val noIdentity = DormResult.Failed(DormProblem.VERIFY_STUDENT)
        assertEquals(noIdentity, query(transport, username = "2468"))
        assertEquals(noIdentity, query(transport, account = "another"))
        prefs.edit().remove("verified_dorm_owner").apply()
        assertEquals(noIdentity, query(transport))
        assertEquals(0, transport.calls)
        assertNull(CampusSession.dormAccess(app, profile, student))
    }

    @Test fun signOutDuringIoDiscardsLateResponseAndCookieEvenIfSameAccountSignsBackIn() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val transport = Fake {
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            success()
        }
        val request = async(Dispatchers.Default) { query(transport) }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            CampusSession.clearBrowserSession(app)
            prefs.edit().putString("verified_dorm_owner", verified).apply()
            assertNull(CampusSession.linkClassroom(app, profile, fresh = false) { true })
        } finally {
            release.countDown()
        }
        val result = runCatching { withTimeout(5_000) { request.await() } }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertEquals(0, transport.cookieUpdates)
        assertNull(CampusSession.dormAccess(app, profile, student)?.last)
    }
}
