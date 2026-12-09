package top.nyqking.tronclasslite.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

enum class LiteTab(val label: String, val icon: LiteIcon) {
    Rollcall("签到", LiteIcon.Radar),
    Tasks("作业", LiteIcon.Task),
    Courses("课程", LiteIcon.Book),
}

/**
 * 课表同款跟手 iOS 26 液态玻璃悬浮 Dock：
 * - 支持直接点击、沿底栏横向跟手拖拽、以及与全屏 HorizontalPager 1:1 实时联动；
 * - 滑动过程产生果冻弹性拉伸形变，切格时触发轻触觉刻度反馈。
 */
@Composable
fun LiquidGlassDock(
    selected: LiteTab,
    liveRollcallCount: Int,
    todoCount: Int,
    onSelect: (LiteTab) -> Unit,
    modifier: Modifier = Modifier,
    externalProgress: Float? = null,
) {
    val p = LocalLiteColors.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val tabs = LiteTab.entries
    val count = tabs.size
    val selectedIdx = tabs.indexOf(selected).coerceAtLeast(0)
    val shape = RoundedCornerShape(999.dp)

    val pillPos = remember { Animatable(selectedIdx.toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    var dragSpeed by remember { mutableFloatStateOf(0f) }
    var lastHapticIndex by remember { mutableStateOf(selectedIdx) }

    LaunchedEffect(externalProgress, dragging) {
        if (!dragging && externalProgress != null) {
            val clamped = externalProgress.coerceIn(0f, (count - 1).toFloat())
            pillPos.snapTo(clamped)
            val nearest = clamped.roundToInt().coerceIn(0, count - 1)
            if (nearest != lastHapticIndex) {
                lastHapticIndex = nearest
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        }
    }

    LaunchedEffect(selectedIdx) {
        if (!dragging && externalProgress == null) {
            pillPos.animateTo(
                targetValue = selectedIdx.toFloat(),
                animationSpec = spring(dampingRatio = 0.50f, stiffness = 340f),
            )
            lastHapticIndex = selectedIdx
        }
    }

    val current = if (!dragging && externalProgress != null) {
        externalProgress.coerceIn(-0.08f, (count - 1) + 0.08f)
    } else {
        pillPos.value
    }
    val fractional = abs(current - current.roundToInt()).coerceIn(0f, 0.5f)
    val velocityBoost = (abs(pillPos.velocity) / 14f).coerceIn(0f, 0.35f)
    val dragBoost = (abs(dragSpeed) / 45f).coerceIn(0f, 0.25f)
    val jellyEnergy = (sin(fractional * Math.PI).toFloat() * 0.92f + velocityBoost + dragBoost).coerceIn(0f, 1f)

    val stretchX = 1f + jellyEnergy * 0.16f
    val squishY = 1f - jellyEnergy * 0.10f

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 28.dp, vertical = 10.dp),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(62.dp)
                .shadow(
                    elevation = if (p.dark) 20.dp else 14.dp,
                    shape = shape,
                    ambientColor = if (p.dark) Color.Black.copy(alpha = 0.65f) else Color(0x28362916),
                    spotColor = if (p.dark) Color.Black.copy(alpha = 0.65f) else Color(0x1E362916),
                ),
            shape = shape,
            color = Color.Transparent,
            border = BorderStroke(0.9.dp, p.glassBorder),
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(p.glassTop, p.glassBottom)))
                    .padding(5.dp)
                    .pointerInput(count) {
                        detectHorizontalDragGestures(
                            onDragStart = {
                                dragging = true
                                dragSpeed = 0f
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                val slotW = size.width / count.toFloat()
                                if (slotW > 1f) {
                                    dragSpeed = dragAmount
                                    val target = (pillPos.value + dragAmount / slotW).coerceIn(-0.14f, (count - 1) + 0.14f)
                                    scope.launch { pillPos.snapTo(target) }
                                    val nearest = target.roundToInt().coerceIn(0, count - 1)
                                    if (nearest != lastHapticIndex) {
                                        lastHapticIndex = nearest
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                }
                            },
                            onDragEnd = {
                                val target = pillPos.value.roundToInt().coerceIn(0, count - 1)
                                dragging = false
                                dragSpeed = 0f
                                onSelect(tabs[target])
                                scope.launch {
                                    pillPos.animateTo(
                                        targetValue = target.toFloat(),
                                        animationSpec = spring(dampingRatio = 0.48f, stiffness = 340f),
                                    )
                                }
                            },
                            onDragCancel = {
                                dragging = false
                                dragSpeed = 0f
                                scope.launch {
                                    pillPos.animateTo(
                                        targetValue = selectedIdx.toFloat(),
                                        animationSpec = spring(dampingRatio = 0.55f, stiffness = 360f),
                                    )
                                }
                            },
                        )
                    }
                    .pointerInput(count) {
                        detectTapGestures { offset ->
                            val idx = ((offset.x / size.width) * count).toInt().coerceIn(0, count - 1)
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelect(tabs[idx])
                        }
                    },
            ) {
                val slotWidth = maxWidth / count
                val density = LocalDensity.current
                val offsetPx = with(density) { (slotWidth * current).toPx() }

                // 跟手果冻滑动液态玻璃透镜胶囊
                Box(
                    modifier = Modifier
                        .offset { IntOffset(offsetPx.roundToInt(), 0) }
                        .width(slotWidth)
                        .fillMaxHeight()
                        .padding(horizontal = 2.dp)
                        .graphicsLayer {
                            scaleX = stretchX
                            scaleY = squishY
                        }
                        .clip(shape)
                        .background(Brush.verticalGradient(listOf(p.dockLensTop, p.dockLensBottom)))
                        .border(1.dp, p.dockLensBorder, shape),
                )

                Row(modifier = Modifier.fillMaxSize()) {
                    tabs.forEachIndexed { idx, tab ->
                        val proximity = (1f - abs(current - idx)).coerceIn(0f, 1f)
                        val tint by animateColorAsState(
                            targetValue = if (proximity > 0.5f) p.primary else p.ink3,
                            animationSpec = tween(140),
                            label = "dock_tint_$idx",
                        )
                        val badgeCount = when (tab) {
                            LiteTab.Rollcall -> liveRollcallCount
                            LiteTab.Tasks -> todoCount
                            else -> 0
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .graphicsLayer {
                                    val s = 0.95f + 0.07f * proximity
                                    scaleX = s
                                    scaleY = s
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Box(contentAlignment = Alignment.TopEnd) {
                                    LiteIconView(
                                        icon = tab.icon,
                                        tint = tint,
                                        size = 20.dp,
                                        strokeWidthDp = if (proximity > 0.5f) 2.0f else 1.7f,
                                    )
                                    if (badgeCount > 0) {
                                        Box(
                                            modifier = Modifier
                                                .offset(x = 6.dp, y = (-3).dp)
                                                .size(if (tab == LiteTab.Rollcall) 8.dp else 7.dp)
                                                .clip(CircleShape)
                                                .background(if (tab == LiteTab.Rollcall) p.signal else p.amber),
                                        )
                                    }
                                }
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = tab.label,
                                    color = tint,
                                    fontSize = 11.sp,
                                    fontWeight = if (proximity > 0.5f) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
