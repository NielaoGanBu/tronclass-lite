package top.nyqking.kb

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import org.json.JSONArray
import org.json.JSONObject

internal val SCHOOL_ZONE = ZoneOffset.ofHours(8)

internal fun Instant.schoolTime(): LocalDateTime = LocalDateTime.ofInstant(this, SCHOOL_ZONE)

internal fun ZonedDateTime.schoolTime(): LocalDateTime = toInstant().schoolTime()

/**
 * App 和桌面小组件共用的课表与时间推算，数据格式与网页使用的接口一致。
 */
class Schedule(
    val courses: List<Course>,
    private val periods: Map<Int, Period>,
    private val termMonday: LocalDate?,
    private val mustAll: Map<String, String>,
    private val mustOne: Map<String, String>,
    val extra: List<String> = emptyList(),
    calendar: SchoolCalendar = SchoolCalendar.EMPTY,
    val exams: List<Exam> = emptyList(),
    /** false = 上次更新课表时没读到考试信息（教务出错或接口变了），和“这学期还没排考试”区分开 */
    val examsKnown: Boolean = true,
    val overrides: Map<String, SessionOverride> = emptyMap(),
    val courseNotes: Map<String, CourseNote> = emptyMap(),
    val school: String = "usst",
    val scheduleId: String? = null,
) {
    val isUsst get() = school == "usst"
    val calendar = if (isUsst) calendar else SchoolCalendar.EMPTY
    enum class PeriodSource { SCHOOL, USST_DEFAULT, UNCONFIRMED }
    val periodSource by lazy {
        val missing = periods.isEmpty() || courses.any { c ->
            c.exactTime == null && (c.startSection..c.endSection).any { it !in periods }
        }
        when {
            !missing -> PeriodSource.SCHOOL
            isUsst -> PeriodSource.USST_DEFAULT
            else -> PeriodSource.UNCONFIRMED
        }
    }

    /** 单节临时调课 / 改教室 / 停课覆盖（本机保存，更新课表不丢失） */
    data class SessionOverride(
        val cancelled: Boolean = false,
        val room: String = "",
        val day: Int? = null,
        val startSection: Int? = null,
        val endSection: Int? = null,
        val note: String = "",
    ) {
        val isEmpty: Boolean get() = !cancelled && room.isBlank() && day == null && startSection == null && endSection == null && note.isBlank()
    }

    /** 单门课轻档案（考核比例、学习通/群号、个人备忘） */
    data class CourseNote(
        val grading: String = "",
        val groupCode: String = "",
        val memo: String = "",
    ) {
        val isEmpty: Boolean get() = grading.isBlank() && groupCode.isBlank() && memo.isBlank()
    }

    data class CourseProgress(val completedWeeks: Int, val totalWeeks: Int) {
        val remainingWeeks: Int get() = (totalWeeks - completedWeeks).coerceAtLeast(0)
        val fraction: Float get() = if (totalWeeks <= 0) 0f else (completedWeeks.toFloat() / totalWeeks).coerceIn(0f, 1f)
    }

    /** 考试安排；时间还没公布时 date/start/end 为 null */
    data class Exam(
        val name: String,
        val title: String,
        val date: LocalDate?,
        val start: LocalTime?,
        val end: LocalTime?,
        val room: String,
        val seat: String,
        val campus: String,
    ) {
        val startAt: LocalDateTime? get() = if (date != null && start != null) date.atTime(start) else null
        val endAt: LocalDateTime? get() = if (date != null && end != null) date.atTime(end) else startAt
        val startInstant: Instant? get() = startAt?.toInstant(SCHOOL_ZONE)
        val endInstant: Instant? get() = endAt?.toInstant(SCHOOL_ZONE)
    }

    /** 还没结束的考试（含未公布时间的），按时间排好，未公布的排最后 */
    /** 还没公布时间、考场的考试 */
    val unpublishedExams: List<Exam> get() = exams.filter { it.startAt == null }

    fun upcomingExams(now: LocalDateTime): List<Exam> =
        exams.filter { e -> e.endAt?.isAfter(now) ?: true }
            .sortedWith(compareBy<Exam> { it.startAt == null }.thenBy { it.startAt })

    fun upcomingExams(now: Instant): List<Exam> = upcomingExams(now.schoolTime())

    data class Course(
        val name: String,
        val room: String,
        val teacher: String,
        val day: Int, // 1 = 周一
        val startSection: Int,
        val endSection: Int,
        val weeks: Set<Int>,
        val weeksText: String = "",
        val campus: String = "",
        val credit: String = "",
        val assessment: String = "",
        val classGroup: String = "",
        val customId: String = "",
        /** 同一门自定义课的多个上课时间共用一个 group；旧数据没有 group 时用 customId 代替 */
        val customGroup: String = "",
        val exactTime: Period? = null,
        val importedNote: String = "",
        val code: String = "",
    ) {
        val isCustom: Boolean get() = customId.isNotEmpty()
        val groupKey: String get() = customGroup.ifEmpty { customId }
    }

    data class Period(val start: LocalTime, val end: LocalTime)

    data class Mark(val single: Boolean, val reason: String)

    data class Slot(
        val course: Course,
        val date: LocalDate,
        val week: Int,
        val start: LocalTime,
        val end: LocalTime,
        val originalCourse: Course = course,
        val overridden: Boolean = false,
        val endDate: LocalDate = date,
    ) {
        val startAt: LocalDateTime get() = date.atTime(start)
        val endAt: LocalDateTime get() = endDate.atTime(end)
        val startInstant: Instant get() = startAt.toInstant(SCHOOL_ZONE)
        val endInstant: Instant get() = endAt.toInstant(SCHOOL_ZONE)
    }

    val maxWeek = courses.maxOfOrNull { it.weeks.maxOrNull() ?: 1 } ?: 1
    val daysPerWeek = if (courses.any { it.day > 5 } || overrides.values.any { (it.day ?: 0) > 5 }) 7 else 5

    fun overrideFor(course: Course, week: Int): SessionOverride? = overrides[occurrenceKey(course, week)]
    fun noteFor(courseName: String): CourseNote? = courseNotes[courseName]?.takeIf { !it.isEmpty }

    fun courseProgress(course: Course, today: LocalDate): CourseProgress {
        val total = course.weeks.size
        if (total == 0) return CourseProgress(0, 0)
        val curWeek = weekOf(today) ?: return CourseProgress(0, total)
        val todayDay = today.dayOfWeek.value
        val done = course.weeks.count { w -> w < curWeek || (w == curWeek && course.day < todayDay) }
        return CourseProgress(done.coerceIn(0, total), total)
    }

    private fun applyOverride(course: Course, ov: SessionOverride?): Course {
        if (ov == null) return course
        val start = ov.startSection ?: course.startSection
        val end = (ov.endSection ?: course.endSection).coerceAtLeast(start)
        return course.copy(
            room = ov.room.ifBlank { course.room },
            day = ov.day ?: course.day,
            startSection = start,
            endSection = end,
            exactTime = course.exactTime.takeIf { start == course.startSection && end == course.endSection },
        )
    }
    private val orderedPeriods by lazy {
        val scheduledSections = courses.flatMap { it.startSection..it.endSection }
        val sections = if (periods.isNotEmpty()) periods.keys + scheduledSections else (1..FALLBACK_PERIODS.size) + scheduledSections
        return@lazy sections.distinct().sorted().map { it to period(it) }
    }

    fun weekOf(date: LocalDate): Int? =
        termMonday?.let { Math.floorDiv(ChronoUnit.DAYS.between(it, date), 7L).toInt() + 1 }

    fun dateOf(week: Int, day: Int): LocalDate? =
        termMonday?.plusDays((week - 1) * 7L + day - 1)

    fun currentDisplayWeek(date: LocalDate): Int {
        val week = weekOf(date) ?: return 1
        return (week + if (date.dayOfWeek.value > daysPerWeek && slotsOn(date).isEmpty()) 1 else 0).coerceIn(1, maxWeek)
    }

    fun coursesIn(week: Int): List<Course> = courses.filter { week in it.weeks }

    fun isAfterTerm(date: LocalDate): Boolean =
        (weekOf(date) ?: 0) > maxWeek && classDays(date).none()

    /** 校历里这一天的安排（放假 / 调休补课），没有特别安排时为 null */
    fun dayInfo(date: LocalDate): SchoolCalendar.Day? = calendar[date]

    /**
     * 某一天实际要上的课，按节次排好；没有对应的排课周次（或不知道开学日期）时为空。
     * 放假的日子为空；调休补课的日子上「被替代那一天」的课，Slot.week 是那一天的周次（标记跟着走）。
     */
    fun slotsOn(date: LocalDate): List<Slot> {
        val info = calendar[date]
        if (info?.off == true) return emptyList()
        return plannedSlots(info?.asDate ?: date).map { it.copy(date = date, endDate = date) }
    }

    fun slotsOn(date: LocalDate, zone: ZoneId): List<Slot> =
        slotsBetween(date.atStartOfDay(zone).toInstant(), date.plusDays(1).atStartOfDay(zone).toInstant())

    /** 每个校历日只查一次，跨设备本地午夜的课在整个区间 [start, end) 内只出现一次。 */
    internal fun slotsBetween(start: Instant, end: Instant): List<Slot> {
        if (!end.isAfter(start)) return emptyList()
        val first = start.schoolTime().toLocalDate()
        val last = end.minusNanos(1).schoolTime().toLocalDate()
        return (0..ChronoUnit.DAYS.between(first, last)).flatMap { offset ->
            slotsOn(first.plusDays(offset)).filter { it.endInstant > start && it.startInstant < end }
        }.sortedBy { it.startInstant }
    }

    fun nextClassDay(date: LocalDate, zone: ZoneId): Pair<LocalDate, List<Slot>>? {
        val start = date.plusDays(1).atStartOfDay(zone).toInstant()
        val first = nextAfter(start.minusNanos(1)) ?: return null
        val day = first.startInstant.atZone(zone).toLocalDate()
        return day to slotsOn(day, zone).filter { it.startInstant >= start }
    }

    /** 不看校历、原本排在这一天的课（已套用单节临时调课 / 停课覆盖） */
    fun plannedSlots(date: LocalDate): List<Slot> {
        val w = weekOf(date) ?: return emptyList()
        if (w < 1 || w > maxWeek) return emptyList()
        val day = date.dayOfWeek.value
        return courses.mapNotNull { orig ->
            if (w !in orig.weeks) return@mapNotNull null
            val ov = overrideFor(orig, w)
            if (ov?.cancelled == true) return@mapNotNull null
            val eff = applyOverride(orig, ov)
            if (eff.day != day) return@mapNotNull null
            val times = timesOf(eff)
            Slot(
                course = eff,
                date = date,
                week = w,
                start = times.start,
                end = times.end,
                originalCourse = orig,
                overridden = ov != null,
            )
        }.sortedBy { it.start }
    }

    /** 周课表一格：显示在第 [column] 列；[course]/[week] 是原课程和它所属周次（打开详情、标记用） */
    data class WeekItem(
        val course: Course,
        val week: Int,
        val column: Int,
        val cancelled: Boolean,
        val makeup: Boolean,
        val displayCourse: Course = course,
        val overridden: Boolean = false,
    )

    /**
     * 周课表的内容（已按校历与单节临时调课处理）：
     * - 放假或临时停课的课仍画在原位，但 cancelled=true；
     * - 调休补课那天画上被替代那一天的课，makeup=true；
     * - 单节改星期/节次/教室的课画在调整后的新位置，overridden=true；
     * columns 至少是 [daysPerWeek]，周末有补课或调课时扩到 7。
     */
    data class WeekView(
        val items: List<WeekItem>,
        val columns: Int,
        val offDays: Map<Int, String>,
        val makeupDays: Map<Int, LocalDate>,
    ) {
        /** 给沿用 Course.day 排版的老代码：把补课或调课的课挪到它显示的那一列 */
        val displayCourses: List<Course> get() = items.map { if (it.displayCourse.day == it.column) it.displayCourse else it.displayCourse.copy(day = it.column) }

        fun itemFor(display: Course): WeekItem? = items.firstOrNull {
            it.column == display.day && it.displayCourse.customId == display.customId &&
                it.displayCourse.name == display.name && it.displayCourse.startSection == display.startSection &&
                it.displayCourse.endSection == display.endSection && it.displayCourse.room == display.room
        }
    }

    fun weekView(week: Int): WeekView {
        val items = mutableListOf<WeekItem>()
        val off = mutableMapOf<Int, String>()
        val makeup = mutableMapOf<Int, LocalDate>()
        val activeMakeupCols = mutableSetOf<Int>()
        for (column in 1..7) {
            val date = dateOf(week, column)
            val info = date?.let { calendar[it] }
            val source = info?.asDate
            if (source != null) {
                makeup[column] = source
                activeMakeupCols += column
                val sw = weekOf(source) ?: continue
                courses.filter { sw in it.weeks }.forEach { orig ->
                    val ov = overrideFor(orig, sw)
                    val eff = applyOverride(orig, ov)
                    if (eff.day == source.dayOfWeek.value) {
                        items += WeekItem(orig, sw, column, cancelled = ov?.cancelled == true, makeup = true, displayCourse = eff, overridden = ov != null)
                    }
                }
            } else if (info?.off == true) {
                off[column] = info.name.ifBlank { "放假" }
            }
        }
        // 正常日程 + 单节临时调课（把调整了星期的课放到新列，保留原课程供点击编辑）
        courses.filter { week in it.weeks }.forEach { orig ->
            val ov = overrideFor(orig, week)
            val eff = applyOverride(orig, ov)
            val col = eff.day
            if (col in activeMakeupCols) return@forEach
            val isOff = col in off
            items += WeekItem(
                course = orig,
                week = week,
                column = col,
                cancelled = isOff || ov?.cancelled == true,
                makeup = false,
                displayCourse = eff,
                overridden = ov != null,
            )
        }
        val used = (items.map { it.column } + makeup.keys).maxOrNull() ?: 0
        return WeekView(items, maxOf(daysPerWeek, if (used > 5) 7 else 5), off, makeup)
    }

    /** 现在正在上的课 */
    fun liveAt(t: LocalDateTime): Slot? =
        slotsOn(t.toLocalDate()).firstOrNull { !t.isBefore(it.startAt) && t.isBefore(it.endAt) }

    fun liveAt(t: Instant): Slot? = liveAt(t.schoolTime())

    fun nextAfter(t: Instant): Slot? = nextAfter(t.schoolTime())

    // 只枚举排课记录和校历提供的日期，不按周数或日期跨度逐日扫描。
    // 临时调课、同一天多个课程、补课日撞上普通课等，都只需查一次 slotsOn。
    private val candidateDates: List<LocalDate> by lazy {
        if (termMonday == null) return@lazy emptyList()
        val dates = sortedSetOf<LocalDate>()
        for (course in courses) {
            for (week in course.weeks) {
                val day = overrideFor(course, week)?.day ?: course.day
                dateOf(week, day)?.let { dates.add(it) }
            }
        }
        dates.addAll(this@Schedule.calendar.makeupDates)
        dates.toList()
    }

    /** 自 from 当天起的实际上课日，每天一组；停课、调休和单节覆盖统一由 slotsOn 处理。 */
    internal fun classDays(from: LocalDate? = null): Sequence<List<Slot>> =
        candidateDates.asSequence()
            .filter { from == null || !it.isBefore(from) }
            .map(::slotsOn)
            .filter { it.isNotEmpty() }

    internal fun nextClassDayAfter(today: LocalDate): Pair<LocalDate, List<Slot>>? =
        classDays(today.plusDays(1)).firstOrNull()?.let { it.first().date to it }

    /** 下一节尚未开始的课，包括原排课末周之后的调休补课。 */
    fun nextAfter(t: LocalDateTime): Slot? =
        classDays(t.toLocalDate()).flatMap { it.asSequence() }.firstOrNull { it.startAt.isAfter(t) }

    /** 不得翘课的理由；单节的标记优先于整门课的。没标记返回 null，标了但没写理由返回 "" */
    fun mustReason(s: Slot): String? = markFor(s.originalCourse, s.week)?.reason

    fun markFor(course: Course, week: Int): Mark? =
        mustOne[occurrenceKey(course, week)]?.let { Mark(true, it) }
            ?: mustAll[course.name]?.let { Mark(false, it) }

    /** 显示会变的下一个时刻：今天某节课的上课或下课，否则是明天零点 */
    fun nextChangeAfter(t: LocalDateTime): LocalDateTime {
        val today = slotsOn(t.toLocalDate())
        return today.flatMap { listOf(it.startAt, it.endAt) }.filter { it.isAfter(t) }.minOrNull()
            ?: t.toLocalDate().plusDays(1).atStartOfDay()
    }

    /** 一天的全部节次（节次尺用），按节号排好 */
    fun periodList(): List<Pair<Int, Period>> = orderedPeriods

    fun timesOf(course: Course): Period = course.exactTime
        ?: Period(period(course.startSection).start, period(course.endSection).end)

    fun period(n: Int): Period {
        periods[n]?.let { return it }
        if (isUsst) return FALLBACK_PERIODS[(n - 1).coerceIn(FALLBACK_PERIODS.indices)]
        // 外校未提供作息时只用于估算。常用节次按 08:00 起每小时 45 分钟显示。
        val start = LocalTime.of(8, 0).plusHours((n - 1).coerceIn(0, 15).toLong())
        return Period(start, start.plusMinutes(45))
    }

    companion object {
        // 学校接口拿不到节次时间时的兜底，和 web/app.js 的 FALLBACK_PERIODS 一样
        private val FALLBACK_PERIODS = listOf(
            "08:00" to "08:40", "08:45" to "09:25", "09:45" to "10:25", "10:30" to "11:10", "11:15" to "11:55",
            "13:00" to "13:40", "13:45" to "14:25", "14:45" to "15:25", "15:30" to "16:10", "16:15" to "16:55",
            "18:00" to "18:40", "18:45" to "19:25", "19:30" to "20:10",
        ).map { (s, e) -> Period(LocalTime.parse(s), LocalTime.parse(e)) }

        val DAY_NAMES = listOf("", "周一", "周二", "周三", "周四", "周五", "周六", "周日")

        fun occurrenceKey(course: Course, week: Int) = "${course.name}|$week|${course.day}|${course.startSection}"

        internal fun schoolOf(data: JSONObject) = if (data.has("school")) data.optString("school") else "usst"

        /** payload = { data: <课表>, must: { all, one }, custom?: [...], overrides?: {...}, notes?: {...} } */
        fun parse(payload: JSONObject, calendar: SchoolCalendar = SchoolCalendar.EMPTY): Schedule {
            val data = payload.getJSONObject("data")
            fun parseCourseObj(c: JSONObject, custom: Boolean = false): Course? {
                val day = c.optInt("day")
                val first = c.optInt("startSection")
                val last = c.optInt("endSection")
                if (day !in 1..7 || first !in 1..last || last > 48) return null
                return Course(
                    name = c.optString("name"),
                    room = c.optString("room"),
                    teacher = c.optString("teacher"),
                    day = day,
                    startSection = first,
                    endSection = last,
                    weeks = c.optJSONArray("weeks")?.let { a -> (0 until a.length()).map { a.optInt(it) }.filter { it in 1..64 }.toSet() }.orEmpty(),
                    weeksText = c.optString("weeksText"),
                    campus = c.optString("campus"),
                    credit = c.optString("credit"),
                    assessment = c.optString("assessment"),
                    classGroup = c.optString("classGroup"),
                    importedNote = c.optString("note"),
                    code = if (custom || c.isNull("code")) "" else c.optString("code").trim(),
                    customId = if (custom) c.optString("customId") else "",
                    exactTime = if (c.has("startTime") && c.has("endTime")) runCatching {
                        Period(time(c.getString("startTime")), time(c.getString("endTime"))).takeIf { it.end > it.start }
                    }.getOrNull() else null,
                    customGroup = if (custom) c.optString("group") else "",
                )
            }
            val officialCourses = data.getJSONArray("courses").objects().mapNotNull { parseCourseObj(it, false) }
            val customCourses = payload.optJSONArray("custom")?.objects()?.mapNotNull { parseCourseObj(it, true) }.orEmpty()
            val courses = officialCourses + customCourses

            val overrides = mutableMapOf<String, SessionOverride>()
            payload.optJSONObject("overrides")?.let { obj ->
                val it = obj.keys()
                while (it.hasNext()) {
                    val key = it.next()
                    val o = obj.optJSONObject(key) ?: continue
                    val ov = SessionOverride(
                        cancelled = o.optBoolean("cancelled", false),
                        room = o.optString("room"),
                        day = o.optInt("day", 0).takeIf { d -> d in 1..7 },
                        startSection = o.optInt("startSection", 0).takeIf { s -> s in 1..48 },
                        endSection = o.optInt("endSection", 0).takeIf { s -> s in 1..48 },
                        note = o.optString("note"),
                    )
                    if (!ov.isEmpty) overrides[key] = ov
                }
            }

            val notes = mutableMapOf<String, CourseNote>()
            payload.optJSONObject("notes")?.let { obj ->
                val it = obj.keys()
                while (it.hasNext()) {
                    val name = it.next()
                    val o = obj.optJSONObject(name) ?: continue
                    val n = CourseNote(
                        grading = o.optString("grading"),
                        groupCode = o.optString("groupCode"),
                        memo = o.optString("memo"),
                    )
                    if (!n.isEmpty) notes[name] = n
                }
            }

            val periods = data.optJSONArray("periods")?.objects()?.mapNotNull { p ->
                runCatching {
                    val number = p.getInt("n")
                    val start = time(p.getString("start"))
                    val end = time(p.getString("end"))
                    require(number in 1..48 && end > start)
                    number to Period(start, end)
                }.getOrNull()
            }?.toMap().orEmpty()
            val monday = data.optJSONObject("calendar")?.optString("start")?.takeIf { it.isNotEmpty() }?.let {
                runCatching { LocalDate.parse(it).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) }.getOrNull()
            }
            val must = payload.optJSONObject("must")
            val extra = data.optJSONArray("extra")?.let { array ->
                (0 until array.length()).map { array.optString(it) }.filter { it.isNotBlank() }
            }.orEmpty()
            val exams = data.optJSONArray("exams")?.objects()?.mapNotNull { e ->
                val name = e.optString("name").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                Exam(
                    name = name,
                    title = e.optString("exam"),
                    date = e.optString("date").takeIf { it.isNotEmpty() && it != "null" }?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                    start = e.optString("start").takeIf { it.isNotEmpty() && it != "null" }?.let { runCatching { time(it) }.getOrNull() },
                    end = e.optString("end").takeIf { it.isNotEmpty() && it != "null" }?.let { runCatching { time(it) }.getOrNull() },
                    room = e.optString("room"),
                    seat = e.optString("seat"),
                    campus = e.optString("campus"),
                )
            }.orEmpty()
            return Schedule(
                courses = courses,
                periods = periods,
                termMonday = monday,
                mustAll = must?.optJSONObject("all").strings(),
                mustOne = must?.optJSONObject("one").strings(),
                extra = extra,
                school = schoolOf(data),
                scheduleId = data.optString("scheduleId").takeIf { it.isNotBlank() },
                calendar = calendar,
                exams = exams,
                examsKnown = data.has("exams") && !data.isNull("exams"),
                overrides = overrides,
                courseNotes = notes,
            )
        }

        // 教务给的时间可能是 "8:00"
        private fun time(s: String): LocalTime {
            val (h, m) = s.trim().split(":").map { it.toInt() }
            return LocalTime.of(h, m)
        }

        private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

        private fun JSONObject?.strings(): Map<String, String> =
            this?.keys()?.asSequence()?.associateWith { if (isNull(it)) "" else optString(it) }.orEmpty()
    }
}
