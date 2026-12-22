package top.nyqking.kb

import android.app.AlarmManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log

/** 所有上理助手桌面小组件共用的基类，共享同一套精准定时刷新机制。 */
abstract class KbWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == WidgetUpdater.ACTION_TICK) {
            WidgetHealth.tickArrived(context)
            WidgetUpdater.updateAll(context)
        } else {
            super.onReceive(context, intent)
        }
    }

    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        WidgetUpdater.updateAll(context)
    }

    override fun onAppWidgetOptionsChanged(context: Context, mgr: AppWidgetManager, id: Int, options: Bundle) {
        WidgetUpdater.updateAll(context)
    }

    override fun onDisabled(context: Context) {
        WidgetUpdater.updateAll(context)
    }
}

/** 1. 下一节课（全能自适应 4×1 / 4×2 / 4×3，沿用旧类名保障覆盖升级无缝保留） */
class NextClassWidget : KbWidgetProvider()

/** 2. 下一节课 · 极简方块 (2×2) */
class SquareNextWidget : KbWidgetProvider()

/** 3. 下一节课 · 曜石微光 (4×2 永暗玻璃流光风格) */
class ObsidianNextWidget : KbWidgetProvider()

/** 4. 今日日程 · 时间轴 (完整今日课表，上完自动预告明天) */
class TodayAgendaWidget : KbWidgetProvider()

/** 5. 本周课表 · 迷你周视图 (桌面一屏直览整周网格) */
class WeekGridWidget : KbWidgetProvider()

/** 6. 倒计时 · 下一节课 (2×1 ~ 4×1，系统计时器秒级走字) */
class CountdownWidget : KbWidgetProvider()

/** 7. 今日进度环 (2×2) */
class ProgressRingWidget : KbWidgetProvider()

/** 8. 考试倒计时 (2×2 ~ 4×3) */
class ExamCountdownWidget : KbWidgetProvider()

/** 9. 待办与日程 (4×2 ~ 4×3，点圆圈直接打勾) */
class TasksWidget : KbWidgetProvider()

/** 10. 今明课表 · 双栏 (4×2，左栏今天还没上的课，右栏明天的课) */
class TwoDayWidget : KbWidgetProvider()

/** 待办小组件上点了圆圈：把这项作业标成已完成，然后刷新小组件和提醒 */
class TaskToggleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_DONE) return
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        val pending = goAsync()
        Thread {
            try {
                Agenda.setDone(context, id, true)
                WidgetUpdater.updateAll(context)
                ClassReminders.reschedule(context)
            } catch (e: Exception) {
                Log.w("TaskToggle", "failed to mark task done", e)
            } finally {
                pending.finish()
            }
        }.start()
    }

    companion object {
        const val ACTION_DONE = "top.nyqking.kb.TASK_DONE"
        const val EXTRA_ID = "task_id"
    }
}

/** 开机、改时间、换时区、App 更新后，统一重画全部小组件并重排闹钟与上课提醒 */
class WidgetRefresher : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED, AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> Unit
            else -> return
        }
        val app = context.applicationContext
        val pending = goAsync()
        Thread {
            try {
                SelectionStore.reconcile(app)
                if (ScheduleStore.load(app) != null) {
                    KeepAlive.resyncAll(app)
                } else if (WidgetUpdater.hasAnyWidget(app)) {
                    WidgetUpdater.updateAll(app)
                }
            } finally {
                pending.finish()
            }
        }.start()
    }
}
