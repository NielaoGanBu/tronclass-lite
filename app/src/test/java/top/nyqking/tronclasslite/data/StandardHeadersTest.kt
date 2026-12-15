package top.nyqking.tronclasslite.data

import java.net.URL
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class StandardHeadersTest {
    private val site = "https://school.test/tron"
    private val api = URL("$site/api/my-semesters")

    @Test fun includesAjaxAndCurrentLanguageOnlyOnSchoolApi() {
        val headers = standardHeaders(site, api, true)
        assertEquals("XMLHttpRequest", headers["X-Requested-With"])
        assertEquals(Locale.getDefault().toLanguageTag(), headers["Accept-Language"])
        assertEquals("zh-Hant-TW", standardHeaders(site, api, true, "zh-Hant-TW")["Accept-Language"])
        assertEquals("zh-CN", standardHeaders(site, api, true, "")["Accept-Language"])
        for (target in listOf("$site/user/index", "$site/user?next=/api/", "$site/apiary/", "https://cdn.test/tron/api/x")) {
            assertFalse("X-Requested-With" in standardHeaders(site, URL(target), true))
        }
        assertFalse("X-Requested-With" in standardHeaders(site, api, false))
    }

    @Test fun loginIsRejectedBeforeFollowingRedirectButCdnIsNotSchoolLogout() {
        for (destination in listOf("/login?next=/api", "../auth/cas", "https://sso.test/login")) {
            assertThrows(SessionExpiredException::class.java) { checkedRedirect(api, 302, destination, true) }
        }
        val cdn = checkedRedirect(api, 307, "https://cdn.test/api/download", true)
        assertFalse("X-Requested-With" in standardHeaders(site, cdn, false))
        assertEquals("/login", checkedRedirect(cdn, 302, "/login", false).path)
    }
}
