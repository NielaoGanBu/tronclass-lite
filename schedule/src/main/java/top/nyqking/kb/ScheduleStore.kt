package top.nyqking.kb

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.io.FileNotFoundException
import java.time.Instant
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** 原生界面和桌面小组件共读同一份私有缓存。保留 1.3 的文件位置，并扩展本机调课/加课与课程备忘。 */
object ScheduleStore {
    private fun file(ctx: Context) = AtomicFile(File(ctx.noBackupFilesDir, "schedule.json"))

    class Saved internal constructor(internal val payload: JSONObject, calendar: SchoolCalendar) {
        val schedule = Schedule.parse(payload, calendar)
        val username: String = payload.optString("username")
        val savedAt: Instant? = payload.optLong("savedAt").takeIf { it > 0 }?.let(Instant::ofEpochMilli)
            ?: runCatching { Instant.parse(payload.getJSONObject("data").getString("fetchedAt")) }.getOrNull()
    }

    private fun calendarFor(ctx: Context, payload: JSONObject) =
        if (Schedule.schoolOf(payload.getJSONObject("data")) == "usst") SchoolCalendar.get(ctx) else SchoolCalendar.EMPTY

    internal fun hasSnapshot(ctx: Context): Boolean = file(ctx).baseFile.exists()

    private var cached: Schedule? = null

    @Synchronized
    fun load(ctx: Context): Schedule? {
        cached?.let { if (!it.isUsst || it.calendar === SchoolCalendar.get(ctx)) return it }
        return read(ctx)?.schedule
    }

    @Synchronized
    fun read(ctx: Context): Saved? = try {
        val payload = JSONObject(file(ctx).readFully().toString(Charsets.UTF_8))
        Saved(payload, calendarFor(ctx, payload)).also { cached = it.schedule }
    } catch (_: FileNotFoundException) {
        null
    } catch (error: Exception) {
        Log.w("ScheduleStore", "Unable to read cached schedule", error)
        null
    }

    @Synchronized
    fun save(ctx: Context, data: JSONObject, username: String): Saved {
        if (!isUsstProfile(data, username)) throw ScheduleApi.Rejected("仅支持上海理工大学的课表")
        val old = read(ctx)
        if (old != null && !sameProfile(old.payload, data, username)) throw ScheduleApi.Rejected("切换学号请先备份并退出当前账号")
        val payload = merge(old?.payload, data, username)
        return write(ctx, payload)
    }

    // 早期上理版没有 school 字段。带 @ 前缀的导入账号不可用于上理教务查询。
    internal fun isUsstProfile(data: JSONObject, username: String): Boolean =
        Schedule.schoolOf(data) == "usst" && !username.trim().startsWith("@")

    internal fun sameProfile(old: JSONObject, data: JSONObject, username: String): Boolean {
        if (old.optString("username") != username) return false
        val previous = old.optJSONObject("data") ?: return false
        val school = Schedule.schoolOf(data)
        if (school != Schedule.schoolOf(previous)) return false
        if (school == "usst" && !username.startsWith("@")) return true
        if (previous.optString("customSite") != data.optString("customSite")) return false
        val id = data.optString("scheduleId")
        return id.isNotBlank() && !data.isNull("scheduleId") && id == previous.optString("scheduleId")
    }

    internal fun merge(old: JSONObject?, data: JSONObject, username: String): JSONObject {
        fun term(obj: JSONObject?): String? {
            val t = obj?.optJSONObject("term") ?: return null
            val year = t.optString("xnm").takeIf { it.matches(Regex("20[0-9]{2}")) } ?: return null
            val raw = if (!obj.isNull("rawTermCode")) obj.optString("rawTermCode") else ""
            if (raw.isNotBlank()) return "$year-raw:$raw"
            return t.optString("xqm").takeIf { it in listOf("3", "12", "16") }?.let { "$year-$it" }
        }
        val key = term(data) ?: throw ScheduleApi.Rejected("学期信息异常，已保留原课表")
        val courses = data.optJSONArray("courses") ?: throw ScheduleApi.Rejected("课表格式异常")
        if (courses.length() == 0 && (old != null || username.startsWith("@")))
            throw ScheduleApi.Rejected("本次返回空课表，已保留原课表，请稍后重试")
        val prior = old?.takeIf { sameProfile(it, data, username) }
        val before = prior?.optJSONObject("data")
        val previousKey = term(before)
        val archive = prior?.optJSONObject("terms")?.let { JSONObject(it.toString()) } ?: JSONObject()
        val fields = listOf("must", "custom", "overrides", "notes")
        if (previousKey != null && previousKey != key) {
            val snapshot = JSONObject()
            fields.forEach { snapshot.put(it, prior?.opt(it)) }
            archive.put(previousKey, snapshot)
        }
        val local = if (previousKey == key) prior else archive.optJSONObject(key)
        archive.remove(key)
        if (previousKey == key && before != null) {
            if (data.isNull("calendar")) data.put("calendar", before.optJSONObject("calendar"))
            if (data.isNull("periods")) data.put("periods", before.optJSONArray("periods"))
            if (data.isNull("exams") && before.optJSONArray("exams") != null) {
                data.put("exams", before.optJSONArray("exams")).put("examsStale", true)
            }
        }
        val payload = JSONObject().put("data", data).put("username", username)
            .put("terms", archive).put("savedAt", System.currentTimeMillis())
        fields.forEach { payload.put(it, local?.opt(it)) }
        return payload
    }

    @Synchronized
    fun restoreRaw(ctx: Context, payload: JSONObject): Saved = write(ctx, JSONObject(payload.toString()))

    @Synchronized
    fun mark(ctx: Context, course: Schedule.Course, week: Int, value: Schedule.Mark?): Saved {
        val previous = checkNotNull(read(ctx))
        val current = previous.schedule.markFor(course, week)
        val payload = previous.payload
        val must = payload.optJSONObject("must") ?: JSONObject()
        val all = must.optJSONObject("all") ?: JSONObject()
        val one = must.optJSONObject("one") ?: JSONObject()
        val key = Schedule.occurrenceKey(course, week)

        if (value != null || current?.single == true) one.remove(key)
        if (current?.single == false && (value == null || value.single)) all.remove(course.name)
        when (value?.single) {
            true -> one.put(key, value.reason)
            false -> all.put(course.name, value.reason)
            null -> Unit
        }
        return write(ctx, payload.put("must", must.put("all", all).put("one", one)))
    }

    /** 保存或清除某一节的临时调课（改教室 / 改时间 / 标停课） */
    @Synchronized
    fun saveOverride(ctx: Context, course: Schedule.Course, week: Int, override: Schedule.SessionOverride?): Saved {
        val previous = checkNotNull(read(ctx))
        val payload = previous.payload
        val overrides = payload.optJSONObject("overrides") ?: JSONObject()
        val key = Schedule.occurrenceKey(course, week)
        if (override == null || override.isEmpty) {
            overrides.remove(key)
        } else {
            val obj = JSONObject()
                .put("cancelled", override.cancelled)
                .put("room", override.room.trim())
                .put("note", override.note.trim())
            override.day?.let { obj.put("day", it) }
            override.startSection?.let { obj.put("startSection", it) }
            override.endSection?.let { obj.put("endSection", it) }
            overrides.put(key, obj)
        }
        return write(ctx, payload.put("overrides", overrides))
    }

    private fun customJson(course: Schedule.Course, id: String, group: String): JSONObject {
        val sortedWeeks = course.weeks.filter { it > 0 }.sorted()
        val weeksLabel = course.weeksText.ifBlank { CourseEditor.storageWeeksText(sortedWeeks.toSet()) }
        return JSONObject()
            .put("customId", id)
            .put("group", group)
            .put("name", course.name.trim())
            .put("room", course.room.trim())
            .put("teacher", course.teacher.trim())
            .put("day", course.day)
            .put("startSection", course.startSection)
            .put("endSection", course.endSection)
            .put("weeks", JSONArray(sortedWeeks))
            .put("weeksText", weeksLabel)
            .put("campus", course.campus.trim())
            .put("credit", course.credit.trim())
    }

    /**
     * 保存一门自定义课（可以有多个上课时间）。[groupId] 非空时先删掉这门课原来的所有时间再写入，
     * 返回新课表和这门课的 group。
     */
    @Synchronized
    fun saveCustomGroup(ctx: Context, groupId: String?, courses: List<Schedule.Course>): Pair<Saved, String> {
        val previous = checkNotNull(read(ctx))
        val payload = previous.payload
        val existing = payload.optJSONArray("custom") ?: JSONArray()
        val group = groupId ?: UUID.randomUUID().toString()
        val next = JSONArray()
        for (i in 0 until existing.length()) {
            val item = existing.optJSONObject(i) ?: continue
            val itemGroup = item.optString("group").ifEmpty { item.optString("customId") }
            if (groupId == null || itemGroup != groupId) next.put(item)
        }
        courses.forEach { c -> next.put(customJson(c, UUID.randomUUID().toString(), group)) }
        return write(ctx, payload.put("custom", next)) to group
    }

    @Synchronized
    fun deleteCustomGroup(ctx: Context, groupId: String): Saved {
        val previous = checkNotNull(read(ctx))
        val payload = previous.payload
        val existing = payload.optJSONArray("custom") ?: JSONArray()
        val next = JSONArray()
        for (i in 0 until existing.length()) {
            val item = existing.optJSONObject(i) ?: continue
            if (item.optString("group").ifEmpty { item.optString("customId") } != groupId) next.put(item)
        }
        return write(ctx, payload.put("custom", next))
    }

    /** 自定义课的快照，用于“撤销” */
    @Synchronized
    fun customSnapshot(ctx: Context): JSONArray =
        JSONArray((read(ctx)?.payload?.optJSONArray("custom") ?: JSONArray()).toString())

    @Synchronized
    fun restoreCustom(ctx: Context, snapshot: JSONArray): Saved {
        val previous = checkNotNull(read(ctx))
        return write(ctx, previous.payload.put("custom", JSONArray(snapshot.toString())))
    }

    /** 新增或编辑一门手动添加的自定义课程（单个上课时间） */
    @Synchronized
    fun upsertCustomCourse(ctx: Context, course: Schedule.Course): Saved {
        val previous = checkNotNull(read(ctx))
        val payload = previous.payload
        val existing = payload.optJSONArray("custom") ?: JSONArray()
        val id = course.customId.ifBlank { UUID.randomUUID().toString() }
        val obj = customJson(course, id, course.customGroup.ifBlank { id })
        val next = JSONArray()
        var replaced = false
        for (i in 0 until existing.length()) {
            val item = existing.optJSONObject(i) ?: continue
            if (item.optString("customId") == id) {
                next.put(obj)
                replaced = true
            } else {
                next.put(item)
            }
        }
        if (!replaced) next.put(obj)
        return write(ctx, payload.put("custom", next))
    }

    @Synchronized
    fun deleteCustomCourse(ctx: Context, customId: String): Saved {
        val previous = checkNotNull(read(ctx))
        val payload = previous.payload
        val existing = payload.optJSONArray("custom") ?: JSONArray()
        val next = JSONArray()
        for (i in 0 until existing.length()) {
            val item = existing.optJSONObject(i) ?: continue
            if (item.optString("customId") != customId) next.put(item)
        }
        return write(ctx, payload.put("custom", next))
    }

    /** 保存单门课的轻档案（考核比例、群号/邀请码、个人备忘） */
    @Synchronized
    fun saveNote(ctx: Context, courseName: String, note: Schedule.CourseNote?): Saved {
        val previous = checkNotNull(read(ctx))
        val payload = previous.payload
        val notes = payload.optJSONObject("notes") ?: JSONObject()
        if (note == null || note.isEmpty) {
            notes.remove(courseName)
        } else {
            notes.put(
                courseName,
                JSONObject()
                    .put("grading", note.grading.trim())
                    .put("groupCode", note.groupCode.trim())
                    .put("memo", note.memo.trim()),
            )
        }
        return write(ctx, payload.put("notes", notes))
    }

    @Synchronized
    fun clear(ctx: Context) {
        cached = null
        file(ctx).delete()
    }

    private fun write(ctx: Context, payload: JSONObject): Saved {
        val saved = Saved(payload, calendarFor(ctx, payload))
        val target = file(ctx)
        val writer = target.startWrite()
        try {
            writer.write(payload.toString().toByteArray(Charsets.UTF_8))
            target.finishWrite(writer)
        } catch (error: Exception) {
            target.failWrite(writer)
            throw error
        }
        cached = saved.schedule
        return saved
    }
}
