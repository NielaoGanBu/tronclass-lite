package top.nyqking.tronclasslite.data

/** Shared by foreground refreshes, partial merges and the optional background poller. */
internal class RollcallAlerts {
    private val seen = mutableSetOf<Long>()

    fun observe(items: List<RollcallItem>, baselineOnly: Boolean = false): List<RollcallItem> =
        items.filter { item ->
            item.id > 0 && Fmt.attendanceBucket(item) == Fmt.AttendanceBucket.IN_PROGRESS &&
                item.studentStatus.lowercase() in pending && seen.add(item.id) && !baselineOnly
        }

    private val pending = setOf("", "absent", "not_attended", "in_progress", "unknown")
}
