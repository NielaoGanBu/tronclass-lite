package top.nyqking.kb

import android.content.Context
import android.content.Intent
import java.io.File
import java.io.InputStream
import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject

/**
 * 换机 / 重装一键备份与恢复（纯本地 JSON 文件，不含任何密码）。
 * 打包课表、不得翘课标记、手动加课/临时调课、单门课备忘、日程作业、同学对比课表、成绩缓存与外观设置。
 */
object Backup {
    private const val VERSION = 2
    private const val APP_ID = "usst-kb"

    data class Summary(
        val exportedAt: String,
        val courseCount: Int,
        val customCount: Int,
        val overrideCount: Int,
        val mustCount: Int,
        val noteCount: Int,
        val agendaCount: Int,
        val friendCount: Int,
        val gradeCount: Int,
        val hasSchedule: Boolean,
    )

    fun exportJson(ctx: Context): String {
        val root = JSONObject()
            .put("app", APP_ID)
            .put("version", VERSION)
            .put("exportedAt", Instant.now().toString())

        ScheduleStore.read(ctx)?.payload?.let { root.put("schedule", it) }

        val agendaFile = File(ctx.filesDir, "agenda.json")
        if (agendaFile.exists()) {
            runCatching { root.put("agenda", JSONArray(agendaFile.readText(Charsets.UTF_8))) }
        }
        val friendsFile = File(ctx.filesDir, "friends.json")
        if (friendsFile.exists()) {
            runCatching { root.put("friends", JSONArray(friendsFile.readText(Charsets.UTF_8))) }
        }
        GradesStore.rawJson(ctx)?.let { root.put("grades", it) }
        root.put("appearance", AppearanceStore.toJson(ctx))

        val r = ClassReminders.readSettings(ctx)
        root.put(
            "reminders",
            JSONObject()
                .put("enabled", r.enabled)
                .put("leadMinutes", r.leadMinutes)
                .put("mustStrongEnabled", r.mustStrongEnabled)
                .put("mustExtraEarly", r.mustExtraEarly)
                .put("mustRing", r.mustRing)
                .put("liveEnabled", r.liveEnabled)
                .put("autoDnd", r.autoDnd),
        )
        return root.toString(2)
    }

    /** 用户选择的文件可能不是 JSON。按上限读取，避免一次性把大文件载入内存。 */
    internal fun readJson(input: InputStream): String = input.bufferedReader(Charsets.UTF_8).use { reader ->
        val text = StringBuilder()
        val chunk = CharArray(8192)
        while (true) {
            val n = reader.read(chunk)
            if (n < 0) break
            require(text.length + n <= 8 * 1024 * 1024) { "备份文件过大，请选择课表导出的 JSON 文件" }
            text.append(chunk, 0, n)
        }
        text.toString().removePrefix("\uFEFF")
    }

    fun inspect(jsonText: String): Summary {
        val root = JSONObject(jsonText)
        require(root.optString("app") == APP_ID && root.optInt("version") in 1..VERSION) {
            "这不是上理助手的备份文件"
        }
        val sch = root.optJSONObject("schedule")
        val data = sch?.optJSONObject("data")
        if (sch != null) {
            require(data != null && ScheduleStore.isUsstProfile(data, sch.optString("username"))) {
                "请使用上海理工大学的课表备份"
            }
            require(data.optJSONArray("courses") != null) { "备份中的课程数据不完整" }
        }
        val must = sch?.optJSONObject("must")
        val mustCount = (must?.optJSONObject("all")?.length() ?: 0) + (must?.optJSONObject("one")?.length() ?: 0)
        return Summary(
            exportedAt = root.optString("exportedAt"),
            courseCount = data?.optJSONArray("courses")?.length() ?: 0,
            customCount = sch?.optJSONArray("custom")?.length() ?: 0,
            overrideCount = sch?.optJSONObject("overrides")?.length() ?: 0,
            mustCount = mustCount,
            noteCount = sch?.optJSONObject("notes")?.length() ?: 0,
            agendaCount = root.optJSONArray("agenda")?.length() ?: 0,
            friendCount = root.optJSONArray("friends")?.length() ?: 0,
            gradeCount = root.optJSONObject("grades")?.optJSONArray("items")?.length() ?: 0,
            hasSchedule = data != null,
        )
    }

    fun restore(ctx: Context, jsonText: String): Summary {
        val summary = inspect(jsonText)
        require(summary.hasSchedule) { "备份未包含课表，已保留本机数据" }
        val root = JSONObject(jsonText)

        root.optJSONObject("schedule")?.let { payload ->
            val current = ScheduleStore.read(ctx)
            require(current == null || ScheduleStore.sameProfile(current.payload, payload.getJSONObject("data"), payload.optString("username"))) {
                "请使用当前课表的备份，切换课表请先备份并退出"
            }
            val restored = Schedule.parse(payload)
            require(restored.courses.size == summary.courseCount + summary.customCount) {
                "备份中的课程格式不完整，已保留本机数据"
            }
            ScheduleStore.restoreRaw(ctx, payload)
            if (!root.has("agenda")) Agenda.clear(ctx)
            if (!root.has("friends")) Friends.clear(ctx)
            if (!root.has("grades")) GradesStore.clear(ctx)
        }
        root.optJSONArray("agenda")?.let { arr ->
            File(ctx.filesDir, "agenda.json").writeText(arr.toString(), Charsets.UTF_8)
        }
        root.optJSONArray("friends")?.let { arr ->
            File(ctx.filesDir, "friends.json").writeText(arr.toString(), Charsets.UTF_8)
        }
        root.optJSONObject("grades")?.let { g ->
            GradesStore.writeRaw(ctx, g)
        }
        root.optJSONObject("appearance")?.let { a ->
            AppearanceStore.restoreFromJson(ctx, a)
        }
        root.optJSONObject("reminders")?.let { r ->
            ClassReminders.saveSettings(
                ctx,
                ClassReminders.Settings(
                    enabled = r.optBoolean("enabled", false),
                    leadMinutes = r.optInt("leadMinutes", 15),
                    mustStrongEnabled = r.optBoolean("mustStrongEnabled", true),
                    mustExtraEarly = r.optBoolean("mustExtraEarly", true),
                    mustRing = r.optBoolean("mustRing", true),
                    liveEnabled = r.optBoolean("liveEnabled", true),
                    autoDnd = r.optBoolean("autoDnd", false),
                ),
            )
        }
        return summary
    }

    fun shareIntent(ctx: Context, jsonText: String): Intent =
        ScheduleExportProvider.share(ctx, "json", "application/json", "上理助手本地备份", "导出上理助手备份") {
            it.write(jsonText.toByteArray(Charsets.UTF_8))
        }
}
