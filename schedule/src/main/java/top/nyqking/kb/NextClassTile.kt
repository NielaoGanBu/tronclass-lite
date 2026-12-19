package top.nyqking.kb

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.ChecksSdkIntAtLeast
import java.time.ZonedDateTime
import java.util.concurrent.Executor
import top.nyqking.kb.ui.hasValidRoom
import top.nyqking.kb.ui.hm
import top.nyqking.kb.ui.relativeDayLabel

/** 下拉快捷开关：一眼看到正在上 / 下一节课，点一下打开 App */
class NextClassTile : TileService() {
    companion object {
        fun requestRefresh(ctx: Context) {
            runCatching { requestListeningState(ctx, ComponentName(ctx, NextClassTile::class.java)) }
        }

        /** Android 13+ 可以直接弹系统对话框让用户把磁贴加到下拉面板 */
        @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.TIRAMISU)
        fun canAskToAdd(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

        @SuppressLint("NewApi")
        fun askToAdd(ctx: Context, executor: Executor, onResult: (Boolean?) -> Unit) {
            val sbm = ctx.getSystemService(StatusBarManager::class.java) ?: return onResult(null)
            runCatching {
                sbm.requestAddTileService(
                    ComponentName(ctx, NextClassTile::class.java),
                    "下一节课",
                    Icon.createWithResource(ctx, R.drawable.kb_ic_notif_class),
                    executor,
                ) { code ->
                    onResult(
                        when (code) {
                            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED,
                            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> true
                            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> false
                            else -> null
                        },
                    )
                }
            }.onFailure { onResult(null) }
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        val now = ZonedDateTime.now()
        val schedule = ScheduleStore.load(this)
        val live = schedule?.liveAt(now.toInstant())
        val next = if (live == null) schedule?.nextAfter(now.toInstant()) else null
        val focus = live ?: next
        fun place(s: Schedule.Slot) = if (hasValidRoom(s.course.room)) s.course.room else s.course.name

        when {
            schedule == null -> {
                tile.label = "上理助手"
                setSubtitle(tile, "点此登录")
                tile.state = Tile.STATE_INACTIVE
            }
            live != null -> {
                tile.label = place(live)
                setSubtitle(tile, "上课中 · ${live.endInstant.atZone(now.zone).toLocalTime().hm()} 下课")
                tile.state = Tile.STATE_ACTIVE
            }
            focus != null -> {
                val start = focus.startInstant.atZone(now.zone)
                val day = relativeDayLabel(now.toLocalDate(), start.toLocalDate())
                tile.label = place(focus)
                setSubtitle(tile, "${if (day == "今天") "" else "$day "}${start.toLocalTime().hm()} 上课")
                tile.state = if (schedule.mustReason(focus) != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            }
            else -> {
                tile.label = "近期没有课"
                setSubtitle(tile, "上理助手")
                tile.state = Tile.STATE_INACTIVE
            }
        }
        tile.icon = Icon.createWithResource(this, R.drawable.kb_ic_notif_class)
        tile.updateTile()
    }

    private fun setSubtitle(tile: Tile, text: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = text
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        val intent = ScheduleNavigation.intent(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
