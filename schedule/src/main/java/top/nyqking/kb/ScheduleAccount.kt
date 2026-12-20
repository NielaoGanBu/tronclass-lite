package top.nyqking.kb

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import org.json.JSONObject

/** 课表帐号有独立的登录和退出边界，不访问畅课的 WebView、会话或防漏签服务。 */
internal object ScheduleAccount {
    /** 读取过程中账号可能已退出或发生了备份恢复，写入前再核实一次。 */
    @Synchronized
    fun saveGrades(ctx: Context, account: String, response: JSONObject): GradesStore.Saved {
        if (ScheduleStore.read(ctx)?.username != account) throw ScheduleApi.Rejected("课表账号已变更，请重新查询")
        if (response.optJSONArray("items") == null) throw ScheduleApi.Rejected("成绩格式异常，已保留上次记录")
        return GradesStore.save(ctx, response)
    }

    /** 本机数据先清空，再刷新小组件。即使某项系统权限已撤销，其他清理也应继续。 */
    fun logout(ctx: Context): Boolean {
        // 同步时先锁定 CampusSession 再写成绩，退出也保持这个顺序，避免在账号切换时互相等待。
        CampusSession.forgetLocalProfile(ctx)
        synchronized(this) {
            ScheduleStore.clear(ctx)
            GradesStore.clear(ctx)
        }
        Agenda.clear(ctx)
        Friends.clear(ctx)
        SchoolCalendar.clearLocal(ctx)
        ctx.getSharedPreferences("share", Context.MODE_PRIVATE).edit { remove("nickname") }
        AppearanceStore.save(ctx, AppearanceStore.load(ctx).copy(courseColors = emptyMap()))
        ScheduleExportProvider.clear(ctx)
        fun cleanup(action: () -> Unit) {
            runCatching(action).onFailure { Log.w("ScheduleAccount", "System cleanup failed", it) }
        }
        cleanup { KeepAlive.stopForLogout(ctx) }
        cleanup { ClassReminders.clearForLogout(ctx) }
        cleanup { ClassSession.stop(ctx) }
        cleanup { WidgetUpdater.updateAll(ctx) }
        return CalendarExport.unlink(ctx)
    }
}
