package top.nyqking.kb

import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CancellationException

/** 本人正常加选的单次事务，调用方持有 CampusSession 的教务锁。从不发送退选或换班。 */
internal class OfficialAddition(
    private val grant: AdditionGrant, private val ledger: AdditionLedger,
    private val now: () -> Instant = Instant::now,
) {
    private var expected = grant.baseline

    /** 每轮只看一个明确授权过的教学班，满员仅查询页面与详情。 */
    fun inspect(
        portal: UsstPortal, student: String, item: OfficialSection, valid: () -> Boolean,
        locked: (SeatCount) -> Unit,
    ): VacancyResult {
        require(item in grant.task.items)
        val target = item.target
        val scope = grant.scope
        val same = portal.selectionGuard()
        fun current() {
            if (!valid()) throw CancellationException("授权已撤销")
            same()
            if (!grant.task.open(now())) throw WatchFailure(WatchBlock.WINDOW)
        }
        current()
        ledger.problem(scope, target)?.let { throw WatchFailure(it) }
        val raw = portal.selectionPage()
        val page = SelectionControls.verifiedPage(raw, grant.task.grade, student)
        val server = Instant.ofEpochMilli(raw.serverMillis)
        fun fresh() {
            current()
            if (!grant.task.open(server) || Duration.between(server, now()).abs() > Duration.ofSeconds(30))
                throw WatchFailure(WatchBlock.WINDOW)
        }
        fresh()
        val token = page.getValue("csrftoken")
        val snapshot = grant.task.snapshot
        require(snapshot.controls["zyh_id"] == page["zyh_id"] && snapshot.controls["xklc"] == page["xklc"])
        val detailRequest = checkNotNull(item.request)
        val detail = detailRequest.read(portal, token)
        val row = detail.asJsonArray.map { it.asJsonObject }.single { it.text("jxb_id") == target.jxbId }
        require(row.text("kch_id") == target.kchId)
        SelectionControls.noInteraction(row)
        val courses = snapshot.courses.associateBy { it.id }
        val latest = SelectionReads.classes(detail, detailRequest, courses, target.category)
            .single { it.target.jxbId == target.jxbId }
        require(latest == item.copy(seats = latest.seats))
        val seats = checkNotNull(latest.seats)
        if (seats.remaining == 0) return VacancyResult(seats, WatchOutcome.FULL)

        // 只从这次校方返回的详情取提交标识，不在快照、通知或磁盘中保存。
        val submission = row.text("do_jxb_id")
        require(submission.matches(Regex("""[a-zA-Z0-9_./+=:-]{1,4096}""")))
        val course = courses.getValue(target.kchId)
        val catalogRequest = checkNotNull(course.request)
        fresh()
        val catalog = catalogRequest.read(portal, token).asJsonObject
        require(catalog.has("flag") && catalog["flag"].isJsonPrimitive &&
            catalog["flag"].asString in setOf("1", "true"))
        SelectionControls.noInteraction(catalog)
        val entry = catalog.getAsJsonArray("tmpList").map { it.asJsonObject }.single { it.text("kch_id") == target.kchId }
        SelectionControls.noInteraction(entry)
        require(SelectionReads.course(entry, catalogRequest) == course)
        fresh()
        val category = snapshot.display?.display(portal, token).orEmpty()
        if (snapshot.display != null) {
            require(category.isNotEmpty())
            for (key in listOf("xh", "xkxnm", "xkxqm", "iskxk", "xklc", "njdm_id", "zyh_id", "csrftoken")) {
                require(key !in category || category[key] == page[key])
            }
        }
        val controls = SelectionControls.controls(page + category, course, latest, snapshot)
        val chosen = checkNotNull(snapshot.chosenRequest)
        fun roster(): Set<ChosenSection> {
            current()
            val list = chosen.read(portal, token)
            return AdditionSafety.roster(SelectionReads.chosen(list))
        }

        val before = roster()
        if (before != expected) throw WatchFailure(WatchBlock.ROSTER)
        AdditionSafety.verify(listOf(item), before)
        val common = mapOf("jxb_ids" to submission, "xkxnm" to page.getValue("xkxnm"),
            "xkxqm" to page.getValue("xkxqm"), "kch_id" to target.kchId, "csrftoken" to token)
        fresh()
        SelectionControls.precheck(portal.read(SelectionPost.TITLE, common + mapOf(
            "bj" to "2", "njdm_id" to controls.getValue("njdm_id"), "zyh_id" to controls.getValue("zyh_id"),
            "kklxdm" to controls.getValue("kklxdm"),
        )))
        fresh()
        SelectionControls.precheck(portal.read(SelectionPost.CONFLICT,
            common + ("sfyxsksjct" to controls.getValue("sfyxsksjct"))))
        val limited = listOf("rlkz", "cdrlkz", "rlzlkz").any { controls[it] == "1" }
        val form = common + controls.filterKeys { it in SelectionControls.submitKeys } + mapOf(
            "kcmc" to course.name, "qz" to "0", "jcxx_id" to "", "sxbj" to if (limited) "1" else "0",
        )
        fresh()
        ledger.reserve(scope, target)
        locked(seats)
        fresh()
        val accepted = try {
            val response = portal.submitSelection(form, ::fresh)
            receipt(response)
        } catch (e: CancellationException) {
            throw e
        } catch (e: UsstPortal.SignInRequired) {
            throw WatchFailure(WatchBlock.SESSION)
        } catch (e: UsstPortal.HttpFailure) {
            if (e.status == 429) throw WatchFailure(WatchBlock.LIMIT)
            false
        } catch (e: WatchFailure) {
            throw e
        } catch (_: Exception) {
            false
        }

        // 不确定回执仅在会话仍有效时读一次已选，不重发、不补偿、不自动撤销。
        val after = roster()
        val added = (after - before).singleOrNull()
        if (after.size != before.size + 1 || !after.containsAll(before) || added == null ||
            added.course != target.kchId || added.section != target.jxbId ||
            added.credits != target.course.credits || added.time != item.time ||
            (added.code.isNotEmpty() && added.code != target.course.code))
            throw WatchFailure(WatchBlock.UNKNOWN)
        current()
        if (!accepted) throw WatchFailure(WatchBlock.UNKNOWN)
        ledger.verified(scope, target)
        expected = after
        return VacancyResult(seats, WatchOutcome.ADDED)
    }

    private fun receipt(response: UsstPortal.Response): Boolean {
        val text = response.body
        if (text.trimStart().startsWith("<") || Regex("(?i)captcha|验证码|人机验证|安全验证|风控").containsMatchIn(text))
            throw WatchFailure(WatchBlock.CHALLENGE)
        if (Regex("请求过快|操作频繁|请求频繁|限流").containsMatchIn(text)) throw WatchFailure(WatchBlock.LIMIT)
        if (response.status != 200 || response.contentType?.substringBefore(';')?.trim()?.lowercase() != "application/json")
            return false
        val reply = SelectionReads.json(text).asJsonObject
        return reply.text("flag") == "1" && reply.entrySet().all { (key, value) ->
            key == "flag" || (key in setOf("msg", "message") && (value.isJsonNull ||
                value.isJsonPrimitive && value.asString.trim() in setOf("", "选课成功", "选课成功！", "选课成功!")))
        }
    }
}
