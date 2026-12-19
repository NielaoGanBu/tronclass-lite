package top.nyqking.tronclasslite.data

import java.security.MessageDigest

internal fun accountKey(site: String, userId: Long): String {
    require(userId > 0)
    return MessageDigest.getInstance("SHA-256").digest("$site|$userId".toByteArray()).toHexString()
}

internal data class CourseDisplay(
    val pinned: Set<Long> = emptySet(),
    val hidden: Set<Long> = emptySet(),
) {
    // 隐藏不改变置顶偏好。恢复后按原有优先级、服务器顺序显示。
    fun arrange(courses: List<Course>): Pair<List<Course>, List<Course>> {
        val (concealed, visible) = courses.partition { it.id in hidden }
        return visible.sortedByDescending { it.id in pinned } to concealed
    }

    fun togglePin(id: Long) = copy(pinned = pinned.toggle(id))
    fun toggleHidden(id: Long) = copy(hidden = hidden.toggle(id))
    private fun Set<Long>.toggle(id: Long) = if (id in this) this - id else this + id
}

internal data class BulletinHistory(
    val recent: List<Long> = emptyList(),
    val through: Map<Long, Long> = emptyMap(),
) {
    operator fun contains(item: BulletinItem) =
        item.id in recent || item.id <= (through[item.courseId] ?: 0L)
}

internal class AccountPreferences(
    val key: String,
    private val read: (String) -> String?,
    private val write: (String, String) -> Unit,
) {
    private fun ids(name: String) = read("$name.$key").orEmpty().splitToSequence(',')
        .mapNotNull(String::toLongOrNull).filter { it > 0 }.toSet()

    // 按最近阅读顺序保存，重复打开也刷新顺序。StringSet 无法保存访问顺序。
    fun readBulletins() = ids("bulletins").take(500)

    fun markRead(current: List<Long>, opened: List<Long>): List<Long> {
        val next = (opened.asSequence() + current.asSequence()).filter { it > 0 }.distinct().take(500).toList()
        if (next != current) write("bulletins.$key", next.joinToString(","))
        return next
    }

    fun history(): BulletinHistory {
        val through = buildMap {
            read("bulletinThrough.$key").orEmpty().splitToSequence(',').forEach { entry ->
                val course = entry.substringBefore(':', "").toLongOrNull() ?: return@forEach
                val last = entry.substringAfter(':', "").toLongOrNull() ?: return@forEach
                if (course > 0 && last > 0) put(course, last)
            }
        }
        return BulletinHistory(readBulletins(), through)
    }

    // The API returns the entire course feed. Keep a per-course high-water mark, independent
    // of the 500 individually opened items, so bulk reads never evict another course's history.
    fun markCourseRead(current: BulletinHistory, courseId: Long, items: List<BulletinItem>): BulletinHistory {
        if (courseId <= 0) return current
        val last = items.asSequence().filter { it.courseId == courseId }.maxOfOrNull { it.id } ?: return current
        if (last <= (current.through[courseId] ?: 0L)) return current
        val through = current.through + (courseId to last)
        write("bulletinThrough.$key", through.entries.joinToString(",") { "${it.key}:${it.value}" })
        return current.copy(through = through)
    }

    fun sectionOrder() = read("sectionOrder.$key").orEmpty().split(',')

    fun saveSectionOrder(ids: List<String>) = write("sectionOrder.$key", ids.joinToString(","))

    fun courses() = CourseDisplay(ids("pinned"), ids("hidden"))

    fun save(display: CourseDisplay) {
        write("pinned.$key", display.pinned.joinToString(","))
        write("hidden.$key", display.hidden.joinToString(","))
    }
}
