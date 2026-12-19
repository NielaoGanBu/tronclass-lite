package top.nyqking.kb.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.ZoneId
import kotlinx.coroutines.delay
import top.nyqking.kb.ClassReminders
import top.nyqking.kb.ClassSession

private val LEAD_OPTIONS = listOf(5, 10, 15, 20, 30)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReminderSettingsSheet(
    settings: ClassReminders.Settings,
    onUpdateSettings: (ClassReminders.Settings) -> Unit,
    onShowToast: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val colors = LocalKbColors.current
    val haptic = LocalHapticFeedback.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var hasPerm by remember { mutableStateOf(ClassReminders.hasNotificationPermission(context)) }
    var pendingEnable by remember { mutableStateOf(false) }
    var canFullScreen by remember { mutableStateOf(ClassReminders.canFullScreen(context)) }
    var hasDnd by remember { mutableStateOf(ClassSession.hasDndAccess(context)) }
    var deviceZone by remember { mutableStateOf(ZoneId.systemDefault()) }

    // 去系统设置里授权后回来，开关状态要跟上
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000L)
            hasPerm = ClassReminders.hasNotificationPermission(context)
            canFullScreen = ClassReminders.canFullScreen(context)
            deviceZone = ZoneId.systemDefault()
            val dnd = ClassSession.hasDndAccess(context)
            if (dnd != hasDnd) {
                hasDnd = dnd
                ClassSession.sync(context.applicationContext)
            }
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasPerm = granted || ClassReminders.hasNotificationPermission(context)
        if (hasPerm && pendingEnable) {
            onUpdateSettings(settings.copy(enabled = true))
            onShowToast("已开启上课提醒")
        } else if (!hasPerm) {
            onShowToast("未获得通知权限，请在系统设置中开启")
        }
        pendingEnable = false
    }

    fun toggleMaster(turnOn: Boolean) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (!turnOn) {
            onUpdateSettings(settings.copy(enabled = false))
            return
        }
        if (ClassReminders.hasNotificationPermission(context)) {
            hasPerm = true
            onUpdateSettings(settings.copy(enabled = true))
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pendingEnable = true
            permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            onUpdateSettings(settings.copy(enabled = true))
        }
    }

    val nextSummary = remember(settings, hasPerm, deviceZone) {
        if (settings.enabled && hasPerm) ClassReminders.nextSummary(context) else null
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.text,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = {
            BottomSheetDefaults.DragHandle(
                color = colors.border,
                width = 38.dp,
                height = 4.dp,
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp)
                .animateContentSize(spring(dampingRatio = 0.72f, stiffness = 360f)),
        ) {
            // 1. 头部
            StaggeredReveal(index = 0) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.accentSoft),
                            contentAlignment = Alignment.Center,
                        ) {
                            IconBell(color = colors.accent, filled = true, size = 20.dp)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "上课通知提醒",
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.text,
                            )
                            Text(
                                text = "课前准时弹窗，不得翘课专属强提示",
                                fontSize = 12.sp,
                                color = colors.muted,
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(colors.surfaceSubtle)
                            .bouncyClick(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        IconClose(color = colors.muted, size = 14.dp)
                    }
                }
            }

            Spacer(Modifier.height(18.dp))

            // 2. 总开关卡片
            StaggeredReveal(index = 1) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(colors.surfaceSubtle)
                        .border(1.dp, colors.border, RoundedCornerShape(18.dp))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "开启上课前提醒",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.text,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = if (settings.enabled && hasPerm) {
                                    nextSummary ?: "已开启，后续有课时自动预约提醒"
                                } else {
                                    "关闭状态 · 不会弹出上课通知"
                                },
                                fontSize = 12.sp,
                                color = if (settings.enabled && hasPerm) colors.accent else colors.muted,
                                style = TabNumStyle,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(
                            checked = settings.enabled && hasPerm,
                            onCheckedChange = ::toggleMaster,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = colors.accent,
                                uncheckedThumbColor = Color.White,
                                uncheckedTrackColor = colors.border,
                                uncheckedBorderColor = Color.Transparent,
                            ),
                        )
                    }

                    if (!hasPerm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        Spacer(Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.surface)
                                .border(1.dp, colors.border, RoundedCornerShape(10.dp))
                                .bouncyClick {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                                        )
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = "系统通知权限未开启 · 点此前往设置",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.accent,
                            )
                        }
                    }
                }
            }

            // 3. 详细提醒节奏设置（开启后弹性展开）
            AnimatedVisibility(
                visible = settings.enabled && hasPerm,
                enter = fadeIn() + expandVertically(spring(dampingRatio = 0.72f, stiffness = 360f)),
                exit = fadeOut() + shrinkVertically(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Spacer(Modifier.height(18.dp))

                    StaggeredReveal(index = 2) {
                        Column {
                            Text(
                                text = "提前提醒时间",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.text,
                            )
                            Text(
                                text = "课程和考试按东八区时间，日程和作业按手机时区。",
                                fontSize = 11.5.sp,
                                color = colors.muted,
                            )
                            Spacer(Modifier.height(8.dp))
                            val selIdx = LEAD_OPTIONS.indexOf(settings.leadMinutes).coerceAtLeast(0)
                            JellySegmentedControl(
                                options = LEAD_OPTIONS.map { "${it}分" },
                                selectedIndex = selIdx,
                                onSelect = { idx ->
                                    onUpdateSettings(settings.copy(leadMinutes = LEAD_OPTIONS[idx]))
                                },
                                accentActive = true,
                            )
                        }
                    }

                    Spacer(Modifier.height(18.dp))

                    // 4. 「不得翘课」专属强提醒卡片（醒目绯红主题）
                    StaggeredReveal(index = 3) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(colors.mustSoft)
                                .border(1.dp, colors.mustBorder, RoundedCornerShape(18.dp))
                                .padding(horizontal = 16.dp, vertical = 13.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "「不得翘课」专属强提醒",
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.must,
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = "像闹钟一样：锁屏全屏弹出、循环响铃、持续强震（最长 1 分钟），可 5 分钟后再提醒",
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp,
                                        color = colors.mustInk.copy(alpha = 0.88f),
                                    )
                                }
                                Spacer(Modifier.width(10.dp))
                                Switch(
                                    checked = settings.mustStrongEnabled,
                                    onCheckedChange = { on ->
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onUpdateSettings(settings.copy(mustStrongEnabled = on))
                                    },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color.White,
                                        checkedTrackColor = colors.must,
                                        uncheckedThumbColor = Color.White,
                                        uncheckedTrackColor = colors.mustBorder,
                                        uncheckedBorderColor = Color.Transparent,
                                    ),
                                )
                            }

                            AnimatedVisibility(visible = settings.mustStrongEnabled) {
                                Column {
                                    Spacer(Modifier.height(10.dp))
                                    HorizontalDivider(color = colors.mustBorder.copy(alpha = 0.6f))
                                    Spacer(Modifier.height(10.dp))
                                    SettingSwitchRow(
                                        title = "响铃",
                                        subtitle = "用闹钟音量响铃；关掉只震动。正在上别的课时自动只震动",
                                        checked = settings.mustRing,
                                        onChange = { on ->
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onUpdateSettings(settings.copy(mustRing = on))
                                        },
                                        accent = colors.must,
                                        track = colors.mustBorder,
                                    )
                                    if (!canFullScreen && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                                        Spacer(Modifier.height(8.dp))
                                        HintChip(text = "锁屏全屏弹出未允许 · 点此去开启", color = colors.must) {
                                            runCatching {
                                                context.startActivity(
                                                    Intent(
                                                        Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                                                        Uri.parse("package:${context.packageName}"),
                                                    ),
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            AnimatedVisibility(visible = settings.mustStrongEnabled && settings.leadMinutes < 25) {
                                Column {
                                    Spacer(Modifier.height(10.dp))
                                    HorizontalDivider(color = colors.mustBorder.copy(alpha = 0.6f))
                                    Spacer(Modifier.height(10.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "额外提前 30 分钟预提醒",
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = colors.mustInk,
                                            )
                                            Text(
                                                text = "防止睡过头或忘带实验/点名用品",
                                                fontSize = 11.5.sp,
                                                color = colors.mustInk.copy(alpha = 0.78f),
                                            )
                                        }
                                        Spacer(Modifier.width(10.dp))
                                        Switch(
                                            checked = settings.mustExtraEarly,
                                            onCheckedChange = { on ->
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onUpdateSettings(settings.copy(mustExtraEarly = on))
                                            },
                                            colors = SwitchDefaults.colors(
                                                checkedThumbColor = Color.White,
                                                checkedTrackColor = colors.must,
                                                uncheckedThumbColor = Color.White,
                                                uncheckedTrackColor = colors.mustBorder,
                                                uncheckedBorderColor = Color.Transparent,
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    // 5. 即时效果测试按钮（普通 / 不得翘课）
                    StaggeredReveal(index = 4) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(42.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colors.surfaceSubtle)
                                    .border(1.dp, colors.border, RoundedCornerShape(12.dp))
                                    .bouncyClick {
                                        ClassReminders.sendTestNotification(context, isMust = false)
                                        onShowToast("已发送一条普通提醒预览")
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "测试普通提醒",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.text,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(42.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colors.must)
                                    .bouncyClick {
                                        ClassReminders.sendTestNotification(context, isMust = true)
                                        onShowToast("已发送「不得翘课」强提醒预览")
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "测试不得翘课提醒",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "提示：若手机系统限制后台导致提醒延迟，可在系统「应用信息 → 电池/自启动」里放行上理助手。",
                        fontSize = 11.5.sp,
                        lineHeight = 16.5.sp,
                        color = colors.muted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .bouncyClick(pressedScale = 0.98f) {
                                runCatching {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            Uri.parse("package:${context.packageName}"),
                                        ),
                                    )
                                }
                            }
                            .padding(vertical = 2.dp),
                    )
                }
            }

            // 6. 上课期间（不依赖课前提醒总开关）
            if (hasPerm) {
                Spacer(Modifier.height(18.dp))
                StaggeredReveal(index = 5) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(colors.surfaceSubtle)
                            .border(1.dp, colors.border, RoundedCornerShape(18.dp))
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                    ) {
                        Text("上课期间", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = colors.text)
                        Spacer(Modifier.height(10.dp))
                        SettingSwitchRow(
                            title = "实时进度与实况胶囊",
                            subtitle = "通知栏常驻教室、剩余时间与进度条；当前设备已适配：${top.nyqking.kb.LiveCapsule.channelName()}",
                            checked = settings.liveEnabled,
                            onChange = { on ->
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onUpdateSettings(settings.copy(liveEnabled = on))
                            },
                            accent = colors.accent,
                            track = colors.border,
                        )
                        if (settings.liveEnabled) {
                            Spacer(Modifier.height(8.dp))
                            HintChip(text = "预览上课通知（vivo 原子岛 / 实时动态）", color = colors.accent) {
                                ClassSession.preview(context.applicationContext)
                                onShowToast("已发出一条预览，3 分钟后自动消失")
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        HorizontalDivider(color = colors.divider)
                        Spacer(Modifier.height(10.dp))
                        SettingSwitchRow(
                            title = "上课自动勿扰",
                            subtitle = "上课时打开勿扰，下课恢复；课间不到 20 分钟就不关。闹钟和不得翘课强提醒不受影响",
                            checked = settings.autoDnd && hasDnd,
                            onChange = { on ->
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onUpdateSettings(settings.copy(autoDnd = on))
                                if (on && !hasDnd) {
                                    onShowToast("请在列表里找到「上理助手」并允许勿扰权限")
                                    runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
                                }
                            },
                            accent = colors.accent,
                            track = colors.border,
                        )
                        if (settings.autoDnd && !hasDnd) {
                            Spacer(Modifier.height(8.dp))
                            HintChip(text = "还没有勿扰权限 · 点此去开启", color = colors.accent) {
                                runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
                            }
                        }
                    }
                }
            }
        }
    }
}
