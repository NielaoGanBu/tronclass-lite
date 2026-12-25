package top.nyqking.kb

import java.io.IOException
import java.util.concurrent.CancellationException

/**
 * 教务官网里本人已选的教学班，只读。查询条件与官网选课页（zzxkYzbChoosedZy.js）一致：
 * 固定目标学年学期，其余取自当前选课页的隐藏字段。官网未开放选课时缺少这些字段，只按学期查询。
 */
internal class OfficialRoster(val chosen: List<ChosenSection>, val open: Boolean) {
    /** 同一门课可能有多个志愿，学分只计一次。有课程缺少学分时不给出合计。 */
    val credits: Int? = chosen.distinctBy { it.course.ifBlank { it.section } }.map { it.credits }
        .takeIf { list -> list.none { it == null } }?.sumOf { it ?: 0 }

    /** 读取失败的位置和原因。诊断码不含学号、Cookie 或返回内容。 */
    class Failure(step: String, error: Exception) : Exception(error) {
        val needsLogin = error is UsstPortal.SignInRequired
        private val reason = when (error) {
            is UsstPortal.SignInRequired -> "LOGIN"
            is UsstPortal.HttpFailure -> "HTTP${error.status}"
            is IOException -> "NET"
            is ScheduleApi.Rejected -> "ACCOUNT"
            is WatchFailure -> error.block.name
            else -> "DATA"
        }
        val code = "XK-$step-$reason"
        val text = when {
            needsLogin -> "教务登录已失效，请重新登录学校账号。"
            error is ScheduleApi.Rejected -> error.message ?: "教务账号与本机账号不一致。"
            error is UsstPortal.HttpFailure && error.status == 429 -> "教务限制了查询频率，请稍后再试。"
            error is UsstPortal.HttpFailure -> "教务服务暂时不可用，请稍后再试。"
            error is IOException -> "暂时连不上教务系统，请检查网络后重试。"
            else -> "官网没有返回可识别的已选列表，请到官网查看。"
        }
    }

    companion object {
        const val PATH = "/jwglxt/xsxk/zzxkyzb_cxZzxkYzbChoosedDisplay.html?gnmkdm=N253512"
        private val filters = mapOf("jg_id" to "jg_id_1", "zyh_id" to "zyh_id", "njdm_id" to "njdm_id", "zyfx_id" to "zyfx_id",
            "bh_id" to "bh_id", "xz" to "xz", "ccdm" to "ccdm", "xqh_id" to "xqh_id", "xkly" to "xkly")
        // 官网脚本在加载时用 first* 填充这两个字段。
        private val initial = mapOf("zyh_id" to "firstZyhId", "njdm_id" to "firstNjdmId")
        private val term = mapOf("xkxnm" to "2026", "xkxqm" to "12")

        inline fun <T> step(name: String, action: () -> T): T = try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Failure) {
            throw e
        } catch (e: Exception) {
            throw Failure(name, e)
        }

        internal fun form(page: Map<String, String>): Map<String, String> {
            // 页面属于其他学期时，其专业和批次字段不能用于目标学期。
            if (term.any { (key, value) -> page[key] != value }) return term
            return filters.mapNotNull { (key, id) ->
                (initial[key]?.let(page::get)?.takeIf(String::isNotBlank) ?: page[id])?.let { key to it }
            }.toMap() + term
        }

        fun read(portal: UsstPortal): OfficialRoster {
            val page = step("PAGE") { SelectionControls.hidden(portal.selectionPage().body) }
            val rows = step("LIST") {
                val body = portal.read(PATH, form(page)).trim()
                // 官网脚本把 null 当作没有已选，"0" 表示拒绝访问。
                when (body) {
                    "null" -> emptyList()
                    "0", "\"0\"" -> throw WatchFailure(WatchBlock.PERMISSION)
                    else -> SelectionReads.chosen(SelectionReads.json(body))
                }
            }
            return OfficialRoster(rows, term.all { (key, value) -> page[key] == value } && page["iskxk"] == "1")
        }
    }
}
