package top.nyqking.kb

import android.content.Context
import org.json.JSONObject

/**
 * 外观与主题偏好：跟随系统 / 浅色 / 深色 / 纯黑 OLED，三套周课表配色方案 + 单门课自定义配色。
 */
enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色"),
    OLED("纯黑 OLED"),
}

enum class CoursePalette(val label: String, val desc: String) {
    CLASSIC("经典柔彩", "柔和低饱和蓝绿紫，耐看不抢眼"),
    SWISS("瑞士克制", "冷灰与极淡色阶，最突出当前课与红标"),
    VIVID("鲜明高对比", "更清脆的色彩区分，满课一周一眼分辨"),
}

data class AppearanceSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val palette: CoursePalette = CoursePalette.CLASSIC,
    val courseColors: Map<String, Int> = emptyMap(),
)

object AppearanceStore {
    private const val PREFS = "appearance"
    private const val KEY_THEME = "theme_mode"
    private const val KEY_PALETTE = "course_palette"
    private const val KEY_COLORS = "course_colors"

    fun load(ctx: Context): AppearanceSettings {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val theme = runCatching { ThemeMode.valueOf(p.getString(KEY_THEME, ThemeMode.SYSTEM.name)!!) }
            .getOrDefault(ThemeMode.SYSTEM)
        val palette = runCatching { CoursePalette.valueOf(p.getString(KEY_PALETTE, CoursePalette.CLASSIC.name)!!) }
            .getOrDefault(CoursePalette.CLASSIC)
        val map = mutableMapOf<String, Int>()
        runCatching {
            val obj = JSONObject(p.getString(KEY_COLORS, "{}") ?: "{}")
            val it = obj.keys()
            while (it.hasNext()) {
                val k = it.next()
                map[k] = obj.optInt(k, 0)
            }
        }
        return AppearanceSettings(theme, palette, map)
    }

    fun save(ctx: Context, settings: AppearanceSettings): AppearanceSettings {
        val colorsJson = JSONObject()
        settings.courseColors.forEach { (k, v) -> colorsJson.put(k, v) }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_THEME, settings.themeMode.name)
            .putString(KEY_PALETTE, settings.palette.name)
            .putString(KEY_COLORS, colorsJson.toString())
            .apply()
        return settings
    }

    fun setCourseColor(ctx: Context, courseName: String, colorIndex: Int?): AppearanceSettings {
        val cur = load(ctx)
        val next = cur.courseColors.toMutableMap()
        if (colorIndex == null) next.remove(courseName) else next[courseName] = colorIndex
        return save(ctx, cur.copy(courseColors = next))
    }

    fun toJson(ctx: Context): JSONObject {
        val s = load(ctx)
        val colorsJson = JSONObject()
        s.courseColors.forEach { (k, v) -> colorsJson.put(k, v) }
        return JSONObject()
            .put("themeMode", s.themeMode.name)
            .put("palette", s.palette.name)
            .put("courseColors", colorsJson)
    }

    fun restoreFromJson(ctx: Context, obj: JSONObject): AppearanceSettings {
        val theme = runCatching { ThemeMode.valueOf(obj.optString("themeMode", ThemeMode.SYSTEM.name)) }
            .getOrDefault(ThemeMode.SYSTEM)
        val palette = runCatching { CoursePalette.valueOf(obj.optString("palette", CoursePalette.CLASSIC.name)) }
            .getOrDefault(CoursePalette.CLASSIC)
        val map = mutableMapOf<String, Int>()
        obj.optJSONObject("courseColors")?.let { c ->
            val it = c.keys()
            while (it.hasNext()) {
                val k = it.next()
                map[k] = c.optInt(k, 0)
            }
        }
        return save(ctx, AppearanceSettings(theme, palette, map))
    }
}
