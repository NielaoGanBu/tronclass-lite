package top.nyqking.kb

import java.math.BigDecimal
import java.time.Instant
import java.util.Locale
import java.util.UUID

/** 供后续校方只读适配器使用。未接入和查到 0 行是两种状态，禁止据此补写个人课表。 */
internal fun interface SelectionCatalog {
    suspend fun query(term: String): Result

    sealed interface Result {
        data object Unavailable : Result
        data class Snapshot(val term: String, val readAt: Instant, val classes: List<Offering>) : Result
    }

    data class Offering(val section: TeachingClass, val remaining: Int?, val enrolled: Boolean?)
}

internal enum class CoursePart(val label: String, val weeks: IntRange) {
    LONG("长学期", 1..16), SHORT("短学期", 19..20),
}

internal enum class SelectionCategory(val label: String) {
    MAJOR("学科基础专业"), GENERAL("通识"), SPORTS("体育分项"), OTHER("其他"),
}

internal enum class WeekPattern(val label: String) {
    ALL("每周"), ODD("单周"), EVEN("双周");

    fun filter(weeks: IntRange): Set<Int> = weeks.filterTo(sortedSetOf()) {
        this == ALL || it % 2 == if (this == ODD) 1 else 0
    }
}

internal data class Meeting(val slot: CourseSlot, val weeks: Set<Int>, val room: String = "") {
    init {
        require(slot.day in 1..7 && slot.start in 1..13 && slot.end in slot.start..13)
        require(weeks.isNotEmpty() && room.length <= 60)
    }

    fun overlap(other: Meeting): Meeting? {
        if (slot.day != other.slot.day || slot.end < other.slot.start || other.slot.end < slot.start) return null
        val common = weeks intersect other.weeks
        if (common.isEmpty()) return null
        return Meeting(CourseSlot(slot.day, maxOf(slot.start, other.slot.start), minOf(slot.end, other.slot.end)), common)
    }

    val label: String get() = listOf(
        Schedule.DAY_NAMES[slot.day], CourseEditor.sectionLabel(slot), CourseEditor.weeksLabel(weeks), room,
    ).filter { it.isNotBlank() }.joinToString(" · ")
}

/** 学分在本地用百分之一学分作单位，避免小数累加误报。缺失值不当作零学分。 */
internal object SelectionCredits {
    const val LIMIT = 3600
    private val syntax = Regex("""[0-9]{1,2}(?:\.[0-9]{1,2})?""")
    fun parse(input: String): Int? = input.trim().takeIf { syntax.matches(it) }
        ?.toBigDecimal()?.movePointRight(2)?.intValueExact()
    fun format(value: Int): String = BigDecimal.valueOf(value.toLong(), 2).stripTrailingZeros().toPlainString()
}

internal data class TeachingClass(
    val name: String,
    val code: String = "",
    val section: String = "",
    val teacher: String = "",
    val category: SelectionCategory = SelectionCategory.OTHER,
    val credits: Int? = null,
    val part: CoursePart = CoursePart.LONG,
    val meetings: List<Meeting> = emptyList(),
) {
    init {
        require(name.isNotBlank() && name.length <= 100 && code.length <= 48 && section.length <= 80 && teacher.length <= 80)
        require(credits == null || credits in 0..9999)
        require(meetings.size <= MAX_MEETINGS && meetings.all { meeting -> meeting.weeks.all { it in part.weeks } })
        require(!selfOverlap(meetings))
    }

    private fun String.key() = filterNot { it.isWhitespace() }.uppercase(Locale.ROOT)

    // 明确的课程代码优先。未录全代码时，同名课提示核对，换班前仍需本人确认。
    fun sameCourse(other: TeachingClass) =
        if (code.isNotBlank() && other.code.isNotBlank()) code.key() == other.code.key() else name.key() == other.name.key()

    fun matches(query: String, filter: SelectionCategory?) =
        (filter == null || category == filter) && (query.isBlank() ||
            listOf(name, code, teacher, section).any { query.key() in it.key() })

    val label get() = listOf(name, section.ifBlank { teacher }).filter { it.isNotBlank() }.joinToString(" · ")

    companion object {
        const val MAX_MEETINGS = 16
        fun selfOverlap(meetings: List<Meeting>) = meetings.indices.any { index ->
            (0 until index).any { meetings[index].overlap(meetings[it]) != null }
        }
    }
}

internal data class Candidate(
    val course: TeachingClass,
    val id: String = UUID.randomUUID().toString(),
    val favorite: Boolean = false,
    val planned: Boolean = false,
) {
    init { require(id.isNotBlank() && id.length <= 80) }

    /** 按教学班而非时段报告冲突，同时保留每个冲突实际相交的周次和节次。 */
    fun conflictWith(other: Candidate): PlanConflict? {
        if (id == other.id) return null
        val same = course.sameCourse(other.course)
        val overlaps = course.meetings.flatMap { a -> other.course.meetings.mapNotNull(a::overlap) }.distinct()
        return if (!same && overlaps.isEmpty()) null else PlanConflict(other, same, overlaps)
    }
}

internal data class PlanConflict(val other: Candidate, val sameCourse: Boolean, val overlaps: List<Meeting>)

internal data class SelectionPlan(
    val grade: SelectionRound.Grade? = null,
    val candidates: List<Candidate> = emptyList(),
) {
    val planned = candidates.filter { it.planned }
    val credits = planned.sumOf { it.course.credits ?: 0 }
    val unknownCredits = planned.count { it.course.credits == null }
    val unknownTimes = planned.count { it.course.meetings.isEmpty() }

    init {
        require(candidates.distinctBy { it.id }.size == candidates.size)
        require(planned.indices.none { i -> (0 until i).any { planned[i].course.sameCourse(planned[it].course) } })
    }

    fun conflicts(candidate: Candidate) = planned.mapNotNull(candidate::conflictWith)

    fun alternatives(candidate: Candidate) = planned.filter {
        it.id != candidate.id && it.course.sameCourse(candidate.course)
    }

    /** 替换已预排的同一课程教学班需显式确认；换下的班级仍保留在清单。 */
    fun put(candidate: Candidate, replace: Boolean = false): SelectionPlan {
        val remove = if (candidate.planned) alternatives(candidate) else emptyList()
        require(remove.isEmpty() || replace)
        val updated = candidates.map {
            when {
                it.id == candidate.id -> candidate
                it in remove -> it.copy(planned = false)
                else -> it
            }
        }
        return copy(candidates = if (updated.any { it.id == candidate.id }) updated else listOf(candidate) + updated)
    }

    fun delete(id: String) = copy(candidates = candidates.filterNot { it.id == id })

    /** 只投影本地预排。无学期起始日，因此没有本学期日期、调休、考试、提醒或课表存储副作用。 */
    fun timetable(part: CoursePart? = null): Schedule {
        val visible = planned.filter { part == null || it.course.part == part }
        return Schedule(
            courses = visible.flatMap { item ->
                val c = item.course
                c.meetings.mapIndexed { i, meeting ->
                    Schedule.Course(
                        name = c.name, room = meeting.room, teacher = c.teacher, code = c.code,
                        day = meeting.slot.day, startSection = meeting.slot.start, endSection = meeting.slot.end,
                        weeks = meeting.weeks, weeksText = CourseEditor.storageWeeksText(meeting.weeks),
                        classGroup = c.section, credit = c.credits?.let(SelectionCredits::format).orEmpty(),
                        customId = "${item.id}/$i", customGroup = item.id,
                    )
                }
            },
            extra = visible.filter { it.course.meetings.isEmpty() }.map { it.course.label },
            periods = emptyMap(), termMonday = null, mustAll = emptyMap(), mustOne = emptyMap(),
        )
    }
}
