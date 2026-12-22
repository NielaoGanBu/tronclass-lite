package top.nyqking.kb

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.Composable
import java.time.Instant
import top.nyqking.kb.ui.WatchDemoPanel

internal val selectionWatchDemo: SelectionWatchDemo? = WatchDemo

/** 单独的虚拟教务系统。无 Cookie、WebView、网络客户端、用户资料或手动清单依赖。 */
internal class SampleRegistrar : WatchGateway {
    private val visits = mutableMapOf<String, Int>()
    private val enrolled = mutableListOf<WatchTarget>()
    private val origin = SystemClock.elapsedRealtime()
    fun now(): Instant = Instant.parse("2026-12-22T05:00:00Z").plusMillis(SystemClock.elapsedRealtime() - origin)
    override suspend fun chosen() = WatchRoster(identity, now(), complete = true, enrolled.toList())

    override suspend fun inspect(target: WatchTarget): WatchCheck {
        require(target in catalog)
        val first = visits.put(target.jxbId, visits.getOrDefault(target.jxbId, 0) + 1) == null
        val full = target == catalog.first() && first
        val seats = SeatCount.fromDetail("40", if (full) "40" else "39")
        return WatchCheck(chosen(), target, seats, "1", eligible = true, automationAllowed = true)
    }

    override suspend fun addOnce(target: WatchTarget, guard: () -> Unit): AddResult {
        guard()
        check(target in catalog && enrolled.none(target::sameCourse))
        if (target == catalog.last()) return AddResult.UNKNOWN
        enrolled.add(target)
        return AddResult.ACCEPTED
    }

    companion object {
        val identity = WatchIdentity(SelectionScope("d".repeat(64)), SelectionRound.Grade.G2024, 1, "2026", "12", "N253512")
        private fun sample(name: String, code: String, section: String, teacher: String, category: String, day: Int) =
            WatchTarget(category, "sample-$code", "sample-$code-$section", TeachingClass(
                name, code, section, teacher, credits = 200,
                meetings = listOf(Meeting(CourseSlot(day, 3, 4), (1..16).toSet())),
            ))

        val catalog = listOf(
            sample("工程光学", "OPT101", "01 班", "林老师", "01", 1),
            sample("城市与建筑", "ART203", "03 班", "陈老师", "10", 3),
            sample("羽毛球", "PE106", "02 班", "周老师", "05", 5),
        )
        val scenarios = listOf("首次满员，第二次放出 1 席", "有 1 席，提交后核实已选", "回执丢失，核对后安全暂停")
    }
}

internal object WatchDemo : SelectionWatchDemo {
    val display get() = WatchJobs.display
    override val hasRun get() = display.value?.owner == null && display.value != null
    @Composable override fun Panel(resumeCount: Int) = WatchDemoPanel(resumeCount)

    fun start(ctx: Context, grant: WatchGrant): Boolean {
        if (grant.identity != SampleRegistrar.identity || !SampleRegistrar.catalog.containsAll(grant.targets)) return false
        val registrar = SampleRegistrar()
        return WatchJobs.start(ctx, SelectionWatch(grant, registrar, WatchReservations(ctx, demo = true),
            registrar::now, SystemClock::elapsedRealtime))
    }

    fun resume(ctx: Context, id: String) = hasRun && WatchJobs.resume(ctx, id)
    fun finish(ctx: Context, id: String, phase: WatchPhase) {
        if (hasRun) WatchJobs.finish(ctx, id, phase)
    }

    override fun clear(ctx: Context) {
        if (hasRun) WatchJobs.clear(ctx)
        WatchReservations(ctx, demo = true).resetDemo()
    }
}
