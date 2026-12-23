package top.nyqking.tronclasslite.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import top.nyqking.tronclasslite.data.AnswerOutcome
import top.nyqking.tronclasslite.data.QrRollcallPayload
import top.nyqking.tronclasslite.data.SessionExpiredException

class UnifiedScanTest {
    @Test fun zoomUsesLensLimitAndAccumulatesBeforeCameraAcknowledgement() {
        val values = mutableListOf<Float>()
        val zoom = ScanZoom()
        zoom.applyRatio = { values.add(it) }
        zoom.scale(2f)
        zoom.sync(1f, .5f, 3f)
        zoom.scale(Float.NaN)
        zoom.scale(0f)
        zoom.scale(1.5f)
        zoom.scale(1.5f)
        zoom.sync(1.5f, .5f, 3f)
        zoom.scale(2f)
        zoom.scale(2f)
        zoom.scale(.01f)
        assertEquals(listOf(1.5f, 2.25f, 3f, 1f), values)
        zoom.finish()
        zoom.sync(1f, 1f, 1.4f)
        zoom.toggle()
        assertEquals(1.4f, values.last(), .01f)
    }

    @Test fun onlyAButtonCanReachScanAndStudyRemembersItsLeaf() {
        val dock = DockPage.dock(true)
        assertEquals(listOf("今天", "课表", "扫码", "学习", "校园"), dock.map { it.label })
        assertEquals(DockPage.pages(true), dock.filterIsInstance<DockPage>())
        assertEquals(DockPage.pages(false), DockPage.dock(false))
        assertEquals(listOf(0f, 1f, 3f, 4f), (0..3).map { DockPage.progress(it.toFloat(), true) })
        assertEquals(2f, DockPage.progress(2f, false))
        assertEquals(3, dock.dragDestination(1, 2f))
        assertEquals(1, dock.dragDestination(3, 2f))
        for (start in listOf(0, 1, 3, 4)) for (x in -2..43) {
            assertNotSame(DockItem.Scan, dock[dock.dragDestination(start, x / 10f)])
        }
        assertNull(scanSwipe(40f, 400))
        assertEquals(DockPage.Schedule, scanSwipe(100f, 400))
        assertEquals(DockPage.Study, scanSwipe(-100f, 400))
        assertEquals(LiteTab.Courses, scanSwipe(-100f, 400)?.target(LiteTab.Courses))
    }

    @Test fun precedenceUsesTheSameAttendanceAndStrictDisplayParsers() {
        val qr = classifyScan("""{"rollcallId":17,"deviceId":"0000001","data":{"x":2}}""") as ScanCode.Attendance
        assertEquals(17L, qr.qr.rollcallId)
        assertEquals(2, qr.qr.data!!.asJsonObject["x"].asInt)
        assertTrue(classifyScan("https://lms.example/j?p=4~22!3~value") is ScanCode.Attendance)
        assertTrue(classifyScan("/j?p=4~22") is ScanCode.Attendance)
        val bath = classifyScan("  http://zhuli.whxinna.com/#0000042") as ScanCode.Bath
        assertEquals("0000042", bath.reference.value)
        for (s in listOf("https://zhuli.whxinna.com/#0000042", "http://zhuli.whxinna.com.evil/#0000042",
            "https://example.org/?id=0000042", "https://kb.nyqking.top/s/#fake", "HTTP://test.example:80/首页",
            "https://学校.example/欢迎", "https://lms.example/j?p=4~0")) assertTrue(s, classifyScan(s) is ScanCode.Web)
    }

    @Test fun noProtocolEscalationAndPlainTextIsLossless() {
        for (s in listOf(
            " \n消息：Hello  \n", "0000042", """{"id":"0000042"}""", """{"rollcallId":-1}""", "example.org",
            "intent://test/j?p=4~5", "javascript:alert(1)", "file://host/abc", "content://media/0", "ftp://user",
            "data:text/html,x", "tel:100", "alipays://app", "usstkb://share/", "//site", "https:/test",
            "https://", "https:///path", "https://@evil.example", "https://user@host.test", "http://x:99999/",
            "http://x:bad/", "http://a\\@evil.example", "https://a b", "https://a.test\nmore", "https://a/%zz",
        )) assertEquals(s, s, (classifyScan(s) as? ScanCode.Plain)?.raw)
    }

    @Test fun staleFrameCannotWinAfterPressSwipePauseCloseOrContinue() {
        val frames = ScanFrames()
        assertFalse(frames.accept(null))
        frames.resume()
        val first = frames.capture()
        frames.touch(true)
        assertNull(frames.capture())
        frames.touch(false)
        assertFalse(frames.accept(first))
        val second = frames.capture()
        frames.pause()
        frames.resume()
        assertFalse(frames.accept(second))
        val third = frames.capture()
        assertTrue(frames.accept(third))
        assertFalse(frames.accept(third))
        frames.touch(true)
        frames.touch(false)
        assertNull(frames.capture())
        frames.resume()
        assertFalse(frames.accept(third))
        assertTrue(frames.accept(frames.capture()))
    }

    @Test fun overlappingSignAndReentryShareOneAccountScopedRequest() = runTest {
        var calls = 0
        var refresh = 0
        var epoch = 1L
        val allow = CompletableDeferred<Unit>()
        val actions = ScanActions(this, { epoch }, {
            calls++
            allow.await()
            AnswerOutcome(true, "ok")
        }, { refresh++ })
        val payload = QrRollcallPayload(22, null, 1)
        val first = async { actions.sign(payload, false) }
        val second = async { actions.sign(payload.copy(courseId = 9), false) }
        testScheduler.runCurrent()
        assertEquals(1, calls)
        first.cancel()
        allow.complete(Unit)
        assertTrue(second.await().ok)
        assertTrue(actions.sign(payload, false).ok)
        assertTrue(actions.sign(payload.copy(rollcallId = 3), true).ok)
        assertEquals(1, calls)
        assertEquals(1, refresh)
        epoch++
        assertTrue(actions.sign(payload, false).ok)
        assertEquals(2, calls)
    }

    @Test fun uncertainAnswerIsNotRepeatedAndExpiryIsNotSuccess() = runTest {
        var now = 0L
        var calls = 0
        val actions = ScanActions(this, { 1L }, {
            calls++
            if (calls == 1) error("private detail")
            throw SessionExpiredException()
        }, { fail("no refresh on failure") }, { now })
        val payload = QrRollcallPayload(27, null, 14)
        val first = actions.sign(payload, false)
        assertFalse(first.ok)
        assertFalse(first.message.contains("private"))
        assertEquals(first, actions.sign(payload, false))
        assertEquals(1, calls)
        now += 6_000L
        // This request uses a supervisor, as in AppState, so expiry is handled by the caller.
        val supervisor = kotlinx.coroutines.SupervisorJob()
        try {
            val separate = ScanActions(kotlinx.coroutines.CoroutineScope(coroutineContext + supervisor),
                { 1L }, { throw SessionExpiredException() }, {})
            assertTrue(runCatching { separate.sign(payload, false) }.exceptionOrNull() is SessionExpiredException)
        } finally { supervisor.cancel() }
    }

    @Test fun browserReentryIsSuppressedAndFailureAllowsRecovery() = runTest {
        var now = 0L
        val actions = ScanActions(this, { 1 }, { error("unexpected") }, {}, { now })
        val code = classifyScan("https://example.org/hello") as ScanCode.Web
        var count = 0
        assertEquals("无法打开浏览器，请复制网址", actions.open(code) { error("unavailable") })
        actions.open(code) { count++ }
        actions.open(code) { count++ }
        assertEquals(1, count)
        now = 6000
        actions.open(code) { count++ }
        assertEquals(2, count)
    }
}
