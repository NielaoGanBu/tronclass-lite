package top.nyqking.kb

import android.app.PendingIntent
import android.content.Context
import android.os.Build
import android.os.Bundle
import org.json.JSONObject

/**
 * 多厂商实况胶囊 & Android 16 实时动态统一适配层：
 * - Android 16+ (API 36): 原生 Notification.ProgressStyle + Live Updates (EXTRA_REQUEST_PROMOTED_ONGOING)
 * - vivo / iQOO OriginOS: 原子岛 (VivoIsland notification.superx.*)
 * - 小米 / Redmi HyperOS: 焦点通知 / 超级岛 (miui.focus.param)
 * - OPPO / 一加 / 真我 ColorOS: 流体云元数据
 * 不匹配对应 ROM 时系统自动忽略额外字段，按标准常驻进度通知优雅降级，无任何副作用。
 */
object LiveCapsule {
    data class Spec(
        val op: Int,
        val title: String,
        val courseName: String,
        val place: String,
        val timeRange: String,
        val leftMinutes: Int,
        val progressPercent: Int,
        val must: Boolean,
        val accentColor: Int,
        val click: PendingIntent,
        val record: Int,
    )

    /** 识别当前设备支持的实况胶囊通道，供设置页展示 */
    fun channelName(): String {
        val m = Build.MANUFACTURER.lowercase()
        val native16 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA
        val vendor = when {
            "vivo" in m || "iqoo" in m -> "vivo 原子岛"
            "xiaomi" in m || "redmi" in m || "poco" in m -> "小米澎湃焦点通知"
            "oppo" in m || "oneplus" in m || "realme" in m -> "ColorOS 流体云"
            "honor" in m -> "荣耀灵动胶囊"
            "huawei" in m -> "华为实况窗"
            else -> null
        }
        return when {
            native16 && vendor != null -> "Android 16 实时动态 · $vendor"
            native16 -> "Android 16 实时动态"
            vendor != null -> vendor
            else -> "标准常驻进度通知"
        }
    }

    fun extras(ctx: Context, s: Spec): Bundle {
        val statusLabel = if (s.must) "不得翘课 · 剩 ${s.leftMinutes} 分钟" else "正在上课 · 剩 ${s.leftMinutes} 分钟"
        val capsuleShort = "${s.leftMinutes}分"

        // 1. vivo OriginOS 原子岛字段（完整保留）
        val merged = VivoIsland.extras(
            ctx,
            VivoIsland.Spec(
                op = s.op,
                title = s.courseName,
                content = "${s.timeRange} · 剩余 ${s.leftMinutes} 分钟",
                describe = statusLabel,
                coreInfo = s.place,
                islandText = s.place,
                right = VivoIsland.Right.Progress(s.progressPercent, s.accentColor),
                capsuleText = capsuleShort,
                accent = s.accentColor,
                click = s.click,
                record = s.record,
            ),
        )

        // 2. 小米 HyperOS 焦点通知 / 超级岛 JSON 字段
        val hexColor = String.format("#%06X", 0xFFFFFF and s.accentColor)
        val hyperParam = JSONObject()
            .put("param_v2", JSONObject()
                .put("business", "usst_timetable")
                .put("ticker", "${s.place} · 剩 ${s.leftMinutes} 分钟")
                .put("enableFloat", false)
                .put("updatable", true)
                .put("islandFirstFloat", false)
                .put("baseInfo", JSONObject()
                    .put("type", 1)
                    .put("title", s.place)
                    .put("content", s.courseName)
                    .put("subContent", statusLabel)
                    .put("colorTitle", hexColor))
                .put("progressInfo", JSONObject()
                    .put("progress", s.progressPercent.coerceIn(0, 100))
                    .put("colorProgress", hexColor))
                .put("hintInfo", JSONObject()
                    .put("type", 1)
                    .put("title", capsuleShort)
                    .put("content", s.timeRange)))
        merged.putString("miui.focus.param", hyperParam.toString())
        merged.putString("miui.focus.ticker", "${s.place} · $capsuleShort")

        // 3. ColorOS / 流体云 & 通用状态栏实况胶囊辅助字段
        merged.putBundle(
            "oplus.live.capsule",
            Bundle().apply {
                putString("title", s.place)
                putString("subtitle", statusLabel)
                putString("capsuleText", capsuleShort)
                putInt("progress", s.progressPercent.coerceIn(0, 100))
                putInt("accentColor", s.accentColor)
            },
        )
        return merged
    }
}
