package top.nyqking.tronclasslite.data

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class InlineImageTest {
    @Test fun onlySchoolFailuresExpireTheSession() {
        for (code in listOf(301, 302, 307, 308, 401)) {
            assertThrows(SessionExpiredException::class.java) { checkInlineImageStatus(code, school = true) }
            assertThrows(ApiException::class.java) { checkInlineImageStatus(code, school = false) }
        }
        for (code in listOf(206, 403, 429, 500)) {
            assertThrows(ApiException::class.java) { checkInlineImageStatus(code, school = true) }
        }
        checkInlineImageStatus(200, school = true)
    }

    @Test fun loginAndHtmlCannotReachTheDecoderEvenWithImageMime() {
        val login = """<html><form action="/login"><input type="password"></form></html>""".toByteArray()
        assertThrows(SessionExpiredException::class.java) {
            decodeInlineImage(login, "text/html", true) { error("login page") }
        }
        assertThrows(ApiException::class.java) {
            decodeInlineImage(login, "image/jpeg", false) { error("CDN login page") }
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
