package top.nyqking.kb

import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** One device-local day. A class spanning local midnight belongs to both days. */
internal data class TodayDay(
    val date: LocalDate,
    val slots: List<Schedule.Slot>,
    val exams: List<Schedule.Exam>,
)

internal fun todayWeek(schedule: Schedule, today: LocalDate, zone: ZoneId): List<TodayDay> {
    val monday = today.with(DayOfWeek.MONDAY)
    return List(7) { index ->
        val date = monday.plusDays(index.toLong())
        val from = date.atStartOfDay(zone).toInstant()
        val until = date.plusDays(1).atStartOfDay(zone).toInstant()
        val exams = schedule.exams.filter { exam ->
            val start = exam.startInstant ?: return@filter false
            start < until && (start >= from || (exam.endInstant ?: start) > from)
        }
        TodayDay(date, schedule.slotsBetween(from, until), exams)
    }
}

internal sealed interface TimelineRow {
    sealed class Event(val start: Instant, val end: Instant) : TimelineRow {
        class Class(val slot: Schedule.Slot) : Event(slot.startInstant, slot.endInstant)
        class Exam(val exam: Schedule.Exam) : Event(
            requireNotNull(exam.startInstant), requireNotNull(exam.endInstant),
        )
        class Personal(val item: AgendaItem, start: Instant, end: Instant) : Event(start, end)
    }

    data class Gap(val start: Instant, val end: Instant) : TimelineRow {
        val label: String get() {
            val minutes = Duration.between(start, end).toMinutes()
            return when {
                minutes < 60 -> "${minutes}m"
                minutes % 60 == 0L -> "${minutes / 60}h"
                else -> "${minutes / 60}h ${minutes % 60}m"
            }
        }
    }

    data object Now : TimelineRow
}

internal fun todayTimeline(day: TodayDay, agenda: List<AgendaItem>, now: ZonedDateTime): List<TimelineRow> {
    val events = buildList {
        day.slots.forEach { add(TimelineRow.Event.Class(it)) }
        day.exams.forEach { add(TimelineRow.Event.Exam(it)) }
        // Recurrences use the selected occurrence's local date, retaining the original item for editing.
        for ((date, item) in Agenda.inRange(agenda, day.date, day.date)) {
            val start = date.atTime(item.start).atZone(now.zone).toInstant()
            val end = item.end?.takeIf { item.kind == AgendaItem.Kind.EVENT }
                ?.let { date.atTime(it).atZone(now.zone).toInstant() } ?: start
            add(TimelineRow.Event.Personal(item, start, maxOf(start, end)))
        }
    }.sortedBy { it.start }

    return buildList {
        var pendingNow = day.date == now.toLocalDate()
        var busyUntil: Instant? = null
        fun markBefore(time: Instant) {
            if (pendingNow && now.toInstant() < time) {
                add(TimelineRow.Now)
                pendingNow = false
            }
        }
        for (event in events) {
            // Track the union of overlapping intervals, including deadlines inside a longer class.
            val end = busyUntil
            if (end != null && Duration.between(end, event.start).toMinutes() >= 30) {
                markBefore(end)
                add(TimelineRow.Gap(end, event.start))
            }
            markBefore(event.start)
            add(event)
            busyUntil = maxOf(end ?: event.start, event.end)
        }
        if (pendingNow) add(TimelineRow.Now)
    }
}

internal fun nextExamOutsideDay(schedule: Schedule, day: TodayDay, now: ZonedDateTime): Schedule.Exam? =
    schedule.upcomingExams(now.toInstant()).firstOrNull { exam ->
        val date = exam.startInstant?.atZone(now.zone)?.toLocalDate() ?: return@firstOrNull false
        exam !in day.exams && date <= now.toLocalDate().plusDays(21)
    }
