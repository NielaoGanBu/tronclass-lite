package top.nyqking.kb

import android.content.Context
import android.content.Intent

/** 通知、桌面小组件和快捷磁贴统一回到应用已有的主界面。 */
object ScheduleNavigation {
    const val TODAY = "top.nyqking.tronclasslite.SHOW_TODAY"
    const val WEEK = "top.nyqking.tronclasslite.SHOW_WEEK"
    const val SELECTION = "top.nyqking.tronclasslite.SHOW_SELECTION"

    fun intent(ctx: Context, week: Boolean = false): Intent =
        checkNotNull(ctx.packageManager.getLaunchIntentForPackage(ctx.packageName))
            .setAction(if (week) WEEK else TODAY)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
}
