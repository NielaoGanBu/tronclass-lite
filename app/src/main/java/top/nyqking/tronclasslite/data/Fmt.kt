package top.nyqking.tronclasslite.data

import android.text.Html
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

object Fmt {
    private val SHANGHAI = ZoneId.of("Asia/Shanghai")
    private val TIME_FMT = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA)
    private val DATE_TIME_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.CHINA)
    private val FULL_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.CHINA)

    data class Remaining(
        val text: String,
        val urgent: Boolean,
        val overdue: Boolean,
    )

    fun parseInstant(iso: String?): Instant? {
        if (iso.isNullOrBlank()) return null
        return runCatching { Instant.parse(iso) }.getOrNull()
    }

    fun shanghaiToday(): String =
        LocalDate.now(SHANGHAI).format(DateTimeFormatter.ISO_LOCAL_DATE)

    fun shortDateTime(iso: String?): String {
        val ins = parseInstant(iso) ?: return ""
        val zdt = ins.atZone(SHANGHAI)
        val today = LocalDate.now(SHANGHAI)
        return when (zdt.toLocalDate()) {
            today -> "今天 ${zdt.format(TIME_FMT)}"
            today.plusDays(1) -> "明天 ${zdt.format(TIME_FMT)}"
            today.minusDays(1) -> "昨天 ${zdt.format(TIME_FMT)}"
            else -> zdt.format(DATE_TIME_FMT)
        }
    }

    fun fullDateTime(iso: String?): String {
        val ins = parseInstant(iso) ?: return ""
        return ins.atZone(SHANGHAI).format(FULL_FMT)
    }

    fun remaining(iso: String?): Remaining? {
        val ins = parseInstant(iso) ?: return null
        val diffMs = ins.toEpochMilli() - System.currentTimeMillis()
        val overdue = diffMs < 0
        val absMin = abs(diffMs) / 60_000
        val hours = absMin / 60
        val days = hours / 24
        val text = when {
            overdue && days >= 1 -> "已逾期 ${days}天"
            overdue && hours >= 1 -> "已逾期 ${hours}小时"
            overdue -> "已逾期 ${absMin.coerceAtLeast(1)}分钟"
            days >= 2 -> "剩余 ${days}天"
            hours >= 24 -> "剩余 ${days}天${hours % 24}小时"
            hours >= 1 -> "剩余 ${hours}小时${absMin % 60}分"
            else -> "剩余 ${absMin.coerceAtLeast(1)}分钟"
        }
        val urgent = !overdue && diffMs <= 24 * 3600_000L
        return Remaining(text = text, urgent = urgent, overdue = overdue)
    }

    fun fileSize(bytes: Long): String = when {
        bytes <= 0L -> "未知大小"
        bytes < 1024L -> "${bytes} B"
        bytes < 1024L * 1024L -> "${"%.1f".format(bytes / 1024.0)} KB"
        bytes < 1024L * 1024L * 1024L -> "${"%.1f".format(bytes / (1024.0 * 1024.0))} MB"
        else -> "${"%.2f".format(bytes / (1024.0 * 1024.0 * 1024.0))} GB"
    }

    sealed interface RichBlock {
        data class Text(val text: String) : RichBlock
        data class Image(val url: String) : RichBlock
    }

    private val IMG_TAG_REGEX = Regex("""<img\b[^>]*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val IMG_SRC_REGEX = Regex("""\bsrc\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""", RegexOption.IGNORE_CASE)

    fun hasInlineImages(html: String?): Boolean =
        html?.contains("<img", ignoreCase = true) == true

    fun stripHtml(html: String?): String {
        if (html.isNullOrBlank()) return ""
        return Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT)
            .toString()
            .replace("\uFFFC", "")
            .replace("\u00A0", " ")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    fun stripHtmlExcerpt(html: String?): String {
        if (html.isNullOrBlank()) return ""
        return Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT)
            .toString()
            .replace("\uFFFC", "[图片]")
            .replace("\u00A0", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun parseRichBlocks(html: String?, baseUrl: String): List<RichBlock> {
        if (html.isNullOrBlank()) return emptyList()
        val blocks = mutableListOf<RichBlock>()
        val normalizedBase = baseUrl.trimEnd('/')
        var cursor = 0

        for (match in IMG_TAG_REGEX.findAll(html)) {
            if (match.range.first > cursor) {
                val sliceText = stripHtml(html.substring(cursor, match.range.first))
                if (sliceText.isNotBlank()) blocks.add(RichBlock.Text(sliceText))
            }
            val srcMatch = IMG_SRC_REGEX.find(match.value)
            val rawSrc = srcMatch?.let { m ->
                m.groupValues[1].ifEmpty { m.groupValues[2].ifEmpty { m.groupValues[3] } }
            }?.replace("&amp;", "&")?.trim()
            if (!rawSrc.isNullOrBlank()) {
                val url = when {
                    rawSrc.startsWith("data:image", ignoreCase = true) -> rawSrc
                    rawSrc.startsWith("http://", ignoreCase = true) || rawSrc.startsWith("https://", ignoreCase = true) -> rawSrc
                    rawSrc.startsWith("//") -> "https:$rawSrc"
                    rawSrc.startsWith("/") -> "$normalizedBase$rawSrc"
                    else -> "$normalizedBase/$rawSrc"
                }
                blocks.add(RichBlock.Image(url))
            }
            cursor = match.range.last + 1
        }
        if (cursor < html.length) {
            val tailText = stripHtml(html.substring(cursor))
            if (tailText.isNotBlank()) blocks.add(RichBlock.Text(tailText))
        }
        return blocks
    }

    fun textToHtmlParagraphs(text: String): String {
        val trimmed = text.trim()
        if (trimmed.isBlank()) return ""
        return trimmed.lines().joinToString("") { line ->
            val escaped = line
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
            "<p>${escaped.ifBlank { "<br>" }}</p>"
        }
    }

    fun shortCourseName(raw: String): String =
        raw.replace(Regex("\\s*\\(\\d{4}-\\d{4}-\\d\\)-[\\w-]+$"), "").trim().ifBlank { raw }

    fun activityTypeLabel(type: String): String = when (type) {
        "homework" -> "作业"
        "material" -> "课件"
        "exam" -> "测验"
        "forum" -> "讨论"
        "online_video" -> "视频"
        "questionnaire" -> "问卷"
        "page" -> "页面"
        "web_link" -> "链接"
        else -> "活动"
    }

    fun examKindLabel(kind: String): String = when (kind) {
        "classroom_exam" -> "随堂测试"
        else -> "在线测验"
    }

    fun interactionTypeLabel(type: String): String = when (type.lowercase()) {
        "vote" -> "课堂投票"
        "ask_question", "question" -> "课堂提问"
        "race_answer" -> "课堂抢答"
        "select_student" -> "随机选人"
        "danmu" -> "弹幕互动"
        "classroom_exam" -> "随堂测试"
        "feedback" -> "教学反馈"
        else -> "课堂互动"
    }

    fun interactionStatusLabel(status: String): String = when (status.lowercase()) {
        "start", "in_progress", "ongoing" -> "进行中"
        "finish", "finished", "ended", "closed" -> "已结束"
        "not_start", "pending" -> "未开始"
        else -> status.ifBlank { "互动" }
    }

    fun rollcallKindLabel(kind: RollcallKind): String = when (kind) {
        RollcallKind.NUMBER -> "数字点名"
        RollcallKind.QR -> "二维码点名"
        RollcallKind.SELF_REGISTRATION -> "自主点名"
        RollcallKind.RADAR -> "雷达点名"
        RollcallKind.MANUAL -> "老师点名"
        RollcallKind.UNKNOWN -> "课堂点名"
    }

    enum class AttendanceBucket {
        ON_CALL,
        LATE,
        LEAVE,
        ABSENT,
        IN_PROGRESS,
        OTHER,
    }

    fun attendanceBucket(item: RollcallItem): AttendanceBucket {
        val raw = item.status.lowercase()
        val stu = item.studentStatus.lowercase()
        val sess = item.sessionStatus.lowercase()

        if (raw == "in_progress" || (sess == "in_progress" && stu != "on_call" && (raw.isBlank() || raw == "absent" || raw == "in_progress"))) {
            return AttendanceBucket.IN_PROGRESS
        }
        return when (raw) {
            "on_call_arrive_late", "on_call_leave_early", "on_call_arrive_late_leave_early", "late" -> AttendanceBucket.LATE
            "on_call_fine", "on_call", "attended" -> AttendanceBucket.ON_CALL
            "on_leave", "leave",
            "on_personal_leave", "personal_leave",
            "on_sick_leave", "sick_leave",
            "on_public_leave", "public_leave",
            "on_physiological_leave", "physiological_leave",
            "on_funeral_leave", "funeral_leave",
            "on_mental_health_leave", "mental_health_leave" -> AttendanceBucket.LEAVE
            "absent", "not_attended" -> AttendanceBucket.ABSENT
            else -> when (stu) {
                "on_call" -> AttendanceBucket.ON_CALL
                "on_leave" -> AttendanceBucket.LEAVE
                "absent" -> AttendanceBucket.ABSENT
                else -> AttendanceBucket.OTHER
            }
        }
    }

    fun rollcallStatusLabel(status: String, detail: String = ""): String {
        val label = when (status.lowercase()) {
            "on_call", "on_call_fine", "attended" -> "已签到"
            "on_call_arrive_late", "late" -> "迟到"
            "on_call_leave_early" -> "早退"
            "on_call_arrive_late_leave_early" -> "迟到且早退"
            "absent", "not_attended" -> "缺勤"
            "on_personal_leave", "personal_leave" -> "事假"
            "on_sick_leave", "sick_leave" -> "病假"
            "on_public_leave", "public_leave" -> "公假"
            "on_physiological_leave", "physiological_leave" -> "生理假"
            "on_funeral_leave", "funeral_leave" -> "丧假"
            "on_mental_health_leave", "mental_health_leave" -> "心理假"
            "leave", "on_leave" -> "请假"
            "in_progress" -> "进行中"
            "finished" -> "已结束"
            "other" -> "其他"
            else -> status.ifBlank { "未知" }
        }
        return if (detail.isNotBlank() && label != detail) detail else label
    }

    fun explainRollcallError(status: Int, code: String?, serverMsg: String?): String {
        val map = mapOf(
            "wrong_number_code" to "数字口令不正确",
            "NUMBER_ROLLCALL_WRONG_NUMBER_CODE" to "数字口令不正确",
            "ROLLCALL_RADAR_OUT_OF_SCOPE" to "不在雷达点名范围内，请靠近教室后重试",
            "RADAR_ROLLCALL_POSITION_INVALID" to "定位信息无效，请重新获取定位后再试",
            "ROLLCALL_BEACON_NONCE_INVALID" to "教室蓝牙信号已失效，请重新接收广播后再试",
            "RADAR_SIGNAL_INVALID_NO_SIGNAL" to "未携带教室蓝牙信号，本场需要靠近教室蓝牙设备签到",
            "RADAR_SIGNAL_INVALID_TIMESTAMP" to "教室蓝牙信号时间戳无效，请检查手机时间后重试",
            "RADAR_DEVICE_ID_INVALID" to "设备标识无效，请重启应用后再试",
            "rollcall_already_closed" to "点名已经结束了",
            "QR_ROLLCALL_ALREADY_CLOSED" to "二维码点名已结束",
            "not_found_qr_rollcall" to "找不到这场点名",
            "QR_ROLLCALL_NOT_FOUND" to "找不到这场点名",
            "no_request_data" to "缺少签到参数",
            "QR_ROLLCALL_NO_REQUEST_DATA" to "缺少二维码数据",
            "rollcall_device_already_in_use" to "这台设备已替其他同学签过到",
            "ROLLCALL_DEVICE_ALREADY_IN_USE" to "这台设备已替其他同学签过到",
            "rollcall_unknown_student" to "你不在该课程名单中",
            "QR_ROLLCALL_UNKNOWN_STUDENT" to "你不在该课程名单中",
            "QR_ROLLCALL_INVALID_QR_CREATE_TIME" to "二维码生成时间无效",
            "QR_ROLLCALL_INVALID_CREATE_TIME_HASH" to "二维码校验失败或已失效",
            "QR_ROLLCALL_CODE_EXPIRED" to "二维码已过期，请重新扫码",
            "rollcall_not_attended" to "未到签到范围",
            "invalid_ip_address" to "当前网络 IP 不在允许范围",
        )
        if (!code.isNullOrBlank() && map.containsKey(code)) return map[code]!!
        if (status == 403) return if (serverMsg == "未开启此项服务") "老师未开启该签到方式" else (serverMsg ?: "没有权限")
        if (status == 404) return "点名不存在或已结束"
        if (!serverMsg.isNullOrBlank() && serverMsg.length < 60) return serverMsg
        return "签到失败（HTTP $status）"
    }
}
