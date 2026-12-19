package top.nyqking.kb.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.nyqking.kb.KeepAlive
import top.nyqking.kb.WidgetHealth

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * 后台运行与小组件：把系统里会让小组件、上课提醒“迟到”的几处设置列成清单，每项一个按钮直达。
 * 系统设置页回来以后 Activity 会 onResume，[resumeCount] 变了就重新体检，打勾立刻更新。
 *
 * [fromHint] 为 true 表示是“小组件上次没按时刷新”自动弹出来的，底部给一个“不再自动提示”。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeepAliveSheet(
    resumeCount: Int,
    fromHint: Boolean,
    onShowToast: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext
    val activity = remember(context) { context.findActivity() }
    val colors = LocalKbColors.current
    var localTick by remember { mutableIntStateOf(0) }
    val status = remember(resumeCount, localTick) { KeepAlive.status(app) }
    var serviceOn by remember { mutableStateOf(KeepAlive.isServiceEnabled(app)) }
    var hintOff by remember { mutableStateOf(WidgetHealth.isHintOff(app)) }

    fun open(block: (Activity) -> Unit) {
        val a = activity ?: return
        block(a)
        localTick++
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface,
        contentColor = colors.text,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.border, width = 38.dp, height = 4.dp) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ScoreBadge(score = status.score, total = 4)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("后台运行与小组件", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = colors.text)
                    Text(
                        when {
                            status.essentialsOk && status.score == 4 -> "都设置好了，小组件和提醒会准时更新"
                            status.essentialsOk -> "必要的几项已放行，再做一步更稳"
                            else -> "还有几处没放行，小组件可能停在上一节"
                        },
                        fontSize = 12.sp,
                        color = colors.muted,
                    )
                }
            }

            if (status.widgetMissedTick || fromHint) {
                Text(
                    "小组件上次没能按时刷新。${KeepAlive.brandName()}会限制不在前台的 App，" +
                        "按下面几项放行后，不用打开 App，小组件也会在上课、下课时自己切换。",
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = colors.mustInk,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.mustSoft)
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(colors.surfaceSubtle)
                    .border(1.dp, colors.border, RoundedCornerShape(18.dp)),
            ) {
                CheckRow(
                    ok = status.notifications,
                    title = "通知",
                    subtitle = "上课提醒和常驻通知都要用到",
                    action = "去开启",
                ) { open { KeepAlive.openNotificationSettings(it) } }
                RowDivider()
                CheckRow(
                    ok = status.exactAlarms,
                    title = "闹钟和提醒",
                    subtitle = "让小组件在上课、下课那一分钟准时切换",
                    action = "去允许",
                ) { open { KeepAlive.openExactAlarmSettings(it) } }
                RowDivider()
                CheckRow(
                    ok = status.batteryUnrestricted && !status.backgroundRestricted,
                    title = "电池不受限制",
                    subtitle = if (status.backgroundRestricted) {
                        "系统限制了上理助手的后台活动，请在应用信息的“电池”里改成不受限制"
                    } else {
                        "省电时系统也不会冻结上理助手"
                    },
                    action = "去设置",
                ) {
                    open {
                        if (status.backgroundRestricted) KeepAlive.openAppDetails(it) else KeepAlive.requestIgnoreBatteryOptimizations(it)
                    }
                }
                RowDivider()
                CheckRow(
                    ok = status.autostartVisited,
                    okLabel = "已设置",
                    title = KeepAlive.autostartLabel(),
                    subtitle = KeepAlive.manualSteps(),
                    action = "去设置",
                ) {
                    open {
                        if (!KeepAlive.openAutostartSettings(it)) {
                            onShowToast("没找到这台手机的自启动页面，已打开应用信息，按上面的说明改一下")
                        }
                    }
                }
            }

            SettingSwitchRow(
                title = "常驻通知",
                subtitle = "在通知栏显示下一节课。开启防漏签时，两项状态会合并显示。",
                checked = serviceOn,
                onChange = { on ->
                    serviceOn = on
                    KeepAlive.setServiceEnabled(app, on)
                    localTick++
                },
                accent = colors.accent,
                track = colors.border,
            )

            Text(
                "上课提醒和桌面组件共用定时检查，约每 30 分钟运行一次。",
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                color = colors.muted,
            )

            if (fromHint) {
                Text(
                    text = if (hintOff) "已关闭自动提示，可从设置中重新开启" else "不再自动弹出",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.muted,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .clip(RoundedCornerShape(8.dp))
                        .bouncyClick(role = Role.Button) {
                            hintOff = true
                            WidgetHealth.setHintOff(app, true)
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
}

/** 圆形进度徽章：几项里做好了几项 */
@Composable
private fun ScoreBadge(score: Int, total: Int) {
    val colors = LocalKbColors.current
    val done = score >= total
    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(if (done) colors.accentSoft else colors.mustSoft),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "$score/$total",
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = if (done) colors.accent else colors.mustInk,
            style = TabNumStyle,
        )
    }
}

@Composable
private fun RowDivider() {
    val colors = LocalKbColors.current
    Box(Modifier.padding(start = 44.dp).fillMaxWidth().height(1.dp).background(colors.divider))
}

@Composable
private fun CheckRow(
    ok: Boolean,
    title: String,
    subtitle: String,
    action: String,
    okLabel: String = "已开启",
    onClick: () -> Unit,
) {
    val colors = LocalKbColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .bouncyClick(pressedScale = 0.98f, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(18.dp)
                .clip(CircleShape)
                .background(if (ok) colors.accent else Color.Transparent)
                .border(1.6.dp, if (ok) colors.accent else colors.must.copy(alpha = 0.75f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (ok) CheckMark(color = colors.onAccent)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.text)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, fontSize = 11.5.sp, lineHeight = 16.sp, color = colors.muted)
        }
        Spacer(Modifier.width(10.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(if (ok) colors.surface else colors.accent)
                .then(if (ok) Modifier.border(1.dp, colors.border, RoundedCornerShape(999.dp)) else Modifier)
                .padding(horizontal = 11.dp, vertical = 6.dp),
        ) {
            Text(
                if (ok) okLabel else action,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (ok) colors.muted else colors.onAccent,
            )
        }
    }
}

@Composable
private fun CheckMark(color: Color) {
    Canvas(Modifier.size(10.dp)) {
        val w = size.width
        val path = Path().apply {
            moveTo(w * 0.12f, w * 0.52f)
            lineTo(w * 0.40f, w * 0.78f)
            lineTo(w * 0.90f, w * 0.22f)
        }
        drawPath(path, color, style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
