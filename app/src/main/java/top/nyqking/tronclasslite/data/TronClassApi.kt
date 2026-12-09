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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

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

        private val bitmapCache = object : LruCache<String, Bitmap>(24 * 1024) {
            override fun sizeOf(key: String, value: Bitmap): Int =
                (value.allocationByteCount / 1024).coerceAtLeast(1)
        }
    }

    private fun currentCookie(url: String): String {
        val cmCookie = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull().orEmpty()
        return cmCookie.ifBlank { store.cookie }
    }

    private fun open(
        urlStr: String,
        method: String = "GET",
        jsonBody: String? = null,
        followRedirects: Boolean = false,
        readTimeoutMs: Int = 25_000,
    ): HttpURLConnection {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 15_000
        conn.readTimeout = readTimeoutMs
        conn.instanceFollowRedirects = followRedirects
        conn.setRequestProperty("User-Agent", UA)
        conn.setRequestProperty("Accept", "application/json, text/plain, */*")
        val cookie = currentCookie(urlStr)
        if (cookie.isNotBlank()) conn.setRequestProperty("Cookie", cookie)
        if (jsonBody != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        return conn
    }

    private fun syncSetCookies(urlStr: String, conn: HttpURLConnection) {
        val cm = runCatching { CookieManager.getInstance() }.getOrNull() ?: return
        val headers = conn.headerFields.entries
            .filter { it.key?.equals("Set-Cookie", ignoreCase = true) == true }
            .flatMap { it.value }
        for (sc in headers) {
            runCatching { cm.setCookie(urlStr, sc) }
        }
        if (headers.isNotEmpty()) {
            runCatching { cm.flush() }
            runCatching { cm.getCookie(store.baseUrl) }.getOrNull()?.takeIf { it.isNotBlank() }?.let {
                store.cookie = it
            }
        }
    }

    private fun readBody(conn: HttpURLConnection): String {
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        return stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
    }

    private suspend fun apiJson(
        path: String,
        method: String = "GET",
        jsonBody: String? = null,
    ): JsonElement = withContext(Dispatchers.IO) {
        val url = "${store.baseUrl}$path"
        val conn = open(url, method = method, jsonBody = jsonBody, followRedirects = false)
        try {
            if (jsonBody != null) {
                conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            }
            val status = conn.responseCode
            syncSetCookies(url, conn)
            if (status == 401 || status in 300..399) {
                throw SessionExpiredException()
            }
            val body = readBody(conn)
            if (status !in 200..299) {
                val obj = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull()
                val msg = obj?.str("message") ?: obj?.str("error")
                throw ApiException(msg?.takeIf { it.length < 120 } ?: "请求失败（$status）")
            }
            val ct = conn.contentType.orEmpty().lowercase()
            if (body.isBlank()) return@withContext JsonObject()
            if (!ct.contains("json") && body.trimStart().startsWith("<")) {
                throw SessionExpiredException()
            }
            JsonParser.parseString(body)
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun putExpectResult(path: String, jsonBody: String): Pair<Int, JsonObject?> =
        withContext(Dispatchers.IO) {
            val url = "${store.baseUrl}$path"
            val conn = open(url, method = "PUT", jsonBody = jsonBody, followRedirects = false)
            try {
                conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
                val status = conn.responseCode
                syncSetCookies(url, conn)
                if (status == 401 || status in 300..399) {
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

    suspend fun verifySession(): UserInfo = withContext(Dispatchers.IO) {
        // 先探活 /api/my-semesters 验证是否已登录，再从 /user/index 读取 #userId
        val probe = open("${store.baseUrl}/api/my-semesters", followRedirects = false)
        try {
            val code = probe.responseCode
            syncSetCookies("${store.baseUrl}/api/my-semesters", probe)
            if (code == 401 || code in 300..399) throw SessionExpiredException()
            val body = readBody(probe)
            if (code !in 200..299 || body.trimStart().startsWith("<")) throw SessionExpiredException()
        } finally {
            probe.disconnect()
        }

        var uid = store.userId
        var uname = store.userName
        val htmlConn = open("${store.baseUrl}/user/index", followRedirects = true)
        try {
            val html = readBody(htmlConn)
            val idMatch = Regex("""id=["']userId["'][^>]*data-id=["'](\d+)["']""").find(html)
                ?: Regex("""data-id=["'](\d+)["'][^>]*id=["']userId["']""").find(html)
                ?: Regex("""userId["']?\s*[:=]\s*["']?(\d{4,})""").find(html)
            idMatch?.groupValues?.getOrNull(1)?.toLongOrNull()?.let { uid = it }

            val nameMatch = Regex("""id=["']userName["'][^>]*value=["']([^"']+)["']""").find(html)
                ?: Regex("""data-name=["']([^"']+)["']""").find(html)
                ?: Regex("""class=["'][^"']*user-name[^"']*["'][^>]*>([^<]+)<""").find(html)
            nameMatch?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }?.let { uname = it }
        } finally {
            htmlConn.disconnect()
        }

        if (uid > 0L) store.userId = uid
        if (uname.isNotBlank()) store.userName = uname
        UserInfo(id = uid, name = uname.ifBlank { "同学" })
    }

    // ---------- 学期与课程 ----------

    suspend fun semesters(): List<Semester> {
        val root = apiJson("/api/my-semesters").asJsonObjectOrNull() ?: return emptyList()
        return root.arr("semesters").mapNotNull { el ->
            val o = el.asJsonObjectOrNull() ?: return@mapNotNull null
            Semester(
                id = o.lng("id"),
                name = o.str("name") ?: "学期",
                isActive = o.bool("is_active"),
            )
        }
    }

    suspend fun courses(semesterId: Long?): List<Course> {
        val out = mutableListOf<Course>()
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
            val root = apiJson("/api/my-courses", method = "POST", jsonBody = payload.toString()).asJsonObjectOrNull()
                ?: break
            root.arr("courses").forEach { el ->
                val c = el.asJsonObjectOrNull() ?: return@forEach
                val full = c.str("display_name") ?: c.str("name") ?: ""
                val dept = c.obj("department")?.str("name") ?: ""
                val instructors = c.arr("instructors").mapNotNull { it.asJsonObjectOrNull()?.str("name") }
                out.add(
                    Course(
                        id = c.lng("id"),
                        name = Fmt.shortCourseName(full),
                        fullName = full,
                        code = c.str("course_code") ?: "",
                        department = dept,
                        instructors = instructors,
                        semesterId = c.lngOrNull("semester_id"),
                    ),
                )
            }
            val pages = root.int("pages")
            if (pages <= 0 || page >= pages) break
        }
        return out
    }

    // ---------- 待办作业 ----------

    suspend fun todos(): List<TodoItem> {
        val root = apiJson("/api/todos").asJsonObjectOrNull() ?: return emptyList()
        return root.arr("todo_list").mapNotNull { el ->
            val t = el.asJsonObjectOrNull() ?: return@mapNotNull null
            TodoItem(
                id = t.lng("id"),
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

    suspend fun todayRollcalls(courses: List<Course>, forceScan: Boolean = false): List<RollcallItem> = coroutineScope {
        val courseNameById = courses.associate { it.id to it.name }

        // 1) 主通道：官方 App 实时监测全局进行中点名（扫码 / 数字 / 雷达 / 自主，不依赖课表槽位）
        val radarDef = async {
            runCatching { apiJson("/api/radar/rollcalls?api_version=1.1.0").asJsonObjectOrNull() }.getOrNull()
        }
        // 2) 课表点名：获取当日课表内已开启及已结束的点名历史
        val timetableDef = async {
            if (courses.isEmpty()) {
                null
            } else {
                val qs = buildString {
                    courses.forEach { append("course_ids[]=${it.id}&") }
                    append("rollcall_date=${Fmt.shanghaiToday()}")
                }
                runCatching { apiJson("/api/timetable_rollcalls?$qs").asJsonObjectOrNull() }.getOrNull()
            }
        }

        val merged = linkedMapOf<Long, RollcallItem>()

        timetableDef.await()?.arr("rollcalls")?.forEach { el ->
            val r = el.asJsonObjectOrNull() ?: return@forEach
            val cid = r.lng("course_id").takeIf { it > 0L } ?: r.lng("courseId")
            val item = parseRollcall(r, cid, courseNameById[cid] ?: "")
            if (item.id > 0L) merged[item.id] = item
        }

        radarDef.await()?.arr("rollcalls")?.forEach { el ->
            val r = el.asJsonObjectOrNull() ?: return@forEach
            val radarItem = parseOngoingRadarRollcall(r, courseNameById)
            if (radarItem.id > 0L) {
                val existing = merged[radarItem.id]
                merged[radarItem.id] = if (existing == null) {
                    radarItem
                } else {
                    radarItem.copy(
                        courseId = radarItem.courseId.takeIf { it > 0L } ?: existing.courseId,
                        courseName = radarItem.courseName.ifBlank { existing.courseName },
                        title = radarItem.title.ifBlank { existing.title },
                        kind = if (radarItem.kind != RollcallKind.UNKNOWN) radarItem.kind else existing.kind,
                        startAt = radarItem.startAt ?: existing.startAt,
                        endAt = radarItem.endAt ?: existing.endAt,
                        useBeacon = radarItem.useBeacon || existing.useBeacon,
                    )
                }
            }
        }

        // 3) 用户主动手动刷新且尚未发现进行中点名时，并发扫描各课程进行中接口兜底
        val hasLiveNow = merged.values.any { Fmt.attendanceBucket(it) == Fmt.AttendanceBucket.IN_PROGRESS }
        if (forceScan && !hasLiveNow && courses.isNotEmpty()) {
            val extra = courses.take(12).map { c ->
                async {
                    val root = runCatching {
                        apiJson("/api/course/${c.id}/student-onprogress-rollcalls").asJsonObjectOrNull()
                    }.getOrNull()
                    root?.arr("rollcalls")?.mapNotNull { el ->
                        val r = el.asJsonObjectOrNull() ?: return@mapNotNull null
                        val item = parseRollcall(r, c.id, c.name, defaultSessionStatus = "in_progress")
                        item.takeIf { it.id > 0L }
                    }.orEmpty()
                }
            }
            extra.forEach { d ->
                d.await().forEach { item ->
                    merged.putIfAbsent(item.id, item)
                }
            }
        }

        merged.values.sortedWith(
            compareBy<RollcallItem> {
                if (Fmt.attendanceBucket(it) == Fmt.AttendanceBucket.IN_PROGRESS) 0 else 1
            }.thenByDescending { it.startAt.orEmpty() }
                .thenByDescending { it.id },
        )
    }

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
            val item = parseRollcall(r, courseId, courseName)
            if (item.id > 0L) merged[item.id] = item
        }
        ongoingDef.await()?.arr("rollcalls")?.forEach { el ->
            val r = el.asJsonObjectOrNull() ?: return@forEach
            val item = parseRollcall(r, courseId, courseName, defaultSessionStatus = "in_progress")
            if (item.id > 0L) {
                val existing = merged[item.id]
                merged[item.id] = if (existing == null || Fmt.attendanceBucket(item) == Fmt.AttendanceBucket.IN_PROGRESS) {
                    item
                } else {
                    existing
                }
            }
        }

        merged.values.sortedWith(
            compareBy<RollcallItem> {
                if (Fmt.attendanceBucket(it) == Fmt.AttendanceBucket.IN_PROGRESS) 0 else 1
            }.thenByDescending { it.startAt.orEmpty() }
                .thenByDescending { it.id },
        )
    }

    suspend fun rollcallDetail(rollcallId: Long, fallbackCourseName: String = ""): RollcallDetail? {
        val raw = runCatching { apiJson("/api/rollcall/$rollcallId/student_rollcalls").asJsonObjectOrNull() }.getOrNull()
            ?: return null
        val lite = runCatching { apiJson("/api/rollcall/$rollcallId/lite").asJsonObjectOrNull() }.getOrNull()
        val cid = raw.lng("course_id").takeIf { it > 0 } ?: raw.obj("course")?.lng("id") ?: 0L
        return RollcallDetail(
            id = rollcallId,
            courseId = cid,
            courseName = fallbackCourseName,
            kind = parseRollcallKind(raw),
            status = raw.str("status") ?: "unknown",
            numberCode = raw.str("number_code")?.takeIf { it.isNotBlank() },
            useBeacon = lite?.bool("use_beacon") == true,
            title = raw.str("title") ?: "",
        )
    }

    suspend fun answerNumberRollcall(rollcallId: Long, code: String): AnswerOutcome {
        val body = JsonObject().apply { addProperty("numberCode", code.trim()) }.toString()
        val (status, resObj) = putExpectResult("/api/rollcall/$rollcallId/answer_number_rollcall", body)
        return interpretAnswer(status, resObj, "数字点名签到成功")
    }

    suspend fun answerQrRollcall(rollcallId: Long, qrData: String): AnswerOutcome {
        val body = JsonObject().apply {
            addProperty("data", qrData)
            addProperty("deviceId", deviceId)
        }.toString()
        val (status, resObj) = putExpectResult("/api/rollcall/$rollcallId/answer_qr_rollcall", body)
        return interpretAnswer(status, resObj, "扫码签到成功")
    }

    suspend fun answerSelfRollcall(rollcallId: Long): AnswerOutcome {
        val (status, resObj) = putExpectResult("/api/rollcall/$rollcallId/answer_self_registration_rollcall", "{}")
        return interpretAnswer(status, resObj, "自主签到成功")
    }

    suspend fun answerRadarRollcall(
        rollcallId: Long,
        lat: Double,
        lng: Double,
        accuracy: Float,
        beaconMessage: String? = null,
        beaconTimestampMs: Long? = null,
    ): AnswerOutcome {
        val (gcjLat, gcjLng) = GeoCrypto.toGcj02(lat, lng)
        val uid = store.userId
        val payload = JsonObject().apply {
            addProperty("deviceId", deviceId)
            if (!beaconMessage.isNullOrBlank() && beaconTimestampMs != null && uid > 0L) {
                addProperty(
                    "radarSignal",
                    GeoCrypto.radarSignalOf(beaconMessage, deviceId, uid, beaconTimestampMs),
                )
            }
            addProperty("latitude", gcjLat)
            addProperty("longitude", gcjLng)
            addProperty("accuracy", accuracy.takeIf { it > 0f } ?: 8f)
            addProperty("altitude", 0)
            addProperty("altitudeAccuracy", 0)
            addProperty("heading", 0)
            addProperty("speed", 0)
        }
        val (status, resObj) = putExpectResult("/api/rollcall/$rollcallId/answer?api_version=1.76", payload.toString())
        return interpretAnswer(status, resObj, "雷达签到成功")
    }

    private fun interpretAnswer(status: Int, body: JsonObject?, okText: String): AnswerOutcome {
        if (status in 200..299) {
            val st = body?.str("status")
            if (st == null || st == "on_call" || st == "on_call_fine" || st == "late") {
                return AnswerOutcome(true, if (st == "late") "已签到（迟到）" else okText)
            }
        }
        val errCode = body?.str("error_code") ?: body?.str("errorCode")
        val msg = body?.str("message")
        return AnswerOutcome(false, Fmt.explainRollcallError(status, errCode, msg))
    }

    private fun parseOngoingRadarRollcall(r: JsonObject, courseNameById: Map<Long, String>): RollcallItem {
        val rid = r.lng("rollcall_id").takeIf { it > 0L } ?: r.lng("id")
        val cid = r.lng("course_id").takeIf { it > 0L } ?: r.lng("courseId")
        val cTitle = Fmt.shortCourseName(r.str("course_title").orEmpty())
            .ifBlank { courseNameById[cid].orEmpty() }
        val rawStatus = r.str("status").orEmpty()
        val answered = rawStatus.lowercase() in setOf(
            "on_call_fine", "on_call", "on_call_arrive_late",
            "on_call_leave_early", "on_call_arrive_late_leave_early", "attended",
        )
        return RollcallItem(
            id = rid,
            courseId = cid,
            courseName = cTitle,
            title = r.str("title") ?: "",
            kind = parseRollcallKind(r),
            status = if (answered) rawStatus else "in_progress",
            studentStatus = if (answered) "on_call" else "absent",
            sessionStatus = "in_progress",
            startAt = r.str("rollcall_time") ?: r.str("created_at"),
            endAt = r.str("end_time"),
            useBeacon = r.bool("use_beacon"),
            numberCode = r.str("number_code")?.takeIf { it.isNotBlank() },
        )
    }

    private fun parseRollcall(
        r: JsonObject,
        courseId: Long,
        courseName: String,
        defaultSessionStatus: String = "",
    ): RollcallItem {
        val rid = r.lng("rollcall_id").takeIf { it > 0L } ?: r.lng("id")
        val sessionStatus = r.str("rollcall_status")?.takeIf { it.isNotBlank() } ?: defaultSessionStatus
        val studentStatus = r.str("student_status").orEmpty()
        val rawStatus = r.str("status").orEmpty()
        val statusDetail = r.str("student_status_detail").orEmpty()
        val effectiveStatus = when {
            sessionStatus == "in_progress" && studentStatus != "on_call" &&
                (rawStatus.isBlank() || rawStatus == "absent" || rawStatus == "in_progress") -> "in_progress"
            rawStatus.isNotBlank() && rawStatus != "finished" && rawStatus != "in_progress" -> rawStatus
            studentStatus.isNotBlank() -> studentStatus
            rawStatus.isNotBlank() -> rawStatus
            else -> "unknown"
        }
        return RollcallItem(
            id = rid,
            courseId = courseId,
            courseName = courseName,
            title = r.str("title") ?: "",
            kind = parseRollcallKind(r),
            status = effectiveStatus,
            studentStatus = studentStatus,
            sessionStatus = sessionStatus,
            statusDetail = statusDetail,
            startAt = r.str("rollcall_time") ?: r.str("created_at"),
            endAt = r.str("end_time"),
            useBeacon = r.bool("use_beacon"),
            numberCode = r.str("number_code")?.takeIf { it.isNotBlank() },
        )
    }

    private fun parseRollcallKind(r: JsonObject): RollcallKind {
        if (r.bool("is_radar")) return RollcallKind.RADAR
        if (r.bool("is_number")) return RollcallKind.NUMBER
        val source = r.str("source")?.lowercase().orEmpty()
        val type = r.str("type")?.lowercase().orEmpty()
        return when {
            source == "radar" || type == "radar" -> RollcallKind.RADAR
            source == "number" || type == "number" -> RollcallKind.NUMBER
            source == "qr" || type == "qr" || type == "qr_rollcall" -> RollcallKind.QR
            source == "self_registration" || type == "self_registration" -> RollcallKind.SELF_REGISTRATION
            source == "manual" || type == "another" -> RollcallKind.MANUAL
            else -> RollcallKind.UNKNOWN
        }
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
    ): UploadFile = withContext(Dispatchers.IO) {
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
            val conn = open(fullUploadUrl, method = "PUT", readTimeoutMs = 120_000)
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

            val conn = open(fullUploadUrl, method = "PUT", readTimeoutMs = 120_000)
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

    suspend fun resolvePreviewSource(
        file: UploadFile,
        referId: Long,
        referType: String,
    ): PreviewSource {
        val ext = file.name.substringAfterLast('.', "").lowercase()
        val blobUrl = attachmentBlobUrl(file)

        if (ext in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")) {
            return PreviewSource.ImageUrl(blobUrl)
        }
        if (ext in setOf("txt", "md", "csv", "json", "xml", "log", "py", "java", "kt", "c", "cpp", "h", "js", "ts", "html", "css", "sql", "yaml", "yml")) {
            return PreviewSource.TextUrl(blobUrl)
        }

        // 先询问学校文档转换接口（Word/PPT/PDF）
        val query = "preview=true&refer_id=$referId&refer_type=${URLEncoder.encode(referType, "UTF-8")}"
        val docPath = if (file.referenceId != null && file.referenceId > 0L) {
            "/api/uploads/reference/document/${file.referenceId}/url?$query"
        } else {
            "/api/uploads/document/${file.id}/url?preview=true"
        }
        val target = runCatching { apiJson(docPath).asJsonObjectOrNull() }.getOrNull()
        val status = target?.str("status")
        val targetUrl = target?.str("url")

        if (status == "processing") {
            return if (ext == "pdf") {
                PreviewSource.PdfUrl(blobUrl, followRedirects = true)
            } else {
                PreviewSource.Unsupported("学校系统正在转码该文档，可先下载原文件用其他应用打开")
            }
        }
        if (!targetUrl.isNullOrBlank()) {
            val full = if (targetUrl.startsWith("http")) targetUrl else "${store.baseUrl}$targetUrl"
            return PreviewSource.PdfUrl(full, followRedirects = file.referenceId == null)
        }
        if (ext == "pdf") {
            return PreviewSource.PdfUrl(blobUrl, followRedirects = true)
        }
        return PreviewSource.Unsupported("学校未提供此格式的在线预览，请下载后查看")
    }

    fun attachmentBlobUrl(file: UploadFile): String =
        if (file.referenceId != null && file.referenceId > 0L) {
            "${store.baseUrl}/api/uploads/reference/${file.referenceId}/blob"
        } else {
            "${store.baseUrl}/api/uploads/${file.id}/blob"
        }

    suspend fun fetchBitmap(urlOrDataUri: String): Bitmap? = withContext(Dispatchers.IO) {
        bitmapCache.get(urlOrDataUri)?.let { return@withContext it }

        val bytes: ByteArray = if (urlOrDataUri.startsWith("data:image", ignoreCase = true)) {
            val comma = urlOrDataUri.indexOf(',')
            if (comma < 0) return@withContext null
            runCatching { Base64.decode(urlOrDataUri.substring(comma + 1), Base64.DEFAULT) }.getOrNull()
                ?: return@withContext null
        } else {
            val conn = open(urlOrDataUri, method = "GET", followRedirects = true, readTimeoutMs = 30_000)
            conn.setRequestProperty("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
            conn.setRequestProperty("Referer", "${store.baseUrl}/")
            try {
                val code = conn.responseCode
                syncSetCookies(urlOrDataUri, conn)
                if (code !in 200..299) return@withContext null
                conn.inputStream.use { it.readBytes() }
            } finally {
                conn.disconnect()
            }
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

        var sample = 1
        while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return@withContext null
        bitmapCache.put(urlOrDataUri, bmp)
        bmp
    }

    suspend fun saveImageToDownloads(
        context: Context,
        urlOrDataUri: String,
        suggestedName: String,
    ): Uri = withContext(Dispatchers.IO) {
        val rawBytes: ByteArray
        val mime: String
        if (urlOrDataUri.startsWith("data:image", ignoreCase = true)) {
            val comma = urlOrDataUri.indexOf(',')
            if (comma < 0) throw ApiException("图片数据无效")
            val header = urlOrDataUri.substring(5, comma)
            mime = header.substringBefore(';').ifBlank { "image/png" }
            rawBytes = Base64.decode(urlOrDataUri.substring(comma + 1), Base64.DEFAULT)
        } else {
            val conn = open(urlOrDataUri, method = "GET", followRedirects = true, readTimeoutMs = 60_000)
            conn.setRequestProperty("Accept", "image/*,*/*;q=0.8")
            conn.setRequestProperty("Referer", "${store.baseUrl}/")
            try {
                val code = conn.responseCode
                if (code !in 200..299) throw ApiException("下载图片失败（$code）")
                mime = conn.contentType?.substringBefore(';')?.trim()?.ifBlank { "image/png" } ?: "image/png"
                rawBytes = conn.inputStream.use { it.readBytes() }
            } finally {
                conn.disconnect()
            }
        }

        val ext = when {
            mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
            mime.contains("webp") -> "webp"
            mime.contains("gif") -> "gif"
            else -> "png"
        }
        val finalName = if (suggestedName.contains('.')) suggestedName else "$suggestedName.$ext"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, finalName)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/TronClassLite")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw ApiException("无法创建下载文件")
            try {
                resolver.openOutputStream(uri)?.use { it.write(rawBytes) }
                    ?: throw ApiException("无法写入下载文件")
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "TronClassLite")
            dir.mkdirs()
            val target = File(dir, finalName)
            FileOutputStream(target).use { it.write(rawBytes) }
            Uri.fromFile(target)
        }
    }

    suspend fun downloadToCacheFile(
        urlStr: String,
        destFile: File,
        followRedirects: Boolean = true,
        onProgress: (Float) -> Unit = {},
    ): File = withContext(Dispatchers.IO) {
        val conn = open(urlStr, method = "GET", followRedirects = followRedirects, readTimeoutMs = 120_000)
        try {
            val code = conn.responseCode
            if (code == 401 || (!followRedirects && code in 300..399)) throw SessionExpiredException()
            if (code !in 200..299) throw ApiException("下载失败（$code）")
            val total = conn.contentLengthLong
            destFile.parentFile?.mkdirs()
            conn.inputStream.use { input ->
                FileOutputStream(destFile).use { out ->
                    copyWithProgress(input, out, total, onProgress)
                }
            }
            destFile
        } finally {
            conn.disconnect()
        }
    }

    suspend fun downloadToDownloads(
        context: Context,
        file: UploadFile,
        onProgress: (Float) -> Unit = {},
    ): Uri = withContext(Dispatchers.IO) {
        val url = attachmentBlobUrl(file)
        val conn = open(url, method = "GET", followRedirects = true, readTimeoutMs = 120_000)
        try {
            val code = conn.responseCode
            if (code == 401) throw SessionExpiredException()
            if (code !in 200..299) throw ApiException("下载失败（$code）")
            val total = conn.contentLengthLong.takeIf { it > 0L } ?: file.size
            val mime = conn.contentType?.substringBefore(';')?.trim()?.ifBlank { "application/octet-stream" }
                ?: "application/octet-stream"

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/TronClassLite")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw ApiException("无法创建下载文件")
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        conn.inputStream.use { input ->
                            copyWithProgress(input, out, total, onProgress)
                        }
                    } ?: throw ApiException("无法写入下载文件")
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    uri
                } catch (e: Exception) {
                    resolver.delete(uri, null, null)
                    throw e
                }
            } else {
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "TronClassLite")
                dir.mkdirs()
                val target = File(dir, file.name)
                conn.inputStream.use { input ->
                    FileOutputStream(target).use { out ->
                        copyWithProgress(input, out, total, onProgress)
                    }
                }
                Uri.fromFile(target)
            }
        } finally {
            conn.disconnect()
        }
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
    val kind: RollcallKind,
    val status: String,
    val numberCode: String?,
    val useBeacon: Boolean,
    val title: String,
)
