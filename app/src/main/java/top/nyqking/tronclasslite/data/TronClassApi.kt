package top.nyqking.tronclasslite.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.util.LruCache
import android.webkit.CookieManager
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import top.nyqking.kb.CampusSession

internal fun standardHeaders(
    site: String,
    target: URL,
    firstParty: Boolean,
    language: String = Locale.getDefault().toLanguageTag(),
) = buildMap {
    val apiPath = URL(site).path.trimEnd('/') + "/api/"
    if (firstParty && SchoolSession.sameOrigin(site, target.toExternalForm()) && target.path.startsWith(apiPath)) {
        put("X-Requested-With", "XMLHttpRequest")
    }
    put("Accept-Language", language.ifBlank { "zh-CN" })
}

internal fun checkedRedirect(url: URL, code: Int, location: String, firstParty: Boolean): URL {
    if (firstParty && SchoolSession.expired(code, location)) throw SessionExpiredException()
    val next = URL(url, location)
    if (next.protocol != "https" || next.userInfo != null) throw ApiException("不安全的跳转地址")
    return next
}

/** Redirects have the same rules for images and attachments. Only the final response is decoded. */
internal fun openFollowingRedirects(
    site: String,
    initial: URL,
    follow: Boolean,
    connect: (URL, Boolean) -> HttpURLConnection,
): HttpURLConnection {
    var url = initial
    var firstParty = true
    repeat(6) {
        firstParty = firstParty && SchoolSession.sameOrigin(site, url.toExternalForm())
        val conn = connect(url, firstParty)
        if (!follow) return conn
        try {
            val code = conn.responseCode
            if (code !in listOf(301, 302, 303, 307, 308)) return conn
            val location = conn.getHeaderField("Location")?.takeIf { it.isNotBlank() }
                ?: throw ApiException("跳转缺少目标地址")
            url = checkedRedirect(url, code, location, firstParty)
        } catch (e: Exception) {
            conn.disconnect()
            throw e
        }
        conn.disconnect()
    }
    throw ApiException("跳转次数过多")
}

class SessionExpiredException : Exception("学校登录已过期，请重新登录")
class ApiException(message: String) : Exception(message)

/**
 * 直连学校 TronClass 服务器的客户端：
 * - 直接复用 WebView 登录后保存的学校会话 Cookie；
 * - 不经任何自建中转服务器。
 */
class TronClassApi(private val store: Store) {
    val baseUrl: String get() = store.baseUrl
    val deviceId: String get() = store.deviceId

    companion object {
        private const val UA =
            "Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private const val COURSE_FIELDS =
            "id,name,display_name,course_code,department(id,name),instructors(id,name),semester_id"

        // 前台页面和防漏签服务各有一个实例，但共用同一份学校会话。
        private val renewal = SchoolRenewal()

        private val bitmapCache = object : LruCache<String, Bitmap>(24 * 1024) {
            override fun sizeOf(key: String, value: Bitmap): Int =
                (value.allocationByteCount / 1024).coerceAtLeast(1)
        }
    }

    /** 每一跳重新按目标 URL 取 Cookie。禁止平台自动把手动 Cookie 头带到附件或图片 CDN。 */
    private fun open(
        ticket: Long,
        urlStr: String,
        method: String = "GET",
        jsonBody: String? = null,
        followRedirects: Boolean = false,
        readTimeoutMs: Int = 25_000,
        imageAccept: String? = null,
        requireCookie: Boolean = false,
    ): HttpURLConnection {
        val site = store.baseUrl
        return openFollowingRedirects(site, URL(urlStr), followRedirects && method == "GET") { url, firstParty ->
            store.sessionEpoch.requireCurrent(ticket)
            val target = url.toExternalForm()
            val cookie = if (firstParty) CookieManager.getInstance().getCookie(target).orEmpty() else ""
            if (requireCookie && cookie.isBlank()) throw SessionExpiredException()
            store.sessionEpoch.requireCurrent(ticket)
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = method
            conn.connectTimeout = 15_000
            conn.readTimeout = readTimeoutMs
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", UA)
            standardHeaders(site, url, firstParty).forEach(conn::setRequestProperty)
            conn.setRequestProperty("Accept", imageAccept ?: "application/json, text/plain, */*")
            if (imageAccept != null && firstParty) conn.setRequestProperty("Referer", "$site/")
            if (cookie.isNotBlank()) conn.setRequestProperty("Cookie", cookie)
            if (jsonBody != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            conn
        }
    }

    private suspend fun syncSetCookies(ticket: Long, conn: HttpURLConnection) {
        store.sessionEpoch.requireCurrent(ticket)
        val target = conn.url.toExternalForm()
        if (!SchoolSession.sameOrigin(store.baseUrl, target) || conn.responseCode !in 200..299) return
        val headers = conn.headerFields.entries
            .filter { it.key?.equals("Set-Cookie", ignoreCase = true) == true }
            .flatMap { it.value }
        if (headers.isEmpty()) return
        val cm = CookieManager.getInstance()
        for (sc in headers) {
            store.sessionEpoch.write(ticket) { cm.setCookie(target, sc) }
        }
        cm.flush()
    }

    private fun readBody(conn: HttpURLConnection): String {
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        return stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
    }

    /** 会话过期时在后台续登一次再重试。过期的请求在学校那边没有执行，重试不会重复提交。 */
    private suspend fun <T> renewing(block: suspend () -> T): T {
        val epoch = store.sessionEpoch.capture()
        val mark = renewal.mark
        try {
            return block()
        } catch (e: SessionExpiredException) {
            if (!CampusSession.isUsst(store.baseUrl)) throw e
            val renewed = renewal.renew(mark, epoch) {
                CampusSession.renewClassroom { epoch == store.sessionEpoch.capture() } && verifySession().id > 0
            }
            store.sessionEpoch.requireCurrent(epoch)
            if (!renewed) throw e
        }
        return block()
    }

    /** 打开应用时核实上次的账号，会话过期先尝试后台续登。 */
    internal suspend fun restoreSession(expected: Long): UserInfo = renewing { verifySession(expected) }

    private suspend fun apiJson(
        path: String,
        method: String = "GET",
        jsonBody: String? = null,
    ): JsonElement = renewing { requestJson(path, method, jsonBody) }

    private suspend fun requestJson(path: String, method: String, jsonBody: String?): JsonElement = store.sessionEpoch.io { ticket ->
        val url = "${store.baseUrl}$path"
        val conn = open(ticket, url, method = method, jsonBody = jsonBody, followRedirects = false)
        try {
            if (jsonBody != null) {
                conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            }
            val status = conn.responseCode
            syncSetCookies(ticket, conn)
            if (SchoolSession.expired(status, conn.getHeaderField("Location"))) {
                throw SessionExpiredException()
            }
            val body = readBody(conn)
            if (status !in 200..299) {
                val obj = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull()
                val msg = obj?.str("message") ?: obj?.str("error")
                throw ApiException(msg?.takeIf { it.length < 120 } ?: "请求失败（$status）")
            }
            val ct = conn.contentType.orEmpty().lowercase()
            if (body.isBlank()) return@io JsonObject()
            if (!ct.contains("json") && body.trimStart().startsWith("<")) {
                SchoolSession.checkLoginPage(body)
                throw ApiException("学校接口暂时未返回有效数据")
            }
            JsonParser.parseString(body)
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun putExpectResult(path: String, jsonBody: String): Pair<Int, JsonObject?> =
        renewing { requestResult(path, jsonBody) }

    private suspend fun requestResult(path: String, jsonBody: String): Pair<Int, JsonObject?> =
        store.sessionEpoch.io { ticket ->
            val url = "${store.baseUrl}$path"
            val conn = open(ticket, url, method = "PUT", jsonBody = jsonBody, followRedirects = false)
            try {
                conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
                val status = conn.responseCode
                syncSetCookies(ticket, conn)
                if (SchoolSession.expired(status, conn.getHeaderField("Location"))) {
                    throw SessionExpiredException()
                }
                val body = readBody(conn)
                val obj = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull()
                status to obj
            } finally {
                conn.disconnect()
            }
        }

    // ---------- 会话与个人信息 ----------

    internal suspend fun verifySession(expected: Long? = store.userId.takeIf { it > 0 }): UserInfo =
        store.sessionEpoch.io { ticket ->
            val site = store.baseUrl
            suspend fun <T> read(path: String, parse: (String) -> T): T {
                val conn = open(ticket, "$site$path", requireCookie = true)
                try {
                    val code = conn.responseCode
                    if (SchoolSession.expired(code, conn.getHeaderField("Location"))) throw SessionExpiredException()
                    if (code !in 200..299) throw ApiException("暂时无法核实学校账号")
                    val body = readBody(conn)
                    SchoolSession.checkLoginPage(body)
                    val verified = parse(body)
                    syncSetCookies(ticket, conn)
                    return verified
                } finally {
                    conn.disconnect()
                }
            }

            // 空白页、维护页和网关错误不能进入应用，也不能销毁仍有效的账号绑定。
            read("/api/my-semesters") { JsonParser.parseString(it).requireRows("semesters") }
            read("/user/index") { SchoolSession.profile(it, expected) }
        }

    // ---------- 学期与课程 ----------

    suspend fun semesters(): List<Semester> {
        return apiJson("/api/my-semesters").homeRows("semesters").map { (id, o) ->
            Semester(
                id = id,
                name = o.str("name") ?: "学期",
                isActive = o.bool("is_active"),
            )
        }
    }

    suspend fun courses(semesterId: Long?): List<Course> {
        val out = mutableListOf<Course>()
        val seen = mutableSetOf<Long>()
        for (page in 1..10) {
            val cond = JsonObject().apply {
                addProperty("keyword", "")
                if (semesterId != null && semesterId > 0) {
                    add("semester_id", JsonArray().apply { add(semesterId) })
                }
            }
            val payload = JsonObject().apply {
                addProperty("page", page)
                addProperty("page_size", 50)
                addProperty("fields", COURSE_FIELDS)
                add("conditions", cond)
            }
            val root = apiJson("/api/my-courses", method = "POST", jsonBody = payload.toString())
            root.homeRows("courses", seen).forEach { (id, c) ->
                val full = c.str("display_name") ?: c.str("name") ?: ""
                val dept = c.obj("department")?.str("name") ?: ""
                val instructors = c.arr("instructors").mapNotNull { it.asJsonObjectOrNull()?.str("name") }
                out.add(
                    Course(
                        id = id,
                        name = Fmt.shortCourseName(full),
                        fullName = full,
                        code = c.str("course_code") ?: "",
                        department = dept,
                        instructors = instructors,
                        semesterId = c.lngOrNull("semester_id"),
                    ),
                )
            }
            val pages = root.asJsonObject.int("pages")
            if (pages <= 0 || page >= pages) break
        }
        return out
    }

    // ---------- 待办作业 ----------

    suspend fun todos(): List<TodoItem> {
        return apiJson("/api/todos").homeRows("todo_list").map { (id, t) ->
            TodoItem(
                id = id,
                title = t.str("title") ?: "待办事项",
                type = t.str("type") ?: "homework",
                courseId = t.lng("course_id"),
                courseName = Fmt.shortCourseName(t.str("course_name") ?: ""),
                courseCode = t.str("course_code") ?: "",
                endTime = t.str("end_time"),
                isLocked = t.bool("is_locked"),
            )
        }
    }

    // ---------- 公告 ----------

    suspend fun latestBulletins(): List<BulletinItem> {
        val root = runCatching { apiJson("/api/bulletins/latest").asJsonObjectOrNull() }.getOrNull()
            ?: return emptyList()
        return root.arr("bulletins").mapNotNull { el ->
            val b = el.asJsonObjectOrNull() ?: return@mapNotNull null
            if (b.bool("deleted")) return@mapNotNull null
            val courseObj = b.obj("course")
            BulletinItem(
                id = b.lng("id"),
                courseId = courseObj?.lng("id") ?: b.lng("course_id"),
                courseName = Fmt.shortCourseName(
                    courseObj?.str("display_name") ?: courseObj?.str("name") ?: "",
                ),
                title = b.str("title") ?: "课程公告",
                content = b.str("content") ?: "",
                publishedAt = b.str("created_at"),
                updatedAt = b.str("updated_at")?.takeIf { it != b.str("created_at") },
                author = b.obj("created_by")?.str("name") ?: "",
                uploads = parseUploads(b.arr("uploads")),
            )
        }.sortedWith(compareByDescending<BulletinItem> { it.publishedAt.orEmpty() }.thenByDescending { it.id })
    }

    suspend fun courseBulletins(courseId: Long, courseName: String = ""): List<BulletinItem> {
        val root = apiJson("/api/courses/$courseId/bulletins").asJsonObjectOrNull() ?: return emptyList()
        return root.arr("bulletins").mapNotNull { el ->
            val b = el.asJsonObjectOrNull() ?: return@mapNotNull null
            if (b.bool("deleted")) return@mapNotNull null
            BulletinItem(
                id = b.lng("id"),
                courseId = courseId,
                courseName = courseName,
                title = b.str("title") ?: "课程公告",
                content = b.str("content") ?: "",
                publishedAt = b.str("created_at"),
                updatedAt = b.str("updated_at")?.takeIf { it != b.str("created_at") },
                author = b.obj("created_by")?.str("name") ?: "",
                uploads = parseUploads(b.arr("uploads")),
            )
        }.sortedWith(compareByDescending<BulletinItem> { it.publishedAt.orEmpty() }.thenByDescending { it.id })
    }

    suspend fun courseBulletinDetail(courseId: Long, bulletinId: Long, courseName: String = ""): BulletinItem? {
        if (courseId <= 0L || bulletinId <= 0L) return null
        val b = runCatching { apiJson("/api/courses/$courseId/bulletins/$bulletinId").asJsonObjectOrNull() }
            .getOrNull() ?: return null
        if (b.bool("deleted")) return null
        return BulletinItem(
            id = b.lng("id").takeIf { it > 0L } ?: bulletinId,
            courseId = courseId,
            courseName = courseName,
            title = b.str("title") ?: "课程公告",
            content = b.str("content") ?: "",
            publishedAt = b.str("created_at"),
            updatedAt = b.str("updated_at")?.takeIf { it != b.str("created_at") },
            author = b.obj("created_by")?.str("name") ?: "",
            uploads = parseUploads(b.arr("uploads")),
        )
    }

    // ---------- 课程章节、活动与附件 ----------

    suspend fun courseModulesAndActivities(courseId: Long, courseName: String): Pair<List<Module>, List<ActivityItem>> {
        val modRoot = apiJson("/api/courses/$courseId/modules").asJsonObjectOrNull()
        val actRoot = apiJson("/api/courses/$courseId/activities?sub_course_id=0").asJsonObjectOrNull()

        val modules = modRoot?.arr("modules")?.mapNotNull { el ->
            val m = el.asJsonObjectOrNull() ?: return@mapNotNull null
            Module(
                id = m.lng("id"),
                name = m.str("name") ?: "章节",
                sort = m.int("sort"),
                isHidden = m.bool("is_hidden"),
            )
        }?.sortedBy { it.sort }.orEmpty()

        val activities = actRoot?.arr("activities")?.mapNotNull { el ->
            val a = el.asJsonObjectOrNull() ?: return@mapNotNull null
            if (a.has("published") && !a.bool("published", default = true)) return@mapNotNull null
            parseActivity(a, courseId, courseName)
        }.orEmpty()

        return modules to activities
    }

    // ---------- 课程全景数据：完成度、测试、讨论、问卷、课堂互动 ----------

    suspend fun courseCompleteness(courseId: Long): CourseStats {
        val root = apiJson("/api/course/$courseId/my-completeness").asJsonObjectOrNull() ?: return CourseStats()
        val cr = root.obj("completed_result")
        val pct = root.str("study_completeness")?.toDoubleOrNull()?.toInt() ?: root.int("study_completeness")
        return CourseStats(
            completeness = pct.coerceIn(0, 100),
            totalActivities = cr?.int("total_activities") ?: 0,
            completedActivities = cr?.int("total_completed") ?: 0,
        )
    }

    suspend fun courseExams(courseId: Long, courseName: String): List<ExamItem> = coroutineScope {
        val examsDef = async { runCatching { apiJson("/api/courses/$courseId/exams").asJsonObjectOrNull() }.getOrNull() }
        val scoresDef = async {
            runCatching { apiJson("/api/course/$courseId/exam-scores").asJsonObjectOrNull() }.getOrNull()
                ?: runCatching { apiJson("/api/courses/$courseId/exam-scores").asJsonObjectOrNull() }.getOrNull()
        }
        val classroomDef = async {
            runCatching { apiJson("/api/courses/$courseId/classroom-list").asJsonObjectOrNull() }.getOrNull()
        }

        val scoreMap = mutableMapOf<Long, Pair<String?, Boolean>>()
        val scoresRoot = scoresDef.await()
        val scoreArrays = listOfNotNull(
            scoresRoot?.arr("exam_scores"),
            scoresRoot?.arr("scores"),
            scoresRoot?.arr("list"),
        )
        for (arr in scoreArrays) {
            for (el in arr) {
                val s = el.asJsonObjectOrNull() ?: continue
                val eid = s.lng("exam_id").takeIf { it > 0L }
                    ?: s.lng("activity_id").takeIf { it > 0L }
                    ?: s.lng("id")
                if (eid > 0L) {
                    val sc = s.str("final_score")?.takeIf { it.isNotBlank() }
                        ?: s.str("score")?.takeIf { it.isNotBlank() }
                    val done = sc != null || s.bool("submitted") || s.int("submit_count") > 0
                    scoreMap[eid] = sc to done
                }
            }
        }

        val out = mutableListOf<ExamItem>()
        val seenIds = mutableSetOf<Long>()
        examsDef.await()?.arr("exams")?.forEach { el ->
            val e = el.asJsonObjectOrNull() ?: return@forEach
            if (e.has("published") && !e.bool("published", default = true)) return@forEach
            val id = e.lng("id")
            if (id <= 0L || !seenIds.add(id)) return@forEach
            val scPair = scoreMap[id]
            val userSub = e.int("user_submit_count")
            out.add(
                ExamItem(
                    id = id,
                    courseId = courseId,
                    courseName = courseName,
                    title = e.str("title") ?: "课程测验",
                    description = e.str("description") ?: e.obj("data")?.str("description") ?: "",
                    kind = "exam",
                    startTime = e.str("start_time"),
                    endTime = e.str("end_time") ?: e.str("deadline"),
                    isClosed = e.bool("is_closed"),
                    isStarted = e.bool("is_started", default = true),
                    durationMinutes = e.int("duration").takeIf { it > 0 } ?: e.int("limit_time"),
                    subjectCount = e.int("subjects_count").takeIf { it > 0 } ?: e.int("subject_count"),
                    submitTimes = e.int("submit_times"),
                    userSubmitCount = userSub,
                    score = scPair?.first ?: e.str("score")?.takeIf { it.isNotBlank() },
                    totalScore = e.str("total_score")?.takeIf { it.isNotBlank() },
                    submitted = (scPair?.second == true) || userSub > 0 || e.bool("submitted"),
                ),
            )
        }

        classroomDef.await()?.arr("classrooms")?.forEach { el ->
            val c = el.asJsonObjectOrNull() ?: return@forEach
            val id = c.lng("id")
            if (id <= 0L || !seenIds.add(id)) return@forEach
            val status = c.str("status") ?: ""
            out.add(
                ExamItem(
                    id = id,
                    courseId = courseId,
                    courseName = courseName,
                    title = c.str("title") ?: "随堂测试",
                    description = c.str("description") ?: "",
                    kind = "classroom_exam",
                    startTime = c.str("start_time") ?: c.str("created_at"),
                    endTime = c.str("end_time"),
                    isClosed = c.bool("is_closed") || status == "finish" || status == "ended",
                    isStarted = status != "not_start",
                    subjectCount = c.arr("subjects").size(),
                    score = c.str("score")?.takeIf { it.isNotBlank() },
                    submitted = c.bool("submitted"),
                ),
            )
        }

        out.sortedWith(
            compareBy<ExamItem> { if (it.isClosed) 1 else 0 }
                .thenByDescending { it.endTime ?: it.startTime ?: "" }
                .thenByDescending { it.id },
        )
    }

    suspend fun courseForumCategories(courseId: Long): List<ForumCategoryItem> {
        val root = apiJson("/api/courses/$courseId/topic-categories").asJsonObjectOrNull() ?: return emptyList()
        val arr = root.arr("topic_categories").takeIf { it.size() > 0 } ?: root.arr("categories")
        return arr.mapNotNull { el ->
            val c = el.asJsonObjectOrNull() ?: return@mapNotNull null
            val act = c.obj("activity")
            val id = c.lng("id")
            if (id <= 0L) return@mapNotNull null
            ForumCategoryItem(
                id = id,
                activityId = act?.lng("id") ?: c.lng("activity_id"),
                courseId = courseId,
                title = c.str("title") ?: act?.str("title") ?: "讨论区",
                description = c.str("description") ?: act?.str("description") ?: "",
                topicCount = c.int("topics_count").takeIf { it > 0 } ?: c.int("topic_count"),
                replyCount = c.int("replies_count").takeIf { it > 0 } ?: c.int("topics_and_replies_count"),
                unreadCount = c.int("unread_topic_count").takeIf { it > 0 } ?: c.int("category_unread_topic_count"),
                isClosed = c.bool("is_closed") || (act?.bool("is_closed") == true),
                createdAt = c.str("created_at"),
            )
        }
    }

    suspend fun forumCategoryTopics(categoryId: Long): List<ForumTopicItem> {
        val root = apiJson("/api/forum/categories/$categoryId").asJsonObjectOrNull() ?: return emptyList()
        val container = root.obj("result") ?: root
        val arr = container.arr("topics").takeIf { it.size() > 0 } ?: root.arr("topics")
        return arr.mapNotNull { el ->
            val t = el.asJsonObjectOrNull() ?: return@mapNotNull null
            parseForumTopic(t, categoryId)
        }.sortedWith(
            compareByDescending<ForumTopicItem> { it.topped }
                .thenByDescending { it.createdAt.orEmpty() }
                .thenByDescending { it.id },
        )
    }

    suspend fun topicDetail(topicId: Long): ForumTopicDetail {
        val fields = "id,title,created_at,content,category_id,reply_count,like_count,current_user_liked,topped,uploads,created_by(id,name)"
        val tObj = apiJson("/api/topics/$topicId?fields=$fields").asJsonObjectOrNull()
            ?: throw ApiException("读取讨论详情失败")
        val topic = parseForumTopic(tObj, tObj.lng("category_id"))

        val embedded = tObj.arr("replies")
        val replyArr = if (embedded.size() > 0) {
            embedded
        } else {
            val repRoot = runCatching { apiJson("/api/topics/$topicId/replies").asJsonObjectOrNull() }.getOrNull()
            repRoot?.arr("replies")?.takeIf { it.size() > 0 }
                ?: repRoot?.obj("result")?.arr("replies")?.takeIf { it.size() > 0 }
                ?: repRoot?.arr("list")
                ?: JsonArray()
        }

        val replies = replyArr.mapNotNull { el ->
            val r = el.asJsonObjectOrNull() ?: return@mapNotNull null
            parseForumReply(r)
        }
        return ForumTopicDetail(topic = topic, replies = replies)
    }

    suspend fun createTopic(categoryId: Long, title: String, content: String): ForumTopicItem {
        val payload = JsonObject().apply {
            addProperty("category_id", categoryId)
            addProperty("title", title.trim())
            addProperty("content", Fmt.textToHtmlParagraphs(content))
            add("uploads", JsonArray())
        }.toString()
        val obj = apiJson("/api/topics", method = "POST", jsonBody = payload).asJsonObjectOrNull()
            ?: throw ApiException("发布话题失败")
        return parseForumTopic(obj, categoryId)
    }

    suspend fun replyTopic(topicId: Long, content: String): ForumReplyItem {
        val payload = JsonObject().apply {
            addProperty("content", Fmt.textToHtmlParagraphs(content))
            add("uploads", JsonArray())
        }.toString()
        val obj = apiJson("/api/topics/$topicId/replies", method = "POST", jsonBody = payload).asJsonObjectOrNull()
            ?: throw ApiException("发表回复失败")
        return parseForumReply(obj)
    }

    suspend fun toggleTopicLike(topicId: Long, currentlyLiked: Boolean): Boolean {
        val method = if (currentlyLiked) "DELETE" else "POST"
        val body = if (currentlyLiked) null else "{}"
        apiJson("/api/topics/$topicId/likes", method = method, jsonBody = body)
        return !currentlyLiked
    }

    private fun parseForumTopic(t: JsonObject, fallbackCategoryId: Long): ForumTopicItem =
        ForumTopicItem(
            id = t.lng("id"),
            categoryId = t.lng("category_id").takeIf { it > 0L } ?: fallbackCategoryId,
            title = t.str("title") ?: "讨论话题",
            content = t.str("content") ?: "",
            authorName = t.obj("created_by")?.str("name") ?: "",
            createdAt = t.str("created_at"),
            replyCount = t.int("reply_count"),
            likeCount = t.int("like_count"),
            liked = t.bool("current_user_liked"),
            topped = t.bool("topped") || t.bool("is_topped"),
            uploads = parseUploads(t.arr("uploads")),
        )

    private fun parseForumReply(r: JsonObject): ForumReplyItem =
        ForumReplyItem(
            id = r.lng("id"),
            content = r.str("content") ?: "",
            authorName = r.obj("created_by")?.str("name") ?: "",
            createdAt = r.str("created_at"),
            likeCount = r.int("like_count"),
            liked = r.bool("current_user_liked"),
            uploads = parseUploads(r.arr("uploads")),
        )

    suspend fun courseQuestionnaires(courseId: Long): List<QuestionnaireItem> {
        val paged = runCatching {
            apiJson("/api/courses/$courseId/questionnaire-list?page=1&page_size=50").asJsonObjectOrNull()
        }.getOrNull()
        val root = paged ?: runCatching {
            apiJson("/api/course/$courseId/questionnaires").asJsonObjectOrNull()
        }.getOrNull() ?: return emptyList()

        val arr = root.arr("questionnaires").takeIf { it.size() > 0 }
            ?: root.arr("list").takeIf { it.size() > 0 }
            ?: root.arr("activities")
        return arr.mapNotNull { el ->
            val q = el.asJsonObjectOrNull() ?: return@mapNotNull null
            if (q.has("published") && !q.bool("published", default = true)) return@mapNotNull null
            val data = q.obj("data")
            QuestionnaireItem(
                id = q.lng("id"),
                courseId = courseId,
                title = q.str("title") ?: "课程问卷",
                description = q.str("description") ?: data?.str("description") ?: "",
                startTime = q.str("start_time"),
                endTime = q.str("end_time") ?: q.str("deadline"),
                isClosed = q.bool("is_closed"),
                isStarted = q.bool("is_started", default = true),
                submitted = q.bool("submitted") || q.int("user_submit_count") > 0,
                anonymous = q.bool("anonymous") || q.bool("is_anonymous") || (data?.bool("anonymous") == true),
            )
        }.sortedWith(
            compareBy<QuestionnaireItem> { if (it.isClosed) 1 else 0 }
                .thenByDescending { it.endTime ?: it.startTime ?: "" }
                .thenByDescending { it.id },
        )
    }

    suspend fun courseInteractions(courseId: Long): List<InteractionItem> {
        val root = apiJson("/api/courses/$courseId/interactions").asJsonObjectOrNull() ?: return emptyList()
        val arr = root.arr("interactions").takeIf { it.size() > 0 } ?: root.arr("list")
        return arr.mapNotNull { el ->
            val i = el.asJsonObjectOrNull() ?: return@mapNotNull null
            val id = i.lng("id")
            if (id <= 0L) return@mapNotNull null
            InteractionItem(
                id = id,
                courseId = courseId,
                title = i.str("title")?.takeIf { it.isNotBlank() } ?: Fmt.interactionTypeLabel(i.str("type") ?: ""),
                type = i.str("type") ?: "",
                status = i.str("status") ?: "",
                createdAt = i.str("created_at") ?: i.str("start_time"),
                endedAt = i.str("end_time") ?: i.str("ended_at"),
            )
        }.sortedWith(
            compareBy<InteractionItem> {
                val s = it.status.lowercase()
                if (s == "start" || s == "in_progress" || s == "ongoing") 0 else 1
            }.thenByDescending { it.createdAt.orEmpty() }.thenByDescending { it.id },
        )
    }

    suspend fun loadCourseHub(courseId: Long, courseName: String): CourseHubData = coroutineScope {
        val statsDef = async { runCatching { courseCompleteness(courseId) }.getOrDefault(CourseStats()) }
        val modActDef = async { courseModulesAndActivities(courseId, courseName) }
        val examsDef = async { runCatching { courseExams(courseId, courseName) }.getOrDefault(emptyList()) }
        val forumsDef = async { runCatching { courseForumCategories(courseId) }.getOrDefault(emptyList()) }
        val questDef = async { runCatching { courseQuestionnaires(courseId) }.getOrDefault(emptyList()) }
        val interactDef = async { runCatching { courseInteractions(courseId) }.getOrDefault(emptyList()) }
        val bulletinsDef = async { runCatching { courseBulletins(courseId, courseName) }.getOrDefault(emptyList()) }
        val rollcallsDef = async { runCatching { courseRollcalls(courseId, courseName) }.getOrDefault(emptyList()) }

        val (modules, activities) = modActDef.await()

        val exams = examsDef.await().toMutableList()
        val seenExamIds = exams.map { it.id }.toMutableSet()
        activities.filter { it.type == "exam" && seenExamIds.add(it.id) }.forEach { act ->
            exams.add(
                ExamItem(
                    id = act.id,
                    courseId = courseId,
                    courseName = courseName,
                    title = act.title,
                    description = act.description,
                    endTime = act.deadline,
                    isClosed = act.isClosed,
                    isStarted = !act.isLocked,
                ),
            )
        }

        val questionnaires = questDef.await().toMutableList()
        val seenQuestIds = questionnaires.map { it.id }.toMutableSet()
        activities.filter { it.type == "questionnaire" && seenQuestIds.add(it.id) }.forEach { act ->
            questionnaires.add(
                QuestionnaireItem(
                    id = act.id,
                    courseId = courseId,
                    title = act.title,
                    description = act.description,
                    endTime = act.deadline,
                    isClosed = act.isClosed,
                    isStarted = !act.isLocked,
                ),
            )
        }

        val forums = forumsDef.await().toMutableList()
        val seenForumActIds = forums.mapNotNull { it.activityId.takeIf { aid -> aid > 0L } }.toMutableSet()
        val seenForumIds = forums.map { it.id }.toMutableSet()
        activities.filter { it.type == "forum" && it.id !in seenForumActIds && seenForumIds.add(it.id) }.forEach { act ->
            forums.add(
                ForumCategoryItem(
                    id = act.id,
                    activityId = act.id,
                    courseId = courseId,
                    title = act.title,
                    description = act.description,
                    isClosed = act.isClosed,
                ),
            )
        }

        CourseHubData(
            stats = statsDef.await(),
            modules = modules,
            activities = activities,
            exams = exams,
            forumCategories = forums,
            questionnaires = questionnaires,
            interactions = interactDef.await(),
            bulletins = bulletinsDef.await(),
            rollcalls = rollcallsDef.await(),
        )
    }

    fun examWebUrl(courseId: Long, examId: Long, kind: String): String =
        if (kind == "classroom_exam") {
            "${store.baseUrl}/course/$courseId/content#/"
        } else {
            "${store.baseUrl}/course/$courseId/learning-activity/full-screen#/exam/$examId"
        }

    fun questionnaireWebUrl(courseId: Long, questionnaireId: Long): String =
        "${store.baseUrl}/course/$courseId/learning-activity/full-screen#/questionnaire/$questionnaireId"

    fun courseWebUrl(courseId: Long): String =
        "${store.baseUrl}/course/$courseId/content#/"

    suspend fun activityDetail(activityId: Long, fallbackCourseName: String = ""): ActivityItem {
        val a = apiJson("/api/activities/$activityId").asJsonObjectOrNull()
            ?: throw ApiException("读取活动详情失败")
        return parseActivity(a, a.lng("course_id"), fallbackCourseName)
    }

    private fun parseActivity(a: JsonObject, courseId: Long, courseName: String): ActivityItem {
        val data = a.obj("data")
        return ActivityItem(
            id = a.lng("id"),
            courseId = courseId.takeIf { it > 0L } ?: a.lng("course_id"),
            courseName = courseName,
            moduleId = a.lngOrNull("module_id"),
            type = a.str("type") ?: "",
            title = a.str("title") ?: "学习活动",
            description = data?.str("description") ?: a.str("description") ?: "",
            deadline = a.str("end_time") ?: a.str("deadline"),
            isClosed = a.bool("is_closed"),
            isLocked = a.bool("is_locked"),
            submitByGroup = a.bool("submit_by_group"),
            mode = data?.str("mode") ?: "normal",
            allowRetract = data?.bool("allow_retract") ?: false,
            nonSubmitTimes = a.bool("non_submit_times", default = true),
            submitTimes = a.int("submit_times"),
            userSubmitCount = a.int("user_submit_count"),
            isResubmitOpen = a.bool("is_resubmit_open", default = true),
            uploads = parseUploads(a.arr("uploads")),
        )
    }

    // ---------- 签到点名 ----------

    /**
     * 今日点名列表：主接口返回后立即经 [onUpdate] 展示，辅助接口与逐课兜底异步合并。
     * 会话过期（[SessionExpiredException]）与取消一律向上抛出；所有来源均失败时抛出 [ApiException]。
     */
    suspend fun todayRollcalls(
        courses: List<Course>,
        forceScan: Boolean = false,
        previous: List<RollcallItem> = emptyList(),
        onPrimaryResult: (Throwable?) -> Unit = {},
        onUpdate: suspend (List<RollcallItem>) -> Unit = {},
    ): List<RollcallItem> =
        RollcallFeed(fetch = { path -> apiJson(path) }, today = { Fmt.shanghaiToday() })
            .load(courses, forceScan, previous, onPrimaryResult, onUpdate)

    suspend fun courseRollcalls(courseId: Long, courseName: String): List<RollcallItem> = coroutineScope {
        var uid = store.userId
        if (uid <= 0L) uid = runCatching { verifySession().id }.getOrDefault(0L)

        val ongoingDef = async {
            runCatching { apiJson("/api/course/$courseId/student-onprogress-rollcalls").asJsonObjectOrNull() }.getOrNull()
        }
        val historyDef = async {
            if (uid > 0L) {
                runCatching { apiJson("/api/course/$courseId/student/$uid/rollcalls").asJsonObjectOrNull() }.getOrNull()
            } else {
                null
            } ?: runCatching { apiJson("/api/courses/$courseId/modules/rollcalls").asJsonObjectOrNull() }.getOrNull()
        }

        val merged = linkedMapOf<Long, RollcallItem>()
        historyDef.await()?.arr("rollcalls")?.forEach { el ->
            val r = el.asJsonObjectOrNull() ?: return@forEach
            val item = RollcallProtocol.parseRollcall(r, courseId, courseName)
            if (item.id > 0L) merged[item.id] = item
        }
        ongoingDef.await()?.arr("rollcalls")?.forEach { el ->
            val r = el.asJsonObjectOrNull() ?: return@forEach
            val item = RollcallProtocol.parseRollcall(
                r, courseId, courseName,
                defaultSessionStatus = "in_progress",
                ongoing = true,
            )
            if (item.id > 0L) {
                val existing = merged[item.id]
                merged[item.id] = if (existing == null || Fmt.attendanceBucket(item) == Fmt.AttendanceBucket.IN_PROGRESS) {
                    item
                } else {
                    existing
                }
            }
        }

        RollcallProtocol.sortRollcalls(merged.values)
    }

    /**
     * 直接读取 `GET /api/rollcall/{id}/lite`（对齐原版，不再依赖教师视图接口 `student_rollcalls`）。
     * [SessionExpiredException] 向上抛出；其他错误也直接抛出，由调用方按列表三态回退。
     */
    suspend fun rollcallDetail(rollcallId: Long, fallbackCourseName: String = ""): RollcallDetail {
        val lite = apiJson("/api/rollcall/$rollcallId/lite").asJsonObjectOrNull()
            ?: throw ApiException("读取点名详情失败")
        val cid = lite.lng("course_id").takeIf { it > 0 } ?: lite.obj("course")?.lng("id") ?: 0L
        return RollcallDetail(
            id = rollcallId,
            courseId = cid,
            courseName = fallbackCourseName,
            useBeacon = RollcallProtocol.readUseBeacon(lite),
            title = lite.str("title") ?: "",
        )
    }

    suspend fun answerNumberRollcall(rollcallId: Long, code: String): AnswerOutcome {
        val body = RollcallProtocol.numberBody(deviceId, code).toString()
        val (status, resObj) = putExpectResult("/api/rollcall/$rollcallId/answer_number_rollcall", body)
        return RollcallProtocol.interpretAnswer(status, resObj, "数字点名签到成功")
    }

    suspend fun answerQrRollcall(rollcallId: Long, qrData: JsonElement?): AnswerOutcome {
        val body = RollcallProtocol.qrBody(qrData, deviceId).toString()
        val (status, resObj) = putExpectResult("/api/rollcall/$rollcallId/answer_qr_rollcall", body)
        return RollcallProtocol.interpretAnswer(status, resObj, "扫码签到成功")
    }

    suspend fun answerSelfRollcall(rollcallId: Long): AnswerOutcome {
        val body = RollcallProtocol.selfBody(deviceId).toString()
        val (status, resObj) = putExpectResult("/api/rollcall/$rollcallId/answer_self_registration_rollcall", body)
        return RollcallProtocol.interpretAnswer(status, resObj, "自主签到成功")
    }

    /**
     * 雷达签到。[effectiveUseBeacon] 与界面提交守卫共用同一条件：
     * 为 true 时必须带有效的教室广播与 userId 才生成 `radarSignal`，否则拒绝提交；为 false 时不带签名。
     */
    suspend fun answerRadarRollcall(
        rollcallId: Long,
        fix: RadarFix,
        effectiveUseBeacon: Boolean,
        beaconMessage: String? = null,
        beaconTimestampMs: Long? = null,
    ): AnswerOutcome {
        val uid = store.userId
        RollcallProtocol.radarSubmitBlockReason(effectiveUseBeacon, uid)?.let { throw ApiException(it) }
        val signal = if (effectiveUseBeacon) {
            if (beaconMessage.isNullOrBlank() || beaconTimestampMs == null) {
                throw ApiException("本场需要教室蓝牙信号，请等待接收到广播后再提交")
            }
            GeoCrypto.radarSignalOf(beaconMessage, deviceId, uid, beaconTimestampMs)
        } else {
            null
        }
        val (gcjLat, gcjLng) = GeoCrypto.toGcj02(fix.latitude, fix.longitude)
        val payload = RollcallProtocol.radarBody(deviceId, gcjLat, gcjLng, fix, signal)
        val (status, resObj) = putExpectResult("/api/rollcall/$rollcallId/answer?api_version=1.76", payload.toString())
        return RollcallProtocol.interpretAnswer(status, resObj, "雷达签到成功")
    }

    // ---------- 作业查看、上传、提交、撤回 ----------

    suspend fun homeworkDetail(activityId: Long, fallbackCourseName: String = ""): HomeworkDetail {
        val act = activityDetail(activityId, fallbackCourseName)
        var uid = store.userId
        if (uid <= 0L) uid = verifySession().id
        val submissions = if (uid > 0L) {
            val root = apiJson("/api/activities/$activityId/students/$uid/submission_list").asJsonObjectOrNull()
            root?.arr("list")?.mapNotNull { el ->
                val s = el.asJsonObjectOrNull() ?: return@mapNotNull null
                val rawScore = s.str("final_score") ?: s.str("score")
                SubmissionItem(
                    id = s.lng("id"),
                    isDraft = s.bool("is_draft"),
                    comment = s.str("comment") ?: "",
                    uploads = parseUploads(s.arr("uploads")),
                    submittedAt = s.str("submitted_at") ?: s.str("updated_at"),
                    score = rawScore?.takeIf { it.isNotBlank() },
                    instructorComment = s.str("instructor_comment")?.takeIf { it.isNotBlank() },
                    canRetract = s.bool("can_retract"),
                    isRedo = s.bool("is_redo"),
                )
            }.orEmpty()
        } else {
            emptyList()
        }
        return HomeworkDetail(activity = act, submissions = submissions)
    }

    suspend fun uploadFile(
        fileName: String,
        contentType: String,
        size: Long,
        openStream: () -> InputStream,
        onProgress: (Float) -> Unit,
    ): UploadFile = store.sessionEpoch.io { ticket ->
        val regBody = JsonObject().apply {
            addProperty("name", fileName)
            addProperty("size", size.coerceAtLeast(1L))
            addProperty("parent_id", 0)
            addProperty("is_scorm", false)
            addProperty("is_wmpkg", false)
        }.toString()

        val reg = apiJson("/api/uploads", method = "POST", jsonBody = regBody).asJsonObjectOrNull()
            ?: throw ApiException("登记上传失败")

        val uploadId = reg.lng("id")
        val uploadUrl = reg.str("upload_url")?.takeIf { it.isNotBlank() }
            ?: throw ApiException("服务器未返回上传地址")
        val storageType = reg.str("storage_type")?.uppercase() ?: "MEDIA"
        if (storageType == "QINIU") {
            throw ApiException("暂不支持该校区的七牛分块上传")
        }

        val fullUploadUrl = if (uploadUrl.startsWith("http")) uploadUrl else "${store.baseUrl}$uploadUrl"
        val mime = contentType.ifBlank { "application/octet-stream" }

        if (storageType == "S3") {
            val conn = open(ticket, fullUploadUrl, method = "PUT", readTimeoutMs = 120_000)
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", mime)
            if (size > 0L) conn.setFixedLengthStreamingMode(size) else conn.setChunkedStreamingMode(65536)
            try {
                openStream().use { input ->
                    conn.outputStream.use { out ->
                        copyWithProgress(input, out, size, onProgress)
                    }
                }
                val code = conn.responseCode
                if (code !in 200..299) throw ApiException("上传文件失败（$code）")
            } finally {
                conn.disconnect()
            }
        } else {
            // 默认 MEDIA：PUT multipart/form-data（字段名 file）
            val boundary = "----TronClassLite${UUID.randomUUID().toString().replace("-", "")}"
            val safeName = fileName.replace("\"", "_")
            val head = ("--$boundary\r\n" +
                "Content-Disposition: form-data; name=\"file\"; filename=\"$safeName\"\r\n" +
                "Content-Type: $mime\r\n\r\n").toByteArray(Charsets.UTF_8)
            val tail = "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)

            val conn = open(ticket, fullUploadUrl, method = "PUT", readTimeoutMs = 120_000)
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            if (size > 0L) {
                conn.setFixedLengthStreamingMode(head.size + size + tail.size)
            } else {
                conn.setChunkedStreamingMode(65536)
            }
            try {
                openStream().use { input ->
                    conn.outputStream.use { out ->
                        out.write(head)
                        copyWithProgress(input, out, size, onProgress)
                        out.write(tail)
                    }
                }
                val code = conn.responseCode
                val body = readBody(conn)
                if (code !in 200..299) {
                    val msg = runCatching { JsonParser.parseString(body).asJsonObject.str("message") }.getOrNull()
                    throw ApiException(msg ?: "上传文件失败（$code）")
                }
            } finally {
                conn.disconnect()
            }
        }

        UploadFile(
            id = uploadId,
            name = reg.str("name") ?: fileName,
            size = size,
            type = reg.str("type") ?: "",
            allowDownload = true,
            key = reg.str("key") ?: "",
        )
    }

    suspend fun submitHomework(
        activityId: Long,
        commentText: String,
        uploadIds: List<Long>,
        isDraft: Boolean,
        existingDraftId: Long?,
        mode: String = "normal",
    ): String {
        val payload = JsonObject().apply {
            addProperty("comment", Fmt.textToHtmlParagraphs(commentText))
            add("uploads", JsonArray().apply { uploadIds.forEach { add(it) } })
            add("slides", JsonArray())
            addProperty("is_draft", isDraft)
            addProperty("mode", mode)
            add("other_resources", JsonArray())
            add("uploads_in_rich_text", JsonArray())
            if (existingDraftId != null && existingDraftId > 0L) {
                addProperty("submission_id", existingDraftId)
            }
        }.toString()

        val method = if (existingDraftId != null && existingDraftId > 0L) "PUT" else "POST"
        val res = apiJson("/api/course/activities/$activityId/submissions", method = method, jsonBody = payload)
            .asJsonObjectOrNull()
        return res?.str("message") ?: if (isDraft) "草稿已保存" else "作业提交成功"
    }

    suspend fun retractSubmission(submissionId: Long): String {
        val res = apiJson("/api/submissions/$submissionId/retract", method = "PUT", jsonBody = "")
            .asJsonObjectOrNull()
        return res?.str("message") ?: "已撤回为草稿"
    }

    // ---------- 附件预览与下载 ----------

    internal suspend fun <T> withAttachment(
        file: UploadFile,
        referId: Long,
        referType: String,
        preview: Boolean,
        onProgress: (Float) -> Unit = {},
        read: suspend (File) -> T,
    ): T = store.sessionEpoch.io { ticket ->
        val converted = preview && file.previewKind() == PreviewKind.Pdf
        val cache = store.attachmentCache()
        store.sessionEpoch.requireCurrent(ticket)
        cache.withFile(file, converted, download = { dest ->
            store.sessionEpoch.requireCurrent(ticket)
            val source = if (converted) resolveDocument(file, referId, referType)
                else AttachmentSource(attachmentBlobUrl(file), followRedirects = true)
            store.sessionEpoch.requireCurrent(ticket)
            downloadToCacheFile(source.url, dest, source.followRedirects, onProgress, file.name, converted)
            store.sessionEpoch.requireCurrent(ticket)
        }) { local ->
            store.sessionEpoch.requireCurrent(ticket)
            read(local)
        }
    }

    private data class AttachmentSource(val url: String, val followRedirects: Boolean)

    private suspend fun resolveDocument(file: UploadFile, referId: Long, referType: String): AttachmentSource {
        val ext = file.name.substringAfterLast('.', "").lowercase()
        val blobUrl = attachmentBlobUrl(file)
        // 先询问学校文档转换接口（Word/PPT/PDF）
        val query = "preview=true&refer_id=$referId&refer_type=${URLEncoder.encode(referType, "UTF-8")}"
        val docPath = if (file.referenceId != null && file.referenceId > 0L) {
            "/api/uploads/reference/document/${file.referenceId}/url?$query"
        } else {
            "/api/uploads/document/${file.id}/url?preview=true"
        }
        val target = try {
            apiJson(docPath).asJsonObjectOrNull()
        } catch (_: ApiException) {
            null
        }
        val status = target?.str("status")
        val targetUrl = target?.str("url")

        if (status == "processing") {
            return if (ext == "pdf") {
                AttachmentSource(blobUrl, followRedirects = true)
            } else {
                throw ApiException("学校系统正在转码该文档，可先下载原文件用其他应用打开")
            }
        }
        if (!targetUrl.isNullOrBlank()) {
            val full = if (targetUrl.startsWith("http")) targetUrl else "${store.baseUrl}$targetUrl"
            return AttachmentSource(full, followRedirects = file.referenceId == null)
        }
        if (ext == "pdf") {
            return AttachmentSource(blobUrl, followRedirects = true)
        }
        throw ApiException("学校未提供此格式的在线预览，请下载后查看")
    }

    fun attachmentBlobUrl(file: UploadFile): String =
        if (file.referenceId != null && file.referenceId > 0L) {
            "${store.baseUrl}/api/uploads/reference/${file.referenceId}/blob"
        } else {
            "${store.baseUrl}/api/uploads/${file.id}/blob"
        }

    private class InlineImage(val bytes: ByteArray, val mime: String, val bitmap: Bitmap)

    private suspend fun loadInlineImage(ticket: Long, url: String, maxEdge: Int): InlineImage {
        if (url.startsWith("data:image", ignoreCase = true)) {
            val comma = url.indexOf(',')
            if (comma < 0) throw ApiException("图片数据无效")
            val bytes = Base64.decode(url.substring(comma + 1), Base64.DEFAULT)
            return decodeInlineImage(bytes, url.substring(5, comma), school = false) { decodePixels(it, maxEdge) }
        }

        val conn = open(
            ticket, url, followRedirects = true, readTimeoutMs = 60_000,
            imageAccept = "image/avif,image/webp,image/apng,image/*,*/*;q=0.8",
        )
        try {
            val school = SchoolSession.sameOrigin(store.baseUrl, conn.url.toExternalForm())
            checkInlineImageStatus(conn.responseCode, school, conn.getHeaderField("Location"))
            val bytes = conn.inputStream.use { it.readBytes() }
            if (conn.contentLengthLong > 0 && conn.contentLengthLong != bytes.size.toLong()) {
                throw ApiException("图片下载不完整")
            }
            val image = decodeInlineImage(bytes, conn.contentType, school) { decodePixels(it, maxEdge) }
            syncSetCookies(ticket, conn)
            return image
        } finally {
            conn.disconnect()
        }
    }

    private fun decodePixels(bytes: ByteArray, maxEdge: Int): InlineImage? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        val mime = options.outMimeType?.takeIf { it.startsWith("image/") } ?: return null
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > maxEdge) {
            options.inSampleSize *= 2
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        return InlineImage(bytes, mime, bitmap)
    }

    suspend fun fetchBitmap(urlOrDataUri: String): Bitmap = store.sessionEpoch.io { ticket ->
        val cacheKey = "$ticket:$urlOrDataUri"
        bitmapCache.get(cacheKey)?.let { return@io it }
        val bitmap = renewing { loadInlineImage(ticket, urlOrDataUri, maxEdge = 2048) }.bitmap
        store.sessionEpoch.write(ticket) { bitmapCache.put(cacheKey, bitmap) }
        bitmap
    }

    internal class SavedImage(val uri: Uri, val name: String, val mime: String)

    internal suspend fun saveImageToDownloads(
        context: Context,
        urlOrDataUri: String,
        suggestedName: String,
    ): SavedImage = store.sessionEpoch.io { ticket ->
        // Verify a sampled decode, but export the original bytes at full resolution.
        val image = renewing { loadInlineImage(ticket, urlOrDataUri, maxEdge = 256) }
        image.bitmap.recycle()
        val ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(image.mime)
            ?: image.mime.substringAfter('/')
        val finalName = "${suggestedName.substringBeforeLast('.')}.$ext"
        val uri = image.bytes.inputStream().use {
            exportDownload(context, ticket, finalName, image.mime, it, image.bytes.size.toLong())
        }
        SavedImage(uri, finalName, image.mime)
    }

    private suspend fun downloadToCacheFile(
        urlStr: String,
        destFile: File,
        followRedirects: Boolean,
        onProgress: (Float) -> Unit,
        name: String,
        converted: Boolean,
    ): File = renewing { fetchToFile(urlStr, destFile, followRedirects, onProgress, name, converted) }

    private suspend fun fetchToFile(
        urlStr: String,
        destFile: File,
        followRedirects: Boolean,
        onProgress: (Float) -> Unit,
        name: String,
        converted: Boolean,
    ): File = store.sessionEpoch.io { ticket ->
        val conn = open(ticket, urlStr, method = "GET", followRedirects = followRedirects, readTimeoutMs = 120_000)
        try {
            val code = conn.responseCode
            if (SchoolSession.sameOrigin(store.baseUrl, conn.url.toString()) &&
                SchoolSession.expired(code, conn.getHeaderField("Location"))
            ) throw SessionExpiredException()
            if (code !in 200..299) throw ApiException("下载失败（$code）")
            val total = conn.contentLengthLong
            destFile.parentFile?.mkdirs()
            conn.inputStream.use { input ->
                FileOutputStream(destFile).use { out ->
                    store.sessionEpoch.copyChecked(ticket, input, out, total, onProgress)
                }
            }
            validateAttachment(destFile, name, conn.contentType, converted, SchoolSession.sameOrigin(store.baseUrl, conn.url.toString()))
            destFile
        } finally {
            conn.disconnect()
        }
    }

    suspend fun downloadToDownloads(
        context: Context,
        file: UploadFile,
        onProgress: (Float) -> Unit = {},
    ): Uri = store.sessionEpoch.io { ticket ->
        withAttachment(file, 0, "", preview = false, onProgress) { local ->
            store.sessionEpoch.requireCurrent(ticket)
            val mime = android.webkit.MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(file.name.substringAfterLast('.', "").lowercase())
                ?: "application/octet-stream"
            local.inputStream().use { exportDownload(context, ticket, file.name, mime, it, local.length()) }
        }
    }

    private suspend fun exportDownload(
        context: Context,
        ticket: Long,
        name: String,
        mime: String,
        input: InputStream,
        size: Long,
    ): Uri {
        val epoch = store.sessionEpoch
        val safeName = File(name).name.takeUnless { it.isBlank() || it == "." || it == ".." } ?: "附件"
        epoch.requireCurrent(ticket)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/上理助手")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw ApiException("无法创建下载文件")
            epoch.publishDownload(
                ticket,
                stage = {
                    resolver.openOutputStream(uri)?.use { epoch.copyChecked(ticket, input, it, size) }
                        ?: throw ApiException("无法写入下载文件")
                },
                publish = {
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    if (resolver.update(uri, values, null, null) != 1) throw ApiException("无法发布下载文件")
                },
                discard = { resolver.delete(uri, null, null) },
            )
            return uri
        }

        // API 26–28 lack IS_PENDING. Stage on the same volume, outside the public downloads folder.
        @Suppress("DEPRECATION")
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "上理助手")
        val scratch = context.externalCacheDir ?: throw ApiException("外部存储不可用")
        val target = epoch.exportLegacy(ticket, scratch, dir, safeName, input, size)
        return androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target)
    }

    // ---------- JSON 辅助解析 ----------

    private fun copyWithProgress(
        input: InputStream,
        out: java.io.OutputStream,
        total: Long,
        onProgress: (Float) -> Unit,
    ) {
        val buf = ByteArray(16 * 1024)
        var done = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            done += n
            if (total > 0L) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
        }
        onProgress(1f)
    }

    private fun parseUploads(arr: JsonArray): List<UploadFile> =
        arr.mapNotNull { el ->
            val u = el.asJsonObjectOrNull() ?: return@mapNotNull null
            if (u.bool("deleted")) return@mapNotNull null
            UploadFile(
                id = u.lng("id"),
                referenceId = u.lngOrNull("reference_id"),
                name = u.str("name") ?: "附件",
                size = u.lng("size"),
                type = u.str("type") ?: "",
                allowDownload = u.bool("allow_download", default = true),
                key = u.str("key") ?: "",
                source = u.str("source") ?: "",
            )
        }

    private fun JsonElement?.asJsonObjectOrNull(): JsonObject? =
        if (this != null && isJsonObject) asJsonObject else null

    private fun JsonObject.str(key: String): String? =
        get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString

    private fun JsonObject.lng(key: String): Long =
        get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asLong ?: 0L

    private fun JsonObject.lngOrNull(key: String): Long? =
        get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asLong?.takeIf { it > 0L }

    private fun JsonObject.int(key: String): Int =
        get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asInt ?: 0

    private fun JsonObject.bool(key: String, default: Boolean = false): Boolean =
        get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asBoolean ?: default

    private fun JsonObject.obj(key: String): JsonObject? =
        get(key)?.asJsonObjectOrNull()

    private fun JsonObject.arr(key: String): JsonArray =
        get(key)?.takeIf { it.isJsonArray }?.asJsonArray ?: JsonArray()
}

data class RollcallDetail(
    val id: Long,
    val courseId: Long,
    val courseName: String,
    /** `/lite` 返回的 `use_beacon`；字段缺失时为 null。 */
    val useBeacon: Boolean?,
    val title: String,
)
