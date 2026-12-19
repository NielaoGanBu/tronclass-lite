package top.nyqking.kb

import android.content.Context

/**
 * 小组件靠闹钟在上课、下课时刷新。vivo、小米、华为等系统会冻结或杀掉不在前台的 App，
 * 闹钟就送不到，小组件停在上一节，要打开 App 才刷新。代码绕不过去，只能请用户在系统设置里放行。
 *
 * 不是每台手机都这样，所以不一上来就弹：记下约好的刷新时刻和真正收到的时刻，
 * 打开 App 时发现约好的那次过了好几分钟都没收到，才告诉用户去哪里改设置（见 KeepAlive）。
 */
object WidgetHealth {
    private const val PREFS = "widget_health"
    private const val EXPECTED = "expected_at"   // 约好的上课 / 下课刷新（毫秒）
    private const val ARRIVED = "arrived_at"     // 最近一次真正收到刷新
    private const val SHOWN = "hint_shown_at"
    private const val OFF = "hint_off"
    private const val GRACE_MS = 3 * 60_000L
    private const val REMIND_MS = 24 * 3600_000L // 没点“不再提示”时，最多一天提醒一次

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun expectTick(ctx: Context, at: Long) = prefs(ctx).edit().putLong(EXPECTED, at).apply()

    fun tickArrived(ctx: Context) = prefs(ctx).edit().putLong(ARRIVED, System.currentTimeMillis()).apply()

    /** 桌面上有小组件，而约好的那次刷新过了 3 分钟还没收到 */
    fun missedTick(ctx: Context): Boolean {
        val p = prefs(ctx)
        val expected = p.getLong(EXPECTED, 0)
        if (expected == 0L || System.currentTimeMillis() < expected + GRACE_MS) return false
        if (p.getLong(ARRIVED, 0) >= expected) return false
        return WidgetUpdater.hasAnyWidget(ctx)
    }

    /**
     * 在 App 回到前台、还没重新约刷新之前调用：漏了刷新、用户没关提示、一天内没提醒过，
     * 返回 true 并记下这次提醒，由界面弹出“后台运行”面板，告诉用户这台手机要改哪里。
     */
    fun shouldHint(ctx: Context): Boolean {
        val p = prefs(ctx)
        if (!missedTick(ctx) || p.getBoolean(OFF, false)) return false
        if (System.currentTimeMillis() - p.getLong(SHOWN, 0) < REMIND_MS) return false
        p.edit().putLong(SHOWN, System.currentTimeMillis()).apply()
        return true
    }

    fun isHintOff(ctx: Context): Boolean = prefs(ctx).getBoolean(OFF, false)

    fun setHintOff(ctx: Context, off: Boolean) = prefs(ctx).edit().putBoolean(OFF, off).apply()
}
