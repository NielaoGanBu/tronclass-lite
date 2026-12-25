package top.nyqking.tronclasslite.ui

import android.content.Context
import android.os.Looper
import android.webkit.CookieManager
import androidx.test.core.app.ApplicationProvider
import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Collections
import java.util.Date
import javax.crypto.KeyGenerator
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import top.nyqking.tronclasslite.data.CachedHome
import top.nyqking.tronclasslite.data.Course
import top.nyqking.tronclasslite.data.HomeSnapshot
import top.nyqking.tronclasslite.data.Semester
import top.nyqking.tronclasslite.data.Store
import top.nyqking.tronclasslite.data.TodoItem

/** 冷启动：有缓存时不等网络直接进首页。站点指向本机未监听的端口，不访问学校。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CachedStartTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val site = "https://127.0.0.1:1"
    private val home = CachedHome("林一凡", HomeSnapshot(listOf(Semester(2, "秋", true)), 2, listOf(Course(5, "工程光学")), listOf(TodoItem(9, "实验报告"))))

    @Before fun signIn() {
        Security.addProvider(FakeKeyStore)
        val store = Store(context)
        store.clearSession(site)
        runBlocking {
            val sealed = checkNotNull(store.prepareBinding(42))
            store.activate(store.sessionEpoch.capture(), 42, sealed)
            store.saveHome(home)
        }
    }

    @After fun tidy() {
        Store(context).clearSession(Store.DEFAULT_BASE_URL)
        CookieManager.getInstance().removeAllCookies(null)
        Security.removeProvider(FakeKeyStore.name)
    }

    private fun waitFor(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!done()) {
            check(System.currentTimeMillis() < end) { "没有等到：$what" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    @Test fun offlineRestartOpensTheLastHomeAndKeepsTheLogin() {
        CookieManager.getInstance().setCookie(site, "session=test")
        val app = AppState(Store(context))
        try {
            app.start()
            waitFor("首页") { app.user != null }
            assertEquals("林一凡", app.user?.name)
            assertEquals(listOf("工程光学"), app.courses.map(Course::name))
            assertEquals(listOf("实验报告"), app.todos.map(TodoItem::title))
            waitFor("启动结束") { !app.booting }
            waitFor("断网提示") { app.notice != null }
            assertTrue(app.notice!!.contains("上次同步"))
            assertEquals(42L, app.user?.id)
            assertEquals(false, app.sessionExpired)
        } finally {
            app.dispose()
        }
        assertEquals("登录绑定还在", 42L, runBlocking { Store(context).expectedUser() })
    }

    @Test fun confirmedSignOutRemovesTheCache() {
        // 没有任何 Cookie，且不是上理站点，不能续登，直接确认为失效。
        val app = AppState(Store(context))
        try {
            app.start()
            waitFor("登录失效") { app.sessionExpired }
            assertNull(app.user)
            assertTrue(app.courses.isEmpty())
        } finally {
            app.dispose()
        }
        runBlocking {
            assertNull(Store(context).expectedUser())
            assertNull(Store(context).readHome(42))
        }
    }

    object FakeKeyStore : Provider("AndroidKeyStore", 1.0, "test") {
        val secrets = mutableMapOf<String, SecretKey>()
        private fun readResolve(): Any = FakeKeyStore

        init {
            put("KeyStore.AndroidKeyStore", Keys::class.java.name)
            put("KeyGenerator.AES", Generator::class.java.name)
        }
    }

    class Generator : KeyGeneratorSpi() {
        override fun engineInit(random: SecureRandom?) = Unit
        override fun engineInit(size: Int, random: SecureRandom?) = Unit
        override fun engineInit(spec: AlgorithmParameterSpec?, random: SecureRandom?) = Unit
        override fun engineGenerateKey(): SecretKey = KeyGenerator.getInstance("AES", "SunJCE").generateKey()
            .also { FakeKeyStore.secrets["tronclass_lite.school.v1"] = it }
    }

    class Keys : KeyStoreSpi() {
        override fun engineGetKey(alias: String, password: CharArray?): Key? = FakeKeyStore.secrets[alias]
        override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
        override fun engineLoad(param: java.security.KeyStore.LoadStoreParameter?) = Unit
        override fun engineContainsAlias(alias: String) = alias in FakeKeyStore.secrets
        override fun engineSize() = FakeKeyStore.secrets.size
        override fun engineAliases() = Collections.enumeration(FakeKeyStore.secrets.keys)
        override fun engineIsKeyEntry(alias: String) = alias in FakeKeyStore.secrets
        override fun engineIsCertificateEntry(alias: String) = false
        override fun engineGetCertificateChain(alias: String): Array<Certificate>? = null
        override fun engineGetCertificate(alias: String): Certificate? = null
        override fun engineGetCertificateAlias(cert: Certificate?): String? = null
        override fun engineGetCreationDate(alias: String): Date? = null
        override fun engineSetKeyEntry(alias: String, key: Key, password: CharArray?, chain: Array<out Certificate>?) = Unit
        override fun engineSetKeyEntry(alias: String, key: ByteArray, chain: Array<out Certificate>?) = Unit
        override fun engineSetCertificateEntry(alias: String, cert: Certificate?) = Unit
        override fun engineDeleteEntry(alias: String) { FakeKeyStore.secrets.remove(alias) }
        override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
    }
}
