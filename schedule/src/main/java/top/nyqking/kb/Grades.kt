package top.nyqking.kb

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.io.FileNotFoundException
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

/**
 * 成绩单与上海理工大学绩点速算（满绩 4.5，纯本地缓存，不落服务器）。
 */
data class GradeItem(
    val courseId: String,
    val name: String,
    val termKey: String,
    val termLabel: String,
    val credit: Double,
    val scoreText: String,
    val scoreNum: Double?,
    val gpa: Double?,
    val nature: String,
    val examType: String,
    val passed: Boolean,
    val isNew: Boolean = false,
) {
    val stableKey: String get() = "$termKey|$courseId|$name"
}

data class WhatIfItem(
    val id: String,
    val name: String,
    val credit: Double,
    val expectedScore: Double,
)

data class GpaSummary(
    val totalCredits: Double,
    val passedCredits: Double,
    val weightedGpa: Double,
    val courseCount: Int,
)

object GradesMath {
    /** 上理绩点满绩 */
    const val MAX_GPA = 4.5

    /**
     * 上理百分制 → 绩点（上理工〔2016〕156 号第十七条，满绩 4.5；与教务返回的 jd 实测一致）。
     * 只用于试算器；真实成绩一律用教务给的绩点。
     */
    fun usstGpa(score: Double): Double = when {
        score >= 95.0 -> 4.5
        score >= 90.0 -> 4.0
        score >= 85.0 -> 3.5
        score >= 80.0 -> 3.0
        score >= 75.0 -> 2.5
        score >= 70.0 -> 2.0
        score > 60.0 -> 1.5
        score >= 60.0 -> 1.0
        else -> 0.0
    }

    fun summarize(items: List<GradeItem>, simulated: List<WhatIfItem> = emptyList()): GpaSummary {
        var totalCredits = 0.0
        var passedCredits = 0.0
        var gpaCredits = 0.0
        var gpaPoints = 0.0
        for (g in items) {
            totalCredits += g.credit
            if (g.passed) passedCredits += g.credit
            if (g.gpa != null && g.credit > 0.0) {
                gpaCredits += g.credit
                gpaPoints += g.gpa * g.credit
            }
        }
        for (s in simulated) {
            if (s.credit <= 0.0) continue
            val gp = usstGpa(s.expectedScore)
            totalCredits += s.credit
            if (s.expectedScore >= 60.0) passedCredits += s.credit
            gpaCredits += s.credit
            gpaPoints += gp * s.credit
        }
        val gpa = if (gpaCredits > 0.0) ((gpaPoints / gpaCredits) * 1000.0).roundToInt() / 1000.0 else 0.0
        return GpaSummary(
            totalCredits = (totalCredits * 100.0).roundToInt() / 100.0,
            passedCredits = (passedCredits * 100.0).roundToInt() / 100.0,
            weightedGpa = gpa,
            courseCount = items.size + simulated.size,
        )
    }

    fun parse(json: JSONObject, newKeys: Set<String> = emptySet()): List<GradeItem> {
        val arr = json.optJSONArray("items") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val name = o.optString("name").trim()
            if (name.isEmpty()) return@mapNotNull null
            val scoreNum = if (o.isNull("scoreNum")) null else o.optDouble("scoreNum").takeIf { !it.isNaN() }
            val gpa = if (o.isNull("gpa")) null else o.optDouble("gpa").takeIf { !it.isNaN() }
            val item = GradeItem(
                courseId = o.optString("courseId", name),
                name = name,
                termKey = o.optString("termKey", "other"),
                termLabel = o.optString("termLabel", "其他学期"),
                credit = o.optDouble("credit", 0.0).takeIf { !it.isNaN() } ?: 0.0,
                scoreText = o.optString("scoreText"),
                scoreNum = scoreNum,
                gpa = gpa,
                nature = o.optString("nature"),
                examType = o.optString("examType"),
                passed = o.optBoolean("passed", true),
            )
            item.copy(isNew = item.stableKey in newKeys)
        }
    }
}

object GradesStore {
    data class Saved(
        val items: List<GradeItem>,
        val fetchedAt: Long,
        val newCount: Int,
    )

    private fun file(ctx: Context) = AtomicFile(File(ctx.noBackupFilesDir, "grades.json"))

    @Synchronized
    fun load(ctx: Context): Saved? = try {
        val root = JSONObject(file(ctx).readFully().toString(Charsets.UTF_8))
        val newArr = root.optJSONArray("newKeys") ?: JSONArray()
        val newKeys = (0 until newArr.length()).map { newArr.optString(it) }.toSet()
        val items = GradesMath.parse(root, newKeys)
        Saved(items = items, fetchedAt = root.optLong("fetchedAt", 0L), newCount = items.count { it.isNew })
    } catch (_: FileNotFoundException) {
        null
    } catch (e: Exception) {
        Log.w("GradesStore", "Unable to read cached grades", e)
        null
    }

    @Synchronized
    fun save(ctx: Context, apiResponse: JSONObject): Saved {
        val previous = load(ctx)
        val prevKeys = previous?.items?.map { it.stableKey }?.toSet().orEmpty()
        val parsed = GradesMath.parse(apiResponse)
        // 首次查分不全部标“新出分”，仅后续刷新出新成绩时高亮标出
        val newKeys = if (previous == null) {
            emptySet()
        } else {
            parsed.map { it.stableKey }.filter { it !in prevKeys }.toSet()
        }
        val payload = JSONObject(apiResponse.toString())
            .put("fetchedAt", System.currentTimeMillis())
            .put("newKeys", JSONArray(newKeys.toList()))
        writeRaw(ctx, payload)
        val items = parsed.map { it.copy(isNew = it.stableKey in newKeys) }
        return Saved(items = items, fetchedAt = payload.optLong("fetchedAt"), newCount = newKeys.size)
    }

    @Synchronized
    fun rawJson(ctx: Context): JSONObject? = runCatching {
        JSONObject(file(ctx).readFully().toString(Charsets.UTF_8))
    }.getOrNull()

    @Synchronized
    fun writeRaw(ctx: Context, payload: JSONObject) {
        val target = file(ctx)
        val out = target.startWrite()
        try {
            out.write(payload.toString().toByteArray(Charsets.UTF_8))
            target.finishWrite(out)
        } catch (e: Exception) {
            target.failWrite(out)
            throw e
        }
    }

    @Synchronized
    fun clear(ctx: Context) {
        file(ctx).delete()
    }
}
