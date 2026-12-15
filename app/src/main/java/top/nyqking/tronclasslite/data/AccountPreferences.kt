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

    fun courses() = CourseDisplay(ids("pinned"), ids("hidden"))

    fun save(display: CourseDisplay) {
        write("pinned.$key", display.pinned.joinToString(","))
        write("hidden.$key", display.hidden.joinToString(","))
    }
}
