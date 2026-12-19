package top.nyqking.tronclasslite.ui

import android.app.Application
import android.app.job.JobScheduler
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.view.View
import android.widget.TextView
import androidx.core.content.FileProvider
import androidx.core.view.drawToBitmap
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import top.nyqking.kb.*
import top.nyqking.kb.R as KbR
import top.nyqking.tronclasslite.MainActivity
import top.nyqking.tronclasslite.data.Store

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w400dp-h860dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CampusIntegrationTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @After fun clearFixture() = ScheduleStore.clear(app)

    @Test fun launcherPermissionsAndIsolatedShareIntents() {
        val pm = app.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(app.packageName)
        val activities = pm.queryIntentActivities(main, 0).map { it.activityInfo.name }
        assertEquals(listOf(MainActivity::class.java.name), activities)
        assertEquals("上理助手", pm.getApplicationLabel(app.applicationInfo))
        assertFalse(pm.getActivityInfo(ComponentName(app, MustAlarmActivity::class.java), 0).exported)
        val resolver = pm.resolveContentProvider(app.packageName + ".schedule.exports", 0)!!
        assertEquals(ScheduleExportProvider::class.java.name, resolver.name)
        assertFalse(resolver.exported)
        assertTrue(resolver.grantUriPermissions)
        assertNotNull(pm.resolveContentProvider(app.packageName + ".fileprovider", 0))
        assertNull(pm.resolveContentProvider(app.packageName + ".updates", 0))
        val link = ShareCodec.link(JSONObject().put("v", 1).put("t", "o"))
        val incoming = Intent(Intent.ACTION_VIEW, Uri.parse(link))
            .setPackage(app.packageName).putExtra("open_week", true)
        val entry = pm.queryIntentActivities(incoming, PackageManager.MATCH_DEFAULT_ONLY).single()
        assertEquals(MainActivity::class.java.name, entry.activityInfo.name)
        assertEquals(ShareCodec.encode(JSONObject().put("v", 1).put("t", "o")), ShareCodec.payloadOf(incoming.data))
        val week = ScheduleNavigation.intent(app, week = true)
        val today = ScheduleNavigation.intent(app)
        assertEquals(MainActivity::class.java.name, week.component?.className)
        assertEquals(MainActivity::class.java.name, today.component?.className)
        assertEquals(ScheduleNavigation.WEEK, week.action)
        assertEquals(ScheduleNavigation.TODAY, today.action)
        assertFalse(week.hasExtra("open_week"))
        assertTrue(week.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP != 0)
    }

    @Test fun exportUrisDoNotOverwriteOrExposeClassroomFiles() {
        // FileProvider 的根目录检查用 Android 的 '/' 分隔符。Windows JVM 返回反斜杠，在 Linux 上单独验证。
        org.junit.Assume.assumeTrue("Requires Android/POSIX path semantics", File.separatorChar == '/')
        val saved = ScheduleStore.save(app, ScheduleApi.demo(app), "synthetic")
        val classroom = File(app.cacheDir, "shares/course.txt")
        classroom.parentFile?.mkdirs()
        classroom.writeText("private")
        assertThrows(IllegalArgumentException::class.java) {
            FileProvider.getUriForFile(app, app.packageName + ".schedule.exports", classroom)
        }
        val before = Backup.exportJson(app)
        val first = Backup.shareIntent(app, before).stream()
        Agenda.upsert(app, AgendaItem(kind = AgendaItem.Kind.TASK, title = "复习光学",
            date = LocalDate.now(), start = LocalTime.of(21, 0)))
        val second = Backup.shareIntent(app, Backup.exportJson(app)).stream()
        val calendar = CalendarExport.icsShareIntent(app).stream()
        val qr = ShareCodec.qr(ShareCodec.link(ShareCodec.courses(saved.schedule, "同学")))
        val image = ShareCodec.shareImageIntent(app, qr, "课表二维码").stream()
        assertNotEquals(first, second)
        listOf(first, second, calendar, image).forEach {
            assertEquals(app.packageName + ".schedule.exports", it.authority)
        }
        assertEquals(0, Backup.inspect(first.readText()).agendaCount)
        assertEquals(1, Backup.inspect(second.readText()).agendaCount)
        assertTrue(calendar.readText().contains("BEGIN:VEVENT"))
        assertTrue(app.contentResolver.openInputStream(image)!!.use { it.read() == 137 })
        assertThrows(IllegalArgumentException::class.java) {
            val file = File(app.cacheDir, "schedule/exports/" + first.lastPathSegment)
            FileProvider.getUriForFile(app, app.packageName + ".fileprovider", file)
        }
    }

    @Test fun offlineRestoreKeepsDatesAndRejectsAnotherAccount() {
        val saved = ScheduleStore.save(app, ScheduleApi.demo(app), "synthetic")
        val first = saved.schedule.courses.first()
        // Windows 的 File.renameTo 无法替换已有文件，使用冷启动备份做首次写入。
        val overrideKey = top.nyqking.kb.Schedule.occurrenceKey(first, 4)
        val source = JSONObject(Backup.exportJson(app))
        source.getJSONObject("schedule").put("overrides",
            JSONObject().put(overrideKey, JSONObject().put("room", "自习室 202")))
        ScheduleStore.clear(app)
        Backup.restore(app, source.toString())
        Agenda.upsert(app, AgendaItem(kind = AgendaItem.Kind.EVENT, title = "社团例会",
            date = LocalDate.now().plusDays(1), start = LocalTime.of(19, 0)))
        GradesStore.save(app, ScheduleApi.demoGrades(app))
        val snapshot = Backup.exportJson(app)
        assertFalse(snapshot.contains("password", ignoreCase = true))
        assertEquals(1, Backup.inspect(snapshot).overrideCount)
        assertEquals(3, Backup.inspect(snapshot).gradeCount)
        ScheduleStore.clear(app)
        Agenda.clear(app)
        GradesStore.clear(app)
        Backup.restore(app, snapshot)
        val restored = checkNotNull(ScheduleStore.read(app))
        assertEquals("自习室 202", restored.schedule.overrideFor(first, 4)?.room)
        assertEquals(2, restored.schedule.exams.size)
        assertEquals("社团例会", Agenda.load(app).single().title)
        assertEquals(3, GradesStore.load(app)?.items?.size)
        assertThrows(IllegalArgumentException::class.java) { Backup.restore(app, snapshot.replace("synthetic", "other")) }
        assertEquals("synthetic", ScheduleStore.read(app)?.username)
        assertEquals(1, Agenda.load(app).size)
    }

    @Test fun updatingScheduleInPlaceSurvivesRelaunch() {
        org.junit.Assume.assumeTrue("Android AtomicFile relies on POSIX rename", File.separatorChar == '/')
        val saved = ScheduleStore.save(app, ScheduleApi.demo(app), "synthetic")
        val first = saved.schedule.courses.first()
        ScheduleStore.saveOverride(app, first, 4, Schedule.SessionOverride(room = "自习室 202"))
        val restored = checkNotNull(ScheduleStore.read(app))
        assertEquals("自习室 202", restored.schedule.overrideFor(first, 4)?.room)
        assertEquals(1, Backup.inspect(Backup.exportJson(app)).overrideCount)
    }

    @Test fun tenWidgetsInflateFromTheHostPackage() {
        ScheduleStore.save(app, ScheduleApi.demo(app), "")
        Agenda.upsert(app, AgendaItem(kind = AgendaItem.Kind.TASK, title = "复习光学",
            date = LocalDate.now(), start = LocalTime.of(21, 0)))
        val widgets = listOf(
            NextClassWidget::class.java to KbR.layout.kb_widget_next,
            SquareNextWidget::class.java to KbR.layout.kb_widget_square,
            ObsidianNextWidget::class.java to KbR.layout.kb_widget_obsidian,
            TodayAgendaWidget::class.java to KbR.layout.kb_widget_agenda,
            WeekGridWidget::class.java to KbR.layout.kb_widget_week,
            CountdownWidget::class.java to KbR.layout.kb_widget_countdown,
            ProgressRingWidget::class.java to KbR.layout.kb_widget_ring,
            ExamCountdownWidget::class.java to KbR.layout.kb_widget_exam,
            TasksWidget::class.java to KbR.layout.kb_widget_tasks,
            TwoDayWidget::class.java to KbR.layout.kb_widget_two_day,
        )
        val mgr = AppWidgetManager.getInstance(app)
        val host = shadowOf(mgr)
        val ids = widgets.map { (provider, layout) ->
            val info = app.packageManager.getReceiverInfo(ComponentName(app, provider), PackageManager.GET_META_DATA)
            val xml = info.metaData.getInt(AppWidgetManager.META_DATA_APPWIDGET_PROVIDER)
            assertTrue(xml != 0)
            app.resources.getXml(xml).use { parser ->
                while (parser.next() != org.xmlpull.v1.XmlPullParser.START_TAG) { /* skip declaration */ }
                assertEquals(0, parser.getAttributeIntValue("http://schemas.android.com/apk/res/android", "updatePeriodMillis", -1))
            }
            host.createWidget(provider, layout)
        }
        WidgetUpdater.updateAll(app)
        ids.forEachIndexed { i, id ->
            val view = checkNotNull(host.getViewFor(id))
            assertEquals(KbR.id.kb_root, view.id)
            if (i == 8) assertEquals("复习光学", view.findViewById<TextView>(KbR.id.kb_tk_name1).text.toString())
            val width = if (i == 1 || i == 6) 360 else 720
            val height = when (i) { 3, 8 -> 430; 4 -> 680; else -> 340 }
            fun exactly(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
            view.measure(exactly(width), exactly(height))
            view.layout(0, 0, width, height)
            val output = File(System.getProperty("campus.artifacts"), "widget-$i.png")
            output.parentFile?.mkdirs()
            output.outputStream().use { view.drawToBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        assertTrue(WidgetUpdater.hasAnyWidget(app))
        val jobs = app.getSystemService(JobScheduler::class.java)!!.allPendingJobs
        assertEquals(1, jobs.count { it.id == KeepAlive.JOB_ID })
    }

    @Test fun attendanceTemporarilyOwnsTheScheduleStatus() {
        ScheduleStore.save(app, ScheduleApi.demo(app), "")
        KeepAlive.monitorStarted(app, 1001)
        try {
            KeepAlive.setServiceEnabled(app, true)
            assertTrue(KeepAlive.isServiceEnabled(app))
            assertNotNull(KeepAlive.monitorSummary(app))
            assertNull(shadowOf(app).nextStartedService)
            KeepAlive.monitorStarted(app, 1002)
            KeepAlive.monitorStopped(app, 1001)
            assertNull(shadowOf(app).nextStartedService)
            KeepAlive.monitorStopped(app, 1002)
            assertEquals(KeepAliveService::class.java.name, shadowOf(app).nextStartedService?.component?.className)
            KeepAlive.onAppStart(app)
            assertNull(shadowOf(app).nextStartedService)
        } finally {
            KeepAlive.setServiceEnabled(app, false)
            KeepAlive.monitorStopped(app, 1002)
        }
        assertNull(KeepAlive.monitorSummary(app))
    }

    @Test fun classroomOwnerIsCheckedBeforeUsingAnotherUsersCache() {
        val first = top.nyqking.tronclasslite.data.accountKey(Store.DEFAULT_BASE_URL, 1)
        val second = top.nyqking.tronclasslite.data.accountKey(Store.DEFAULT_BASE_URL, 2)
        val prefs = app.getSharedPreferences("usst_sso", Context.MODE_PRIVATE)
        prefs.edit().putString("classroom_profile", first).apply()
        assertTrue(CampusSession.acceptsProfile(app, second))
        ScheduleStore.save(app, ScheduleApi.demo(app), "synthetic")
        assertFalse(CampusSession.acceptsProfile(app, second))
        assertTrue(CampusSession.acceptsProfile(app, first))
        assertFalse(Backup.exportJson(app).contains(first))
        CampusSession.expireOnlineSession()
        assertFalse(CampusSession.acceptsProfile(app, second))
        ScheduleStore.clear(app)
        assertTrue(CampusSession.acceptsProfile(app, second))
    }

    @Test fun noPeriodicServiceBeforeScheduleLogin() {
        val jobs = app.getSystemService(JobScheduler::class.java)!!
        KeepAlive.onAppStart(app)
        assertNull(jobs.getPendingJob(KeepAlive.JOB_ID))
        ScheduleStore.save(app, ScheduleApi.demo(app), "")
        KeepAlive.onAppStart(app)
        assertNull(jobs.getPendingJob(KeepAlive.JOB_ID))
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        KeepAlive.onAppStart(app)
        assertNotNull(jobs.getPendingJob(KeepAlive.JOB_ID))
        ClassReminders.saveSettings(app, ClassReminders.Settings(liveEnabled = false))
        assertNull(jobs.getPendingJob(KeepAlive.JOB_ID))
        val marker = app.getSharedPreferences("tronclass_lite_store", Context.MODE_PRIVATE)
        marker.edit().putString("theme", "dark").apply()
        Store(app).clearSession()
        assertNotNull(ScheduleStore.read(app))
        assertEquals("dark", marker.getString("theme", ""))
    }

    @Suppress("DEPRECATION")
    private fun Intent.stream(): Uri {
        val inner = getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertTrue(inner.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        return inner.getParcelableExtra(Intent.EXTRA_STREAM)!!
    }

    private fun Uri.readText() = app.contentResolver.openInputStream(this)!!.bufferedReader().use { it.readText() }
}
