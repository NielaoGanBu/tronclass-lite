package top.nyqking.kb

import top.nyqking.kb.ui.formatWeeksText
import top.nyqking.kb.ui.hasValidRoom

/** 两次课表之间的变化，用于“更新课表”后告诉用户哪里变了 */
object ScheduleDiff {
    data class Change(val course: String, val text: String)

    private data class Meeting(val day: Int, val start: Int, val end: Int, val index: Int)

    private fun meetings(rows: List<Schedule.Course>): Map<Meeting, Schedule.Course> =
        rows.groupBy { Triple(it.day, it.startSection, it.endSection) }.values.flatMap { group ->
            group.sortedWith(compareBy<Schedule.Course> { it.weeks.minOrNull() }.thenBy { it.classGroup })
                .mapIndexed { i, c -> Meeting(c.day, c.startSection, c.endSection, i) to c }
        }.toMap()

    fun compute(old: Schedule, new: Schedule): List<Change> {
        val changes = mutableListOf<Change>()
        val oldByName = old.courses.groupBy { it.name }
        val newByName = new.courses.groupBy { it.name }

        for (name in newByName.keys - oldByName.keys) {
            val first = newByName.getValue(name).first()
            changes += Change(name, "新增：${slotText(first)}${roomText(first)}")
        }
        for (name in oldByName.keys - newByName.keys) {
            changes += Change(name, "已从课表移除")
        }

        for (name in oldByName.keys.intersect(newByName.keys)) {
            val before = meetings(oldByName.getValue(name))
            val after = meetings(newByName.getValue(name))

            // 同一时间段：比较教室、周次、老师
            for (m in before.keys.intersect(after.keys)) {
                val a = before.getValue(m)
                val b = after.getValue(m)
                if (a.room != b.room) {
                    changes += Change(name, "${slotText(b)} 教室：${a.room.ifBlank { "未排" }} → ${b.room.ifBlank { "未排" }}")
                }
                if (a.weeks != b.weeks) {
                    changes += Change(name, "${slotText(b)} 周次：${weeks(a)} → ${weeks(b)}")
                }
                if (a.teacher != b.teacher && b.teacher.isNotBlank()) {
                    changes += Change(name, "${slotText(b)} 老师：${a.teacher.ifBlank { "未排" }} → ${b.teacher}")
                }
            }

            // 时间段变了：一一配对成“从…改到…”，多出来的算新增/取消
            val gone = (before.keys - after.keys).map { before.getValue(it) }
            val added = (after.keys - before.keys).map { after.getValue(it) }
            val pairs = minOf(gone.size, added.size)
            for (i in 0 until pairs) {
                changes += Change(name, "时间：${slotText(gone[i])} → ${slotText(added[i])}${roomText(added[i])}")
            }
            gone.drop(pairs).forEach { changes += Change(name, "取消：${slotText(it)}") }
            added.drop(pairs).forEach { changes += Change(name, "加课：${slotText(it)}${roomText(it)}") }
        }
        return changes
    }

    private fun slotText(c: Schedule.Course) =
        "${Schedule.DAY_NAMES[c.day]} ${if (c.startSection == c.endSection) "第 ${c.startSection} 节" else "${c.startSection}–${c.endSection} 节"}"

    private fun roomText(c: Schedule.Course) = if (hasValidRoom(c.room)) " · ${c.room}" else ""

    private fun weeks(c: Schedule.Course): String =
        formatWeeksText(c.weeksText).ifBlank { c.weeks.sorted().joinToString(",") }
}
