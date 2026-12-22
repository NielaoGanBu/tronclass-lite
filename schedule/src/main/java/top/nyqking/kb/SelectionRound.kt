package top.nyqking.kb

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 仅对应本科生院 2026-12-15 的第一轮通知。不要从设备时区、学号或本学期课表推算。 */
internal object SelectionRound {
    const val TERM = "2026-2027-2"
    const val TITLE = "2026–2027 学年第二学期"
    const val NOTICE = "https://bksy.usst.edu.cn/2026/1215/c11451a377126/page.htm"
    const val GUIDE = "https://bksy.usst.edu.cn/_upload/article/files/21/a3/595f7248485f9dbeb4c609eaf3a5/a6b381ea-cc31-46f5-acf7-e81ca0976ec8.pdf"
    const val ENTRY = "${UsstPortal.JWGL}/jwglxt/xsxk/zzxkyzb_cxZzxkYzbIndex.html?gnmkdm=N253512&layout=default"
    val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val formatter = DateTimeFormatter.ofPattern("M 月 d 日 HH:mm", Locale.CHINA).withZone(zone)
    fun label(at: Instant): String = formatter.format(at)

    enum class Grade(val label: String) {
        G2023("2023 级"), G2024("2024 级"), G2025("2025 级"), G2026("2026 级"), OTHER("其他年级"),
    }

    enum class Phase { BEFORE, PREVIEW, CHOOSE_GRADE, WAITING, OPEN, NIGHT, ENDED }

    data class Window(val start: Instant, val end: Instant) {
        operator fun contains(at: Instant) = at >= start && at < end
    }

    data class Status(val phase: Phase, val until: Instant?, val next: Instant?)

    private fun at(day: Int, hour: Int, minute: Int = 0) =
        LocalDate.of(2026, 12, day).atTime(hour, minute).atZone(zone).toInstant()

    val preview = Window(at(18, 8), at(21, 8))
    private val first = Window(at(21, 12, 30), at(22, 11))
    private val second = Window(at(22, 12, 30), at(23, 11))
    val all = Window(at(23, 12, 30), at(25, 16))

    fun priority(grade: Grade?) = when (grade) {
        Grade.G2023, Grade.G2026 -> first
        Grade.G2024, Grade.G2025 -> second
        Grade.OTHER, null -> null
    }

    /** 先截出完整年级窗口，再按校方每天 06:00–23:00 的可选时间切片。全部左闭右开。 */
    private fun split(window: Window): List<Window> = buildList {
        var date = window.start.atZone(zone).toLocalDate()
        while (date <= window.end.atZone(zone).toLocalDate()) {
            val start = maxOf(window.start, date.atTime(LocalTime.of(6, 0)).atZone(zone).toInstant())
            val end = minOf(window.end, date.atTime(LocalTime.of(23, 0)).atZone(zone).toInstant())
            if (start < end) add(Window(start, end))
            date = date.plusDays(1)
        }
    }

    private val openings = listOf(first, second, all).associateWith(::split)

    fun status(at: Instant, grade: Grade?): Status {
        if (at >= all.end) return Status(Phase.ENDED, null, null)
        val windows = listOfNotNull(priority(grade), all)
        val slots = windows.flatMap { openings.getValue(it) }
        val active = slots.firstOrNull { at in it }
        // 未选年级时不假定个人档期。全校开放后，所有年级均可按同一规则展示。
        val next = slots.firstOrNull { it.start > at }?.start?.takeIf { grade != null || at >= all.start }
        return when {
            at < preview.start -> Status(Phase.BEFORE, preview.start, next)
            at in preview -> Status(Phase.PREVIEW, preview.end, next)
            grade == null && at < all.start -> Status(Phase.CHOOSE_GRADE, null, null)
            active != null -> Status(Phase.OPEN, active.end, next)
            windows.any { at in it } -> Status(Phase.NIGHT, next, next)
            else -> Status(Phase.WAITING, next, next)
        }
    }

    fun isOpening(at: Instant, grade: Grade?) =
        status(at.minusMillis(1), grade).next == at

    fun countdown(now: Instant, next: Instant): String {
        val seconds = Duration.between(now, next).let { it.seconds + if (it.nano != 0) 1 else 0 }.coerceAtLeast(0)
        val time = String.format(Locale.CHINA, "%02d:%02d:%02d", seconds / 3600 % 24, seconds / 60 % 60, seconds % 60)
        return if (seconds < 86400) time else "${seconds / 86400} 天 $time"
    }
}
