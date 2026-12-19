package top.nyqking.kb

import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/** 一个上课时间：星期几、第几节到第几节 */
data class CourseSlot(val day: Int, val start: Int, val end: Int) {
    fun overlaps(c: Schedule.Course): Boolean = c.day == day && c.startSection <= end && start <= c.endSection
}

/**
 * 手动加课 / 编辑自定义课的草稿。一门课可以有多个上课时间（slots），共用名称、教室和周次。
 * [groupId] 为空表示新课。
 */
data class CourseDraft(
    val groupId: String? = null,
    val name: String = "",
    val room: String = "",
    val teacher: String = "",
    val note: String = "",
    val slots: List<CourseSlot>,
    val active: Int = 0,
    val weeks: Set<Int>,
    val colorIndex: Int? = null,
    val expanded: Boolean = false,
    /** 节次条：已经点了开始节次，等用户点结束节次 */
    val pickingEnd: Boolean = false,
    /** 名称为空时点保存，用来触发输入框抖动 */
    val shake: Int = 0,
) {
    val activeIndex: Int get() = active.coerceIn(0, slots.lastIndex)
    val activeSlot: CourseSlot get() = slots[activeIndex]

    fun withActive(slot: CourseSlot): CourseDraft =
        copy(slots = slots.toMutableList().also { it[activeIndex] = slot }, pickingEnd = false)

    fun toCourses(): List<Schedule.Course> = slots.distinct().map { s ->
        Schedule.Course(
            name = name.trim(),
            room = room.trim(),
            teacher = teacher.trim(),
            day = s.day,
            startSection = s.start,
            endSection = s.end,
            weeks = weeks,
            weeksText = CourseEditor.storageWeeksText(weeks),
        )
    }
}

/** 草稿和已有课程撞上了：哪门课、草稿的第几个上课时间、哪些周重叠 */
data class Clash(val course: Schedule.Course, val slotIndex: Int, val weeks: Set<Int>)

/** 冲突的一键修复 */
sealed class ClashFix(val label: String) {
    class Weeks(label: String, val weeks: Set<Int>) : ClashFix(label)
    class Move(label: String, val slotIndex: Int, val slot: CourseSlot) : ClashFix(label)
}

object CourseEditor {
    private val FALLBACK_SEGMENTS = listOf(1..5, 6..10, 11..13)

    /** 按 ≥30 分钟的大课间把节次切成上午 / 下午 / 晚上 */
    fun segments(schedule: Schedule): List<IntRange> {
        val ps = schedule.periodList()
        if (ps.isEmpty()) return FALLBACK_SEGMENTS
        val out = mutableListOf<IntRange>()
        var start = ps.first().first
        for (i in 1 until ps.size) {
            val gap = ChronoUnit.MINUTES.between(ps[i - 1].second.end, ps[i].second.start)
            if (gap >= 30) {
                out += start..ps[i - 1].first
                start = ps[i].first
            }
        }
        out += start..ps.last().first
        return out
    }

    fun sectionCount(schedule: Schedule): Int = schedule.periodList().lastOrNull()?.first ?: 13

    /** 点一下空白格子时选中的“一大节”：同一时段里从开头两节一组 */
    fun pairFor(schedule: Schedule, section: Int): IntRange {
        val seg = segments(schedule).firstOrNull { section in it } ?: return section..section
        val start = seg.first + ((section - seg.first) / 2) * 2
        return start..minOf(start + 1, seg.last)
    }

    private fun conflicts(schedule: Schedule, slot: CourseSlot, weeks: Set<Int>, exclude: String?) =
        weeks.flatMap { week ->
            val date = schedule.dateOf(week, slot.day)
            val rows = if (date == null) schedule.coursesIn(week).filter { slot.overlaps(it) }
                else schedule.slotsOn(date).filter {
                    it.course.startSection <= slot.end && slot.start <= it.course.endSection
                }.map { it.originalCourse }
            rows.filterNot { exclude != null && it.isCustom && it.groupKey == exclude }.map { it to week }
        }.groupBy({ it.first }, { it.second })

    fun clashes(schedule: Schedule, draft: CourseDraft): List<Clash> =
        draft.slots.flatMapIndexed { i, slot ->
            conflicts(schedule, slot, draft.weeks, draft.groupId).map { (c, weeks) -> Clash(c, i, weeks.toSet()) }
        }

    fun isFree(schedule: Schedule, slot: CourseSlot, weeks: Set<Int>, excludeGroup: String?): Boolean =
        conflicts(schedule, slot, weeks, excludeGroup).isEmpty()

    /** 同一天、同样长度、不跨午休/晚饭的最近空闲时段；优先留在原来的上午/下午/晚上 */
    fun nearestFree(schedule: Schedule, slot: CourseSlot, weeks: Set<Int>, excludeGroup: String?): CourseSlot? {
        val len = slot.end - slot.start
        val segs = segments(schedule)
        val home = segs.indexOfFirst { slot.start in it }
        return (1..(sectionCount(schedule) - len))
            .filter { s -> s != slot.start && segs.any { s in it && (s + len) in it } }
            .map { CourseSlot(slot.day, it, it + len) }
            .filter { isFree(schedule, it, weeks, excludeGroup) }
            .minWithOrNull(
                compareBy<CourseSlot> { c -> if (segs.indexOfFirst { c.start in it } == home) 0 else 1 }
                    .thenBy { kotlin.math.abs(it.start - slot.start) }
                    .thenBy { it.start },
            )
    }

    fun fixes(schedule: Schedule, draft: CourseDraft, clashes: List<Clash>): List<ClashFix> {
        if (clashes.isEmpty()) return emptyList()
        val out = mutableListOf<ClashFix>()
        val overlap = clashes.flatMap { it.weeks }.toSet()
        val evens = draft.weeks.filter { it % 2 == 0 }.toSet()
        val odds = draft.weeks.filter { it % 2 == 1 }.toSet()
        if (overlap.all { it % 2 == 1 } && evens.isNotEmpty()) out += ClashFix.Weeks("只上双周（${rangeText(evens)}）", evens)
        if (overlap.all { it % 2 == 0 } && odds.isNotEmpty()) out += ClashFix.Weeks("只上单周（${rangeText(odds)}）", odds)
        val bad = clashes.first().slotIndex
        nearestFree(schedule, draft.slots[bad], draft.weeks, draft.groupId)?.let { alt ->
            out += ClashFix.Move("改到${sectionLabel(alt)}", bad, alt)
        }
        return out
    }

    /** 默认周次：从本周（还没开学就从第 1 周）到学期最后一周 */
    fun defaultWeeks(schedule: Schedule, now: LocalDateTime): Set<Int> {
        val last = schedule.maxWeek.coerceAtLeast(1)
        val from = (schedule.weekOf(now.toLocalDate()) ?: 1).coerceIn(1, last)
        return (from..last).toSet()
    }

    /** 今天之后第一个空闲的两节课时段（只看工作日） */
    fun nextFreeSlot(schedule: Schedule, now: LocalDateTime, weeks: Set<Int>): CourseSlot {
        val pairs = segments(schedule).flatMap { seg -> (seg.first..seg.last step 2).map { it..minOf(it + 1, seg.last) } }
            .filter { it.last > it.first }
        val today = now.dayOfWeek.value
        val days = (0 until 7).map { ((today - 1 + it) % 7) + 1 }.filter { it <= 5 }
        for (d in days) {
            for (p in pairs) {
                if (d == today && !schedule.period(p.first).start.isAfter(now.toLocalTime())) continue
                val slot = CourseSlot(d, p.first, p.last)
                if (isFree(schedule, slot, weeks, null)) return slot
            }
        }
        val first = pairs.firstOrNull() ?: 1..2
        return CourseSlot(today.coerceAtMost(5), first.first, first.last)
    }

    /** 打开一门已有的自定义课：把同一 group 的所有上课时间合到一个草稿里 */
    fun draftFor(schedule: Schedule, course: Schedule.Course): CourseDraft {
        val group = course.groupKey
        val all = schedule.courses.filter { it.isCustom && it.groupKey == group }.ifEmpty { listOf(course) }
        return CourseDraft(
            groupId = group,
            name = course.name,
            room = course.room,
            teacher = course.teacher,
            note = schedule.courseNotes[course.name]?.memo.orEmpty(),
            slots = all.map { CourseSlot(it.day, it.startSection, it.endSection) }.distinct(),
            weeks = course.weeks,
            expanded = true,
        )
    }

    fun sectionLabel(slot: CourseSlot): String =
        if (slot.start == slot.end) "第 ${slot.start} 节" else "第 ${slot.start}–${slot.end} 节"

    private fun runs(weeks: Set<Int>): List<IntRange> {
        val w = weeks.sorted()
        if (w.isEmpty()) return emptyList()
        val out = mutableListOf<IntRange>()
        var a = w[0]
        var b = w[0]
        for (x in w.drop(1)) {
            if (x == b + 1) b = x else { out += a..b; a = x; b = x }
        }
        out += a..b
        return out
    }

    private fun parityStep(weeks: Set<Int>): Boolean {
        val w = weeks.sorted()
        return w.size >= 2 && w.zipWithNext().all { (x, y) -> y - x == 2 }
    }

    /** “13–16”“13–15 单周”“1–4、6” */
    private fun rangeText(weeks: Set<Int>): String {
        val w = weeks.sorted()
        if (w.isEmpty()) return ""
        if (w.size == 1) return "${w[0]}"
        if (parityStep(weeks)) return "${w.first()}–${w.last()} ${if (w.first() % 2 == 1) "单周" else "双周"}"
        return runs(weeks).joinToString("、") { if (it.first == it.last) "${it.first}" else "${it.first}–${it.last}" }
    }

    /** 给人看的周次：第 13–16 周、第 13–15 周 单周、第 1–4、6 周 */
    fun weeksLabel(weeks: Set<Int>): String {
        if (weeks.isEmpty()) return "还没选周次"
        val t = rangeText(weeks)
        return if (t.endsWith("单周") || t.endsWith("双周")) "第 ${t.replace(" ", " 周 ")}" else "第 $t 周"
    }

    /** 存进课表的周次文字，和教务的格式一致（13-16周、13-15周(单)、1-4,6周） */
    fun storageWeeksText(weeks: Set<Int>): String {
        val w = weeks.sorted()
        if (w.isEmpty()) return ""
        if (w.size == 1) return "${w[0]}周"
        if (parityStep(weeks)) return "${w.first()}-${w.last()}周(${if (w.first() % 2 == 1) "单" else "双"})"
        return runs(weeks).joinToString(",") { if (it.first == it.last) "${it.first}" else "${it.first}-${it.last}" } + "周"
    }
}
