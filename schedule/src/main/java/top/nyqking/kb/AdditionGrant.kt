package top.nyqking.kb

/** 正式授权与提醒任务分离，按本人、学期和站内两个 ID 保留提交保护。 */
internal interface AdditionLedger {
    fun problem(scope: SelectionScope, target: WatchTarget): WatchBlock?
    fun reserve(scope: SelectionScope, target: WatchTarget)
    fun verified(scope: SelectionScope, target: WatchTarget)
}

/** 本地保守查重。未知时段拒绝加选，周次不明确时按可能重叠处理，仍须通过校方冲突预检。 */
internal object AdditionSafety {
    private val period = Regex("""(?:星期|周)([一二三四五六日天])\s*第?\s*([0-9]{1,2}(?:\s*[-–—~至,，、]\s*[0-9]{1,2})*)\s*节""")
    private val range = Regex("""[-–—~至]""")
    private val separator = Regex("""[,，、]""")

    fun slots(time: String): Set<Pair<Int, Int>> {
        val found = period.findAll(time).toList()
        if (found.isEmpty() || period.replace(time, "").let { remainder ->
                Regex("""(?:星期|周)[一二三四五六日天]|节|待定|未排""").containsMatchIn(remainder)
            }) throw WatchFailure(WatchBlock.DATA)
        return buildSet {
            for (match in found) {
                val day = "一二三四五六日".indexOf(match.groupValues[1].replace("天", "日")) + 1
                for (span in match.groupValues[2].split(separator)) {
                    val parts = span.split(range).map { it.trim().toInt() }
                    require(parts.size in 1..2 && parts.first() in 1..13 && parts.last() in parts.first()..13)
                    for (section in parts.first()..parts.last()) add(day to section)
                }
            }
        }
    }

    fun roster(rows: List<ChosenSection>?): Set<ChosenSection> {
        if (rows == null || rows.isEmpty() || rows.any { it.section.isBlank() || it.course.isBlank() ||
                it.credits == null || it.time.isBlank() } || rows.distinctBy { it.section }.size != rows.size)
            throw WatchFailure(WatchBlock.ROSTER)
        return rows.toSet()
    }

    fun verify(targets: List<OfficialSection>, chosen: Set<ChosenSection>) {
        if (targets.any { it.target.course.credits == null } ||
            targets.sumOf { it.target.course.credits!!.toLong() } + chosen.sumOf { it.credits!!.toLong() } > SelectionCredits.LIMIT)
            throw WatchFailure(WatchBlock.CREDIT)
        val occupied = chosen.flatMap { slots(it.time) }.toMutableSet()
        for (item in targets) {
            if (chosen.any { it.course == item.target.kchId || it.section == item.target.jxbId ||
                    it.code.isNotBlank() && it.code == item.target.course.code } ||
                slots(item.time).any { !occupied.add(it) }) throw WatchFailure(WatchBlock.CONFLICT)
        }
    }
}

internal class AdditionGrant private constructor(val task: VacancyGrant, val baseline: Set<ChosenSection>) {
    val scope get() = task.snapshot.scope

    companion object {
        fun reason(snapshot: SelectionSnapshot, item: OfficialSection): String? {
            val course = snapshot.courses.singleOrNull { it.id == item.target.kchId }
            return when {
                item.target.category != "10" -> "仅支持通识综合素养单班"
                course == null || !SelectionControls.ordinary(course, item) -> "未核实普通单班、课程类别或学分"
                course.request?.isPost != true || !course.request.explicitTerm || item.request?.isPost != true ->
                    "目录或教学班查询条件不完整"
                snapshot.chosenRequest?.fullRosterQuery != true || snapshot.chosen.isNullOrEmpty() ->
                    "请先在官网展开完整已选列表"
                snapshot.controls["xklc"] !in setOf("1", "01") || snapshot.controls["zyh_id"].isNullOrBlank() ||
                    snapshot.grade.isBlank() -> "未核实第一轮、年级或专业"
                else -> null
            }
        }

        fun authorize(task: VacancyGrant, approved: Set<String>): AdditionGrant {
            require(task.items.map { it.target.jxbId }.toSet() == approved)
            return AdditionGrant(task, validate(task))
        }

        fun validate(task: VacancyGrant): Set<ChosenSection> {
            require(task.items.all { reason(task.snapshot, it) == null })
            require(task.items.distinctBy { it.target.kchId }.size == task.items.size)
            require(task.items.distinctBy { it.target.course.code }.size == task.items.size)
            val chosen = AdditionSafety.roster(task.snapshot.chosen)
            AdditionSafety.verify(task.items, chosen)
            return chosen
        }
    }
}
