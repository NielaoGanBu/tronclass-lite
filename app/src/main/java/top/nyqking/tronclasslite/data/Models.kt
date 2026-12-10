package top.nyqking.tronclasslite.data

import com.google.gson.JsonElement

data class UserInfo(
    val id: Long = 0L,
    val name: String = "",
)

data class Semester(
    val id: Long = 0L,
    val name: String = "",
    val isActive: Boolean = false,
)

data class Course(
    val id: Long = 0L,
    val name: String = "",
    val fullName: String = "",
    val code: String = "",
    val department: String = "",
    val instructors: List<String> = emptyList(),
    val semesterId: Long? = null,
)

data class Module(
    val id: Long = 0L,
    val name: String = "",
    val sort: Int = 0,
    val isHidden: Boolean = false,
)

data class UploadFile(
    val id: Long = 0L,
    val referenceId: Long? = null,
    val name: String = "附件",
    val size: Long = 0L,
    val type: String = "",
    val allowDownload: Boolean = true,
    val key: String = "",
    val source: String = "",
)

data class ActivityItem(
    val id: Long = 0L,
    val courseId: Long = 0L,
    val courseName: String = "",
    val moduleId: Long? = null,
    val type: String = "",
    val title: String = "",
    val description: String = "",
    val deadline: String? = null,
    val isClosed: Boolean = false,
    val isLocked: Boolean = false,
    val submitByGroup: Boolean = false,
    val mode: String = "normal",
    val allowRetract: Boolean = false,
    val nonSubmitTimes: Boolean = true,
    val submitTimes: Int = 0,
    val userSubmitCount: Int = 0,
    val isResubmitOpen: Boolean = true,
    val uploads: List<UploadFile> = emptyList(),
)

data class TodoItem(
    val id: Long = 0L,
    val title: String = "",
    val type: String = "homework",
    val courseId: Long = 0L,
    val courseName: String = "",
    val courseCode: String = "",
    val endTime: String? = null,
    val isLocked: Boolean = false,
)

data class BulletinItem(
    val id: Long = 0L,
    val courseId: Long = 0L,
    val courseName: String = "",
    val title: String = "",
    val content: String = "",
    val publishedAt: String? = null,
    val updatedAt: String? = null,
    val author: String = "",
    val uploads: List<UploadFile> = emptyList(),
)

enum class RollcallKind {
    NUMBER,
    QR,
    SELF_REGISTRATION,
    RADAR,
    MANUAL,
    UNKNOWN,
}

data class RollcallItem(
    val id: Long = 0L,
    val courseId: Long = 0L,
    val courseName: String = "",
    val title: String = "",
    val kind: RollcallKind = RollcallKind.UNKNOWN,
    val status: String = "unknown",
    val studentStatus: String = "",
    val sessionStatus: String = "",
    val statusDetail: String = "",
    val startAt: String? = null,
    val endAt: String? = null,
    /** 三态：true / false 为服务端显式返回，null 表示列表未提供 `use_beacon` 字段。 */
    val useBeacon: Boolean? = null,
    val numberCode: String? = null,
    /** 本条目仅由逐课扫描（`student-onprogress-rollcalls`）发现；静默轮询会定向复查其所在课程，避免被误删。 */
    val courseScanOnly: Boolean = false,
)

data class SubmissionItem(
    val id: Long = 0L,
    val isDraft: Boolean = false,
    val comment: String = "",
    val uploads: List<UploadFile> = emptyList(),
    val submittedAt: String? = null,
    val score: String? = null,
    val instructorComment: String? = null,
    val canRetract: Boolean = false,
    val isRedo: Boolean = false,
)

data class HomeworkDetail(
    val activity: ActivityItem,
    val submissions: List<SubmissionItem> = emptyList(),
) {
    val canSubmitInApp: Boolean
        get() = !activity.submitByGroup && activity.mode == "normal" && !activity.isClosed && !activity.isLocked &&
            (activity.userSubmitCount == 0 || (activity.isResubmitOpen && (activity.nonSubmitTimes || activity.userSubmitCount < activity.submitTimes)))
}

data class QrRollcallPayload(
    val rollcallId: Long,
    /** 二维码中的 `data` 原样保留（字符串、对象、数组、显式 JsonNull 等），提交时原样回传；字段缺失时为 null。 */
    val data: JsonElement?,
    val courseId: Long = 0L,
)

/** 雷达签到使用的单次定位结果（WGS-84）；无对应传感器值时为 null，提交时原样传 null。 */
data class RadarFix(
    val latitude: Double,
    val longitude: Double,
    val accuracy: Float,
    val altitude: Double? = null,
    val altitudeAccuracy: Float? = null,
    val heading: Float? = null,
    val speed: Float? = null,
)

data class AnswerOutcome(
    val ok: Boolean,
    val message: String,
)

sealed interface PreviewSource {
    data class PdfUrl(val url: String, val followRedirects: Boolean) : PreviewSource
    data class ImageUrl(val url: String) : PreviewSource
    data class TextUrl(val url: String) : PreviewSource
    data class Unsupported(val reason: String) : PreviewSource
}

data class CourseStats(
    val completeness: Int = 0,
    val totalActivities: Int = 0,
    val completedActivities: Int = 0,
)

data class ExamItem(
    val id: Long = 0L,
    val courseId: Long = 0L,
    val courseName: String = "",
    val title: String = "",
    val description: String = "",
    val kind: String = "exam",
    val startTime: String? = null,
    val endTime: String? = null,
    val isClosed: Boolean = false,
    val isStarted: Boolean = true,
    val durationMinutes: Int = 0,
    val subjectCount: Int = 0,
    val submitTimes: Int = 0,
    val userSubmitCount: Int = 0,
    val score: String? = null,
    val totalScore: String? = null,
    val submitted: Boolean = false,
)

data class ForumCategoryItem(
    val id: Long = 0L,
    val activityId: Long = 0L,
    val courseId: Long = 0L,
    val title: String = "",
    val description: String = "",
    val topicCount: Int = 0,
    val replyCount: Int = 0,
    val unreadCount: Int = 0,
    val isClosed: Boolean = false,
    val createdAt: String? = null,
)

data class ForumTopicItem(
    val id: Long = 0L,
    val categoryId: Long = 0L,
    val title: String = "",
    val content: String = "",
    val authorName: String = "",
    val createdAt: String? = null,
    val replyCount: Int = 0,
    val likeCount: Int = 0,
    val liked: Boolean = false,
    val topped: Boolean = false,
    val uploads: List<UploadFile> = emptyList(),
)

data class ForumReplyItem(
    val id: Long = 0L,
    val content: String = "",
    val authorName: String = "",
    val createdAt: String? = null,
    val likeCount: Int = 0,
    val liked: Boolean = false,
    val uploads: List<UploadFile> = emptyList(),
)

data class ForumTopicDetail(
    val topic: ForumTopicItem,
    val replies: List<ForumReplyItem> = emptyList(),
)

data class QuestionnaireItem(
    val id: Long = 0L,
    val courseId: Long = 0L,
    val title: String = "",
    val description: String = "",
    val startTime: String? = null,
    val endTime: String? = null,
    val isClosed: Boolean = false,
    val isStarted: Boolean = true,
    val submitted: Boolean = false,
    val anonymous: Boolean = false,
)

data class InteractionItem(
    val id: Long = 0L,
    val courseId: Long = 0L,
    val title: String = "",
    val type: String = "",
    val status: String = "",
    val createdAt: String? = null,
    val endedAt: String? = null,
)

data class CourseHubData(
    val stats: CourseStats = CourseStats(),
    val modules: List<Module> = emptyList(),
    val activities: List<ActivityItem> = emptyList(),
    val exams: List<ExamItem> = emptyList(),
    val forumCategories: List<ForumCategoryItem> = emptyList(),
    val questionnaires: List<QuestionnaireItem> = emptyList(),
    val interactions: List<InteractionItem> = emptyList(),
    val bulletins: List<BulletinItem> = emptyList(),
    val rollcalls: List<RollcallItem> = emptyList(),
)
