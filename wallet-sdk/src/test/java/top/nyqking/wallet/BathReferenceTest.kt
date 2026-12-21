package top.nyqking.wallet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class BathReferenceTest {
    private val host = "zhuli.whxinna.com"
    private val prefix = "http://$host/#"
    private val number = "0000042" // synthetic, including leading zeroes

    @Test fun fixedDisplayCodePreservesExactlySevenDigits() {
        for (padding in listOf("", " ", "   ")) {
            val reference = checkNotNull(BathReference.parse(padding + prefix + number))
            assertEquals(number, reference.value)
            assertFalse(reference.mac)
        }
    }

    @Test fun rejectsOtherOriginsMixedIdentifiersFragmentsAndEncodedDigits() {
        for (input in listOf(
            "http://other.whxinna.com/#", "http://$host.example/#", "http://$host@else.invalid/#",
            "http://user@$host/#", "http://$host:80/#", "http://$host#",
            "https://$host/#", "http://$host/device/other1#", "http://$host/?id=other1#",
            "http://$host/a/#", "http://$host//#", "http://$host/#/", "http://$host/#%30",
            "https://kb.nyqking.top/s/#", "usstkb://share/#", "\n$prefix", "\t$prefix",
        )) assertNull(BathReference.parse(input + number))
        for (tail in listOf("", "000042", "00000042", "０００００４２", "000004X", "00000%34%32",
            " 0000042", "$number ", "$number\r", "$number?deviceId=other1", "$number&x=1", "$number/")) {
            assertNull(BathReference.parse(prefix + tail))
        }
    }

    @Test fun rejectsAttendanceAndAmbiguousLegacyInputWhileKeepingManualAndRoutedFormats() {
        for (text in listOf(
            """{"rollcallId":22,"id":"1234"}""", """{"deviceId":"1234","deviceId":"9999"}""",
            """{"device_id":"1234","courseId":22}""", """{"share":"other1","id":"1234"}""",
            "https://$host/j?id=1234", "https://$host/device/1234?id=9999",
            "https://$host/?id=1234#9999", "https://$host/?deviceId=1234&device_no=9999",
        )) assertNull(BathReference.parse(text))
        for (text in listOf("DEV-0042", "https://$host/#/bath?deviceId=DEV-0042",
            "https://$host/device/DEV-0042", """{"device_no":"DEV-0042"}""")) {
            assertEquals("DEV-0042", BathReference.parse(text)?.value)
        }
        assertEquals("12:34:56:AB:CD:EF", BathReference.parse("12-34-56-ab-cd-ef")?.value)
    }

    @Test fun sharedCameraOnlyRecognizesTheDisplayFormat() {
        assertEquals(number, BathReference.display(" $prefix$number")?.value)
        for (other in listOf(number, "https://$host/?deviceId=$number",
            """{"id":"$number"}""", "https://kb.nyqking.top/s/#$number",
            """{"rollcallId":1,"courseId":2}""", "/j?p=4~1234")) {
            assertNull(BathReference.display(other))
        }
        assertEquals(number, BathReference.parse("https://$host/#?deviceId=$number")?.value)
        assertNull(BathReference.parse("$prefix$number?deviceId=$number"))
    }
}
