package top.nyqking.kb.ui

import java.util.UUID
import top.nyqking.kb.Candidate
import top.nyqking.kb.CoursePart
import top.nyqking.kb.CourseSlot
import top.nyqking.kb.Meeting
import top.nyqking.kb.SelectionCategory
import top.nyqking.kb.SelectionCredits
import top.nyqking.kb.TeachingClass

/** 未完成的输入仅驻留内存，不写入设备状态或正式课表。 */
internal data class DraftTime(val slot: CourseSlot, val weeks: Set<Int>, val room: String = "")

internal data class SelectionDraft(
    val original: Candidate? = null,
    val id: String = original?.id ?: UUID.randomUUID().toString(),
    val name: String = "",
    val code: String = "",
    val section: String = "",
    val teacher: String = "",
    val credits: String = "",
    val category: SelectionCategory = SelectionCategory.OTHER,
    val part: CoursePart = CoursePart.LONG,
    val times: List<DraftTime> = emptyList(),
    val favorite: Boolean = false,
    val planned: Boolean = false,
) {
    fun switchPart(value: CoursePart) = if (part == value) this else copy(
        part = value, times = times.map { it.copy(weeks = value.weeks.toSet()) },
    )

    fun error(): String? = when {
        name.isBlank() -> "请填写课程名称"
        credits.isNotBlank() && SelectionCredits.parse(credits) == null -> "学分请填写 0–99.99 的数字，最多两位小数，未知可留空"
        times.any { it.weeks.isEmpty() } -> "每个时段至少需要选中一周"
        TeachingClass.selfOverlap(meetings()) -> "同班时段有重叠，请核对星期、节次和周次"
        else -> null
    }

    private fun meetings() = times.map { Meeting(it.slot, it.weeks, it.room.trim()) }

    fun candidate() = Candidate(
        course = TeachingClass(
            name.trim(), code.trim(), section.trim(), teacher.trim(), category,
            SelectionCredits.parse(credits), part, meetings(),
        ),
        id = id, favorite = favorite, planned = planned,
    )

    companion object {
        fun at(part: CoursePart, slot: CourseSlot) = SelectionDraft(
            part = part, times = listOf(DraftTime(slot, part.weeks.toSet())), planned = true,
        )

        fun edit(item: Candidate) = with(item.course) {
            SelectionDraft(
                original = item, name = name, code = code, section = section, teacher = teacher, category = category,
                credits = credits?.let(SelectionCredits::format).orEmpty(), part = part,
                times = meetings.map { DraftTime(it.slot, it.weeks, it.room) },
                favorite = item.favorite, planned = item.planned,
            )
        }
    }
}
