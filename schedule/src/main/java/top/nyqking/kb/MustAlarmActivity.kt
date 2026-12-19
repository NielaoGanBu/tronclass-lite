package top.nyqking.kb

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import top.nyqking.kb.ui.KbTheme
import top.nyqking.kb.ui.TabNumStyle
import top.nyqking.kb.ui.bouncyClick
import top.nyqking.kb.ui.hasValidRoom

/** 锁屏时直接亮屏全屏弹出的「不得翘课」闹钟页 */
class MustAlarmActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        val alert = ClassReminders.Alert.from(intent)
        if (alert == null) {
            finish()
            return
        }
        setContent {
            KbTheme(darkTheme = true) {
                val phase by MustAlarm.phase.collectAsState()
                LaunchedEffect(phase) {
                    if (phase == MustAlarm.Phase.IDLE) finish()
                }
                BackHandler {
                    MustAlarm.silence(applicationContext)
                    finish()
                }
                AlarmScreen(
                    alert = alert,
                    ringing = phase == MustAlarm.Phase.RINGING,
                    onGo = { MustAlarm.dismiss(applicationContext); finish() },
                    onSnooze = { MustAlarm.snooze(applicationContext, alert); finish() },
                    onSilence = { MustAlarm.silence(applicationContext) },
                )
            }
        }
    }
}

@Composable
private fun AlarmScreen(
    alert: ClassReminders.Alert,
    ringing: Boolean,
    onGo: () -> Unit,
    onSnooze: () -> Unit,
    onSilence: () -> Unit,
) {
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000L - System.currentTimeMillis() % 1_000L)
            nowMs = System.currentTimeMillis()
        }
    }
    val pulse = rememberInfiniteTransition(label = "alarmPulse")
    val glow by pulse.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "glow",
    )
    val ring by pulse.animateFloat(
        initialValue = 1f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "ring",
    )

    val exam = alert.kind == ClassReminders.KIND_EXAM
    val verb = if (exam) "开考" else "上课"
    val leftSec = ((alert.startAt - nowMs) / 1000L).coerceAtLeast(0L)
    val countdown = when {
        alert.startAt <= 0L -> "${alert.lead} 分钟后$verb"
        leftSec <= 0L -> if (exam) "已经开考了" else "已经上课了"
        leftSec >= 3600L -> "%d:%02d:%02d 后$verb".format(leftSec / 3600, leftSec / 60 % 60, leftSec % 60)
        else -> "%02d:%02d 后$verb".format(leftSec / 60, leftSec % 60)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color(0xFF7F1019).copy(alpha = 0.75f + 0.25f * (if (ringing) glow else 0.4f)),
                        Color(0xFF2A0A0E),
                        Color(0xFF120608),
                    ),
                ),
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 26.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(36.dp))
            Box(
                modifier = Modifier
                    .size(92.dp)
                    .scale(if (ringing) ring else 1f)
                    .clip(CircleShape)
                    .background(Color(0xFFD92D3A).copy(alpha = if (ringing) 0.28f + 0.3f * glow else 0.25f))
                    .border(2.dp, Color(0xFFFF989E).copy(alpha = if (ringing) glow else 0.4f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text("⚠", fontSize = 40.sp, color = Color.White)
            }
            Spacer(Modifier.height(20.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xFFD92D3A))
                    .padding(horizontal = 14.dp, vertical = 5.dp),
            ) {
                Text(
                    text = when {
                        exam -> "考试${alert.reason.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()}"
                        alert.early -> "不得翘课 · 30 分钟预提醒"
                        else -> "不得翘课"
                    },
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
            }
            Spacer(Modifier.height(18.dp))
            Text(
                text = countdown,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFFFFD5D8),
                style = TabNumStyle,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = if (hasValidRoom(alert.room)) alert.room else "地点待定",
                fontSize = 46.sp,
                lineHeight = 52.sp,
                fontWeight = FontWeight.Black,
                color = Color.White,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = alert.course,
                fontSize = 17.sp,
                lineHeight = 23.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White.copy(alpha = 0.9f),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = listOf(alert.time, alert.sections).filter { it.isNotBlank() }.joinToString(" · "),
                fontSize = 14.sp,
                color = Color.White.copy(alpha = 0.66f),
                style = TabNumStyle,
            )
            if (!exam && alert.reason.isNotBlank()) {
                Spacer(Modifier.height(18.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .border(1.dp, Color(0xFFFF989E).copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Text(
                        text = "理由：${alert.reason}",
                        fontSize = 14.5.sp,
                        lineHeight = 20.sp,
                        color = Color(0xFFFFE4E6),
                    )
                }
            }

            Spacer(Modifier.weight(1f))

            if (ringing) {
                Text(
                    text = "点这里只停响铃",
                    fontSize = 13.sp,
                    color = Color.White.copy(alpha = 0.6f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .bouncyClick(pressedScale = 0.96f, onClick = onSilence)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
                Spacer(Modifier.height(10.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.White)
                        .bouncyClick(pressedScale = 0.96f, onClick = onGo),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("我出发了", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color(0xFFB4141F))
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .border(1.5.dp, Color.White.copy(alpha = 0.5f), RoundedCornerShape(18.dp))
                        .bouncyClick(pressedScale = 0.96f, onClick = onSnooze),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "${ClassReminders.SNOOZE_MINUTES} 分钟后再提醒",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
