package top.nyqking.kb.ui

import android.graphics.Matrix
import android.graphics.SweepGradient
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalTime
import kotlin.math.ceil
import top.nyqking.kb.Schedule

/**
 * 方案 A 核心招牌组件：悬浮玻璃卡片 + 顺时针巡航边缘流光。
 * - 支持平时（冰蓝→钴蓝）与不得翘课（绯红→樱桃红）平滑颜色渐变；
 * - 支持根据状态调整流光转速（正在上课较快、下一节温和、静默较缓）；
 * - 带有色弥散投影 + 微弱外光晕 + 按压弹簧回弹。
 */
@Composable
fun FloatingGlowCard(
    modifier: Modifier = Modifier,
    glowActive: Boolean = true,
    isMust: Boolean = false,
    isLive: Boolean = false,
    isQuiet: Boolean = false,
    cornerRadius: Dp = 22.dp,
    elevation: Dp = 18.dp,
    cardBackground: Brush? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = LocalKbColors.current
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(cornerRadius)

    val targetMain = if (isMust) colors.must else colors.glowMain
    val targetHi = if (isMust) colors.mustGlowHi else colors.glowHi
    val glowMain by animateColorAsState(targetMain, tween(420), label = "glowMain")
    val glowHi by animateColorAsState(targetHi, tween(420), label = "glowHi")

    val cycleMs = when {
        isLive -> 3800
        isQuiet -> 8500
        else -> 5200
    }
    val infinite = rememberInfiniteTransition(label = "cardFlow")
    val angle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = cycleMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "flowAngle",
    )

    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && onClick != null) 0.972f else 1f,
        animationSpec = if (pressed) {
            spring(dampingRatio = 0.88f, stiffness = 920f)
        } else {
            spring(dampingRatio = 0.48f, stiffness = 420f)
        },
        label = "pressScale",
    )

    val surfaceBrush = cardBackground ?: Brush.linearGradient(
        colors = listOf(colors.surface, colors.surfaceElevated),
    )

    val shadowAlpha = when {
        !glowActive -> if (colors.dark) 0.45f else 0.14f
        colors.dark -> 0.58f
        else -> 0.34f
    }
    val shadowColor = if (glowActive) glowMain.copy(alpha = shadowAlpha) else Color.Black.copy(alpha = shadowAlpha)
    val beamIntensity = if (isQuiet) 0.58f else 0.92f

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .drawBehind {
                if (glowActive) {
                    // 柔和的底部弥散光晕，强化悬浮感
                    val haloRadius = (size.maxDimension * 0.62f).coerceAtLeast(1f)
                    drawRoundRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                glowMain.copy(alpha = if (colors.dark) 0.22f else 0.12f),
                                Color.Transparent,
                            ),
                            center = Offset(size.width * 0.5f, size.height * 0.58f),
                            radius = haloRadius,
                        ),
                        topLeft = Offset(-6.dp.toPx(), 2.dp.toPx()),
                        size = Size(size.width + 12.dp.toPx(), size.height + 10.dp.toPx()),
                        cornerRadius = CornerRadius((cornerRadius + 6.dp).toPx()),
                    )
                }
            }
            .shadow(
                elevation = if (glowActive) elevation else 5.dp,
                shape = shape,
                ambientColor = shadowColor,
                spotColor = shadowColor,
            )
            .clip(shape)
            .background(surfaceBrush)
            .border(
                width = 1.dp,
                color = if (colors.dark) Color.White.copy(alpha = 0.09f) else colors.border,
                shape = shape,
            )
            .drawWithContent {
                drawContent()
                if (glowActive && size.width > 0f && size.height > 0f) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val transparent = Color.Transparent.toArgb()
                    val faint = glowMain.copy(alpha = 0.14f * beamIntensity).toArgb()
                    val soft = glowMain.copy(alpha = 0.40f * beamIntensity).toArgb()
                    val hi = glowHi.copy(alpha = 0.98f * beamIntensity).toArgb()
                    val main = glowMain.copy(alpha = 0.95f * beamIntensity).toArgb()

                    val shader = SweepGradient(
                        cx,
                        cy,
                        intArrayOf(transparent, faint, transparent, soft, hi, main, transparent),
                        floatArrayOf(0f, 0.25f, 0.50f, 0.74f, 0.88f, 0.945f, 0.995f),
                    )
                    val matrix = Matrix().apply { setRotate(angle, cx, cy) }
                    shader.setLocalMatrix(matrix)
                    val brush = ShaderBrush(shader)

                    val cr = cornerRadius.toPx()
                    // 外层柔光笔触
                    val bloomStroke = 5.5.dp.toPx()
                    drawRoundRect(
                        brush = brush,
                        topLeft = Offset(bloomStroke / 2f, bloomStroke / 2f),
                        size = Size(size.width - bloomStroke, size.height - bloomStroke),
                        cornerRadius = CornerRadius((cr - bloomStroke / 2f).coerceAtLeast(0f)),
                        alpha = if (colors.dark) 0.34f else 0.24f,
                        style = Stroke(width = bloomStroke),
                    )
                    // 锐利细流光边
                    val crispStroke = 2.1.dp.toPx()
                    drawRoundRect(
                        brush = brush,
                        topLeft = Offset(crispStroke / 2f, crispStroke / 2f),
                        size = Size(size.width - crispStroke, size.height - crispStroke),
                        cornerRadius = CornerRadius((cr - crispStroke / 2f).coerceAtLeast(0f)),
                        style = Stroke(width = crispStroke),
                    )
                }
            }
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interaction,
                        indication = null,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onClick()
                        },
                    )
                } else {
                    Modifier
                }
            ),
        content = content,
    )
}

/**
 * 方案 A 精密双层节次尺（纯 Compose Canvas 矢量绘制，高分屏绝对清晰）：
 * - 上层：按真实起止时长绘制的每节课色段（已上变浅、未上中灰、焦点高亮蓝/红）；
 * - 中层：每半小时一根的精密刻度线（整点加长加深）；
 * - 指针：贯穿两层的发光「现在」竖线 + 顶部带底色描边的圆点；
 * - 下层：每四小时一个等宽整点标尺（08:00、12:00、16:00、20:00）。
 */
@Composable
fun PrecisionDayRuler(
    periods: List<Pair<Int, Schedule.Period>>,
    slots: List<Schedule.Slot>,
    focus: Schedule.Slot?,
    focusMust: Boolean,
    nowTime: LocalTime?,
    clockLabel: (LocalTime) -> String = { it.hm() },
    modifier: Modifier = Modifier,
) {
    if (periods.isEmpty()) return
    val colors = LocalKbColors.current
    val t0 = periods.first().second.start.toMinutes()
    val t1 = periods.last().second.end.toMinutes()
    if (t1 <= t0) return

    val accentColor by animateColorAsState(
        targetValue = if (focusMust) colors.must else colors.accent,
        animationSpec = tween(380),
        label = "rulerAccent",
    )

    val labelMinutes = remember(t0, t1) {
        val list = mutableListOf<Int>()
        var k = ceil(t0 / 240.0).toInt() * 240
        while (k <= t1) {
            list += k
            k += 240
        }
        list
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(27.dp),
        ) {
            val w = size.width
            fun xAt(min: Int): Float = ((min - t0).toFloat() / (t1 - t0) * w).coerceIn(0f, w)

            val segTop = 5.dp.toPx()
            val segH = 6.dp.toPx()
            val segR = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())
            val gap = 1.6.dp.toPx()
            val nowMin = nowTime?.toMinutes()

            // 1. 课程段
            for ((n, p) in periods) {
                val slot = slots.firstOrNull { n in it.course.startSection..it.course.endSection }
                val done = nowMin != null && p.end.toMinutes() <= nowMin
                val fill = when {
                    slot == null -> colors.rulerEmpty
                    slot == focus -> accentColor
                    done -> colors.rulerDone
                    else -> colors.rulerHas
                }
                val left = xAt(p.start.toMinutes()) + gap / 2f
                val right = (xAt(p.end.toMinutes()) - gap / 2f).coerceAtLeast(left + 2f)
                drawRoundRect(
                    color = fill,
                    topLeft = Offset(left, segTop),
                    size = Size(right - left, segH),
                    cornerRadius = segR,
                )
            }

            // 2. 半小时 & 整点精密刻度
            val tickTop = segTop + segH + 4.dp.toPx()
            val minorH = 4.5.dp.toPx()
            val majorH = 8.5.dp.toPx()
            val strokeW = 1.dp.toPx()
            var m = ceil(t0 / 30.0).toInt() * 30
            while (m <= t1) {
                val tx = xAt(m)
                val major = m % 60 == 0
                drawLine(
                    color = if (major) colors.tickMajor else colors.tickMinor,
                    start = Offset(tx, tickTop),
                    end = Offset(tx, tickTop + if (major) majorH else minorH),
                    strokeWidth = strokeW,
                )
                m += 30
            }

            // 3. 贯穿两层的「现在」竖线 + 顶部圆点
            if (nowMin != null && nowMin in t0..t1) {
                val nx = xAt(nowMin).coerceIn(4.dp.toPx(), w - 4.dp.toPx())
                val lineW = 2.dp.toPx()
                // 竖线柔和微光
                drawRoundRect(
                    color = accentColor.copy(alpha = 0.24f),
                    topLeft = Offset(nx - lineW * 1.4f, 2.dp.toPx()),
                    size = Size(lineW * 2.8f, tickTop + majorH - 1.dp.toPx()),
                    cornerRadius = CornerRadius(lineW, lineW),
                )
                // 主竖线
                drawRoundRect(
                    color = accentColor,
                    topLeft = Offset(nx - lineW / 2f, 3.dp.toPx()),
                    size = Size(lineW, tickTop + majorH - 2.dp.toPx()),
                    cornerRadius = CornerRadius(lineW / 2f, lineW / 2f),
                )
                // 顶部带卡片底色外圈的圆点
                val dotCenter = Offset(nx, 3.5.dp.toPx())
                drawCircle(color = colors.surface, radius = 5.dp.toPx(), center = dotCenter)
                drawCircle(color = accentColor, radius = 3.3.dp.toPx(), center = dotCenter)
            }
        }

        Spacer(Modifier.height(2.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            labelMinutes.forEachIndexed { idx, min ->
                if (idx > 0) Spacer(Modifier.weight(1f))
                Text(
                    text = clockLabel(LocalTime.of(min / 60, min % 60)),
                    fontSize = 10.5.sp,
                    lineHeight = 13.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium,
                    color = colors.muted.copy(alpha = 0.85f),
                    style = TabNumStyle,
                )
            }
        }
    }
}

private fun LocalTime.toMinutes(): Int = hour * 60 + minute
