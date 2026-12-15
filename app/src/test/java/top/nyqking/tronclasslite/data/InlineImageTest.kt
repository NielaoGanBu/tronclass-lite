package top.nyqking.tronclasslite.data

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import javax.imageio.ImageIO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class InlineImageTest {
    private val site = "https://school.test"
    private val loginPage = """<html><form action="/login"><input type="password"></form></html>""".toByteArray()

    // Exercise the same hop loop as the Android client with two in-memory HTTP responses.
    private fun redirectedImage(
        bytes: ByteArray,
        type: String,
        location: String? = "/media/photo.png",
        code: Int = 302,
    ): BufferedImage {
        val first = URL("$site/api/image")
        val conn = openFollowingRedirects(site, first, follow = true) { target, school ->
            check(school)
            val redirect = target.path == first.path
            if (!redirect) assertEquals("/media/photo.png", target.path)
            object : HttpURLConnection(target) {
                override fun getResponseCode() = if (redirect) code else 200
                override fun getHeaderField(name: String) = if (redirect && name == "Location") location else null
                override fun getContentType() = type
                override fun getInputStream() = bytes.inputStream()
                override fun usingProxy() = false
                override fun connect() = Unit
                override fun disconnect() = Unit
            }
        }
        try {
            val school = SchoolSession.sameOrigin(site, conn.url.toExternalForm())
            checkInlineImageStatus(conn.responseCode, school, conn.getHeaderField("Location"))
            return decodeInlineImage(conn.inputStream.use { it.readBytes() }, conn.contentType, school) {
                ImageIO.read(it.inputStream())
            }
        } finally {
            conn.disconnect()
        }
    }

    @Test fun ordinarySchoolRedirectsReachTheImageDecoder() {
        val png = ByteArrayOutputStream()
        ImageIO.write(BufferedImage(3, 4, BufferedImage.TYPE_INT_RGB), "png", png)
        for (code in listOf(301, 302, 303, 307, 308)) {
            assertEquals(4, redirectedImage(png.toByteArray(), "image/png", code = code).height)
        }
    }

    @Test fun maintenanceAfterRedirectFailsWithoutExpiringTheSession() {
        assertThrows(ApiException::class.java) {
            redirectedImage("<html>maintenance</html>".toByteArray(), "text/html")
        }
    }

    @Test fun loginAfterOrdinaryRedirectAndExplicitLoginRedirectBothExpire() {
        assertThrows(SessionExpiredException::class.java) { redirectedImage(loginPage, "text/html") }
        assertThrows(SessionExpiredException::class.java) { redirectedImage(byteArrayOf(), "image/png", "/auth/cas") }
    }

    @Test fun missingLocationAndOrdinaryErrorsDoNotExpireTheSession() {
        for (location in listOf(null, "", "  ")) {
            assertThrows(ApiException::class.java) { redirectedImage(byteArrayOf(), "image/png", location) }
        }
        for (code in listOf(206, 301, 302, 303, 304, 307, 308, 403, 429, 500)) {
            assertThrows(ApiException::class.java) { checkInlineImageStatus(code, school = true) }
        }
        assertThrows(SessionExpiredException::class.java) { checkInlineImageStatus(401, school = true) }
        assertThrows(ApiException::class.java) { checkInlineImageStatus(401, school = false) }
        checkInlineImageStatus(200, school = true)
    }

    @Test fun loginAndHtmlCannotReachTheDecoderEvenWithImageMime() {
        assertThrows(SessionExpiredException::class.java) {
            decodeInlineImage(loginPage, "text/html", true) { error("login page") }
        }
        assertThrows(ApiException::class.java) {
            decodeInlineImage(loginPage, "image/jpeg", false) { error("CDN login page") }
        }
        assertThrows(ApiException::class.java) {
            decodeInlineImage("<!DOCTYPE html><body>502".toByteArray(), "image/png", true) { error("gateway page") }
        }
        assertThrows(ApiException::class.java) {
            decodeInlineImage("maintenance".toByteArray(), "text/html; charset=UTF-8", true) { error("html") }
        }
    }

    @Test fun imageBytesMustDecodeRatherThanOnlyClaimAnImageType() {
        fun decode(bytes: ByteArray) = decodeInlineImage(bytes, "image/png", false) { ImageIO.read(it.inputStream()) }
        assertThrows(ApiException::class.java) { decode("fake png".toByteArray()) }
        assertThrows(ApiException::class.java) { decode(byteArrayOf()) }
        val png = ByteArrayOutputStream()
        ImageIO.write(BufferedImage(3, 4, BufferedImage.TYPE_INT_RGB), "png", png)
        assertEquals(4, decode(png.toByteArray()).height)
    }
}
