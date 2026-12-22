package top.nyqking.tronclasslite.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.KeyGenerator

class SchoolSessionTest {
    @Test fun pastedUsstLoginIsNotAnApiPrefix() {
        val root = Store.DEFAULT_BASE_URL
        for (raw in listOf("1906.usst.edu.cn/login", "$root/login/", "$root/login/login", "$root:443/login")) {
            val normalized = Store.normalizeUrl(raw)
            assertEquals(root, normalized)
            assertTrue(SchoolSession.sameOrigin(normalized, "$root/login?ticket=example"))
            assertFalse(SchoolSession.sameOrigin(normalized, "$root:8600/auth/realms/usst/"))
        }
        assertEquals("https://other.example/login", Store.normalizeUrl("other.example/login"))
        assertFalse(SchoolSession.validSite(Store.normalizeUrl("$root/login?ticket=example")))
    }

    @Test fun delayedCookiesAreRetriedButNotAnUnverifiedSession() = kotlinx.coroutines.test.runTest {
        var calls = 0
        val result = SchoolSession.verifyAfterReturn {
            when (++calls) {
                1 -> throw SessionExpiredException()
                2 -> throw ApiException("redirect")
                else -> UserInfo(42L, "test")
            }
        }
        assertEquals(42L, result.id)
        assertEquals(3, calls)
        calls = 0
        try {
            SchoolSession.verifyAfterReturn { calls++; throw SessionExpiredException() }
            org.junit.Assert.fail("accepted expired session")
        } catch (_: SessionExpiredException) {
            assertEquals(3, calls)
        }
    }

    private val site = "https://school.example"
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val binding = SchoolBinding { key }

    @Test
    fun sameInstallCanReopenBindingButEachSealUsesFreshIv() {
        val saved = binding.seal(site, 123)
        assertNotEquals(saved, binding.seal(site, 123))
        val restarted = SchoolBinding { create -> check(!create); key }
        assertEquals(123L, restarted.recover(site, saved, null, false)?.uid)
    }

    @Test
    fun legacyAccountBecomesAnEncryptedCandidateNotAnAuthenticatedUser() {
        val pending = binding.recover(site, null, 123, true)!!
        assertEquals(123L, binding.read(site, pending.ciphertext))
        assertNull(binding.recover(site, null, 0, true))
        assertNull(binding.recover(site, null, 123, false))
        assertNull(binding.recover("http://school.example", null, 123, true))
        assertNull(binding.recover(site, null, null, false))
    }

    @Test
    fun changedSiteMissingKeyAndDamageDoNotFallBackToPlaintext() {
        val saved = binding.seal(site, 123)
        assertNull(binding.recover("$site/other", saved, 456, true))
        assertNull(binding.recover("https://another.example", saved, 456, true))
        assertNull(binding.recover(site, saved.dropLast(1), 456, true))
        val corrupted = (if (saved.first() == 'A') "B" else "A") + saved.drop(1)
        assertNull(binding.recover(site, corrupted, 456, true))
        val lost = SchoolBinding { error("no key") }
        assertNull(lost.recover(site, saved, 456, true))
        assertNull(lost.recover(site, null, 456, true))
        val otherInstall = SchoolBinding { KeyGenerator.getInstance("AES").generateKey() }
        assertNull(otherInstall.recover(site, saved, null, false))
    }

    @Test
    fun cookieScopeIsExactHttpsOriginIncludingEffectivePort() {
        assertTrue(SchoolSession.validSite(site))
        assertTrue(SchoolSession.validSite("$site:9443/school"))
        assertTrue(SchoolSession.sameOrigin(site, "https://SCHOOL.EXAMPLE:443/api?q=1"))
        assertTrue(SchoolSession.sameOrigin("$site:9443", "$site:9443/api"))
        for (other in listOf(
            "http://school.example", "$site:8080", "$site.evil.example", "$site@other.example",
            "https://other.example@school.example", "https://cdn.school.example", "//school.example",
            "https://school.example\\@other.example", "data:text/plain,school.example",
        )) assertFalse(other, SchoolSession.sameOrigin(site, other))
        for (bad in listOf("$site?a=b", "$site#other", "$site/..", "https://a@school.example", "$site:65536")) {
            assertFalse(bad, SchoolSession.validSite(bad))
        }
    }

    @Test
    fun onlyConfirmedLoginResponsesExpireTheBinding() {
        assertTrue(SchoolSession.expired(401, null))
        assertTrue(SchoolSession.expired(302, "/login?next=%2Fhome"))
        assertTrue(SchoolSession.expired(303, "https://sso.example/cas/login"))
        for (code in listOf(200, 403, 429, 500, 502, 503)) assertFalse(SchoolSession.expired(code, "/login"))
        assertFalse(SchoolSession.expired(302, "/maintenance?next=/login"))
        assertFalse(SchoolSession.expired(302, null))
        SchoolSession.checkLoginPage("<html>maintenance</html>")
        assertThrows(SessionExpiredException::class.java) {
            SchoolSession.checkLoginPage("<form action='/login'><input type='password'></form>")
        }
    }

    @Test fun realNameUsesVerifiedIdentityAndRejectsStudentNumbersAndStaleNames() {
        val marker = "<div data-id='123' id='userId'>"
        fun parse(extra: String) = SchoolSession.profile(marker + extra, 123)
        val student = parse("<input value='2026000123' id='userName'><span class='top user-name'>林一凡</span>")
        assertEquals("林一凡同学", SchoolSession.salutation(student, 123, null))
        assertEquals("同学", SchoolSession.salutation(student, 124, "林一凡"))
        assertEquals("同学", SchoolSession.salutation(null, 0, "林一凡"))
        assertEquals("陈小雨同学", SchoolSession.salutation(student, 123, "陈小雨"))
        assertEquals("李小明", parse("<input id='userName' value='Student'><input value='李小明同学' id='realName'>").name)
        assertEquals("王小华", parse("<span class='user-name'>王小华（2026000123）</span>").name)
        assertEquals("同学", parse("<script><input id='userName' value='他人姓名'></script>").name)
        for (value in listOf("user", "学生", "202500003", "A123456", "name@example.org", "null", "同学")) {
            assertEquals("同学", parse("<input id='userName' value='$value'>").name)
        }
        assertThrows(ApiException::class.java) { parse("<div id='userId' data-id='456'>") }
    }

    @Test
    fun profileMustIndependentlyConfirmTheExpectedAccount() {
        val profile = "<div id='userId' data-id='123'></div><input id='userName' value='Test'>"
        assertEquals(UserInfo(123, "Test"), SchoolSession.profile(profile, 123))
        assertEquals(UserInfo(123, "同学"), SchoolSession.profile("<div data-id='123' id='userId'>", null))
        assertThrows(SessionExpiredException::class.java) { SchoolSession.profile(profile, 456) }
        for (bad in listOf("<html>maintenance</html>", "<div id='userId' data-id='0'>", "userId=12345")) {
            assertThrows(ApiException::class.java) { SchoolSession.profile(bad, 123) }
        }
    }

    @Test
    fun lateUnauthorizedResponseAfterSiteOrAccountChangeIsCancellation() = runBlocking {
        val session = SessionEpoch()
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val old = async {
            runCatching {
                session.io {
                    started.complete(Unit)
                    finish.await()
                    throw SessionExpiredException()
                }
            }.exceptionOrNull()
        }
        started.await()
        session.advance()
        finish.complete(Unit)
        assertTrue(old.await() is CancellationException)
    }
}
