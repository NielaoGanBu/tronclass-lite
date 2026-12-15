package top.nyqking.tronclasslite.data

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class StandardHeadersTest {
    @Test fun includesAjaxAndCurrentLanguage() {
        val headers = standardHeaders()
        assertEquals("XMLHttpRequest", headers["X-Requested-With"])
        assertEquals(Locale.getDefault().toLanguageTag(), headers["Accept-Language"])
        assertEquals("zh-Hant-TW", standardHeaders("zh-Hant-TW")["Accept-Language"])
        assertEquals("zh-CN", standardHeaders("")["Accept-Language"])
    }
}
