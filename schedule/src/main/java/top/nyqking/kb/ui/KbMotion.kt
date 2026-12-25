package top.nyqking.kb.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 全站统一弹簧按压回弹修饰符：
 * 按下时干脆压低，松手时欠阻尼弹簧 Q 弹回弹，并附带轻触觉反馈。
 */
fun Modifier.bouncyClick(
    enabled: Boolean = true,
    pressedScale: Float = 0.945f,
    haptic: Boolean = true,
    role: Role? = null,
    onClick: () -> Unit,
): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val hapticFeedback = LocalHapticFeedback.current

    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) pressedScale else 1f,
        animationSpec = if (pressed) {
            spring(dampingRatio = 0.9f, stiffness = 950f)
        } else {
            spring(dampingRatio = 0.46f, stiffness = 420f)
        },
        label = "bouncyScale",
    )

    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            role = role,
            onClick = {
                if (haptic) hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        )
}

/**
 * 多卡片级联惯性弹性状态（类似 OriginOS / HyperOS / iOS 通知卡片）：
 * - overscrollY：顶部下拉（> 0）或底部上拉（< 0）时的越界拉力；
 * - scrollImpulse：正常上下滑动时的瞬时惯性冲量，让每张卡片滑动中也有微弱分离与追随感；
 * - lastPullSign：记录最后一次拉动方向，保证松手回弹时按正确先后顺序依次弹回。
 */
@Stable
class ElasticScrollState {
    var overscrollY by mutableFloatStateOf(0f)
        internal set
    var scrollImpulse by mutableFloatStateOf(0f)
        internal set
    var isDraggingEdge by mutableStateOf(false)
        internal set
    var lastPullSign by mutableFloatStateOf(1f)
        internal set
}

val LocalElasticScrollState = compositionLocalOf<ElasticScrollState?> { null }

/**
 * 级联惯性弹性滚动容器：
 * 配合内部每个矩形区块使用 [ElasticCard]，在顶部下拉、底部上拉以及快速上下滚动时，
 * 各个矩形卡片之间会像有真实质量与弹簧相连一样依次分开、错层流动，并在松手后按波浪顺序依次弹性回位。
 */
@Composable
fun ElasticOverscrollBox(
    modifier: Modifier = Modifier,
    maxPullDp: Dp = 128.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val maxPullPx = with(density) { maxPullDp.toPx() }
    val maxImpulsePx = with(density) { 18.dp.toPx() }
    val state = remember { ElasticScrollState() }
    val overscrollAnim = remember { Animatable(0f) }
    var impulseDecayJob by remember { mutableStateOf<Job?>(null) }

    fun releaseEdge() {
        state.isDraggingEdge = false
        if (abs(state.overscrollY) > 0.5f) {
            scope.launch {
                overscrollAnim.snapTo(state.overscrollY)
                overscrollAnim.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(dampingRatio = 0.64f, stiffness = 320f),
                ) {
                    state.overscrollY = value
                }
            }
        }
    }

    fun scheduleImpulseDecay() {
        impulseDecayJob?.cancel()
        impulseDecayJob = scope.launch {
            delay(55)
            state.scrollImpulse = 0f
        }
    }

    val connection = remember(maxPullPx, maxImpulsePx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val cur = state.overscrollY
                if (source == NestedScrollSource.UserInput && cur != 0f && available.y != 0f) {
                    // 往回拉时先平滑收回越界弹性
                    if ((cur > 0f && available.y < 0f) || (cur < 0f && available.y > 0f)) {
                        val next = if (cur > 0f) (cur + available.y).coerceAtLeast(0f) else (cur + available.y).coerceAtMost(0f)
                        val consumedY = next - cur
                        state.overscrollY = next
                        if (next == 0f) state.isDraggingEdge = false
                        return Offset(0f, consumedY)
                    }
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                // 1. 正常列表滚动时注入柔和的惯性冲量，让相邻矩形随滑动轻微拉开间距
                if (abs(consumed.y) > 0.5f && state.overscrollY == 0f) {
                    val push = (consumed.y * 0.24f).coerceIn(-maxImpulsePx, maxImpulsePx)
                    state.scrollImpulse = (state.scrollImpulse * 0.55f + push * 0.45f)
                        .coerceIn(-maxImpulsePx, maxImpulsePx)
                    state.lastPullSign = if (consumed.y > 0f) 1f else -1f
                    scheduleImpulseDecay()
                }

                // 2. 触达顶部或底部后继续拖拉：触发强橡皮筋越界拉力，驱动卡片明显分开
                if (source == NestedScrollSource.UserInput && available.y != 0f) {
                    state.isDraggingEdge = true
                    state.scrollImpulse = 0f
                    val cur = state.overscrollY
                    val resistance = 1f / (1f + abs(cur) / (maxPullPx * 0.68f))
                    val delta = available.y * 0.52f * resistance
                    val next = (cur + delta).coerceIn(-maxPullPx, maxPullPx)
                    state.overscrollY = next
                    if (next != 0f) state.lastPullSign = if (next > 0f) 1f else -1f
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                releaseEdge()
                if (abs(available.y) > 250f) {
                    val kick = (available.y / 240f).coerceIn(-maxImpulsePx, maxImpulsePx)
                    state.scrollImpulse = kick
                    state.lastPullSign = if (kick > 0f) 1f else -1f
                    scheduleImpulseDecay()
                }
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                releaseEdge()
                scheduleImpulseDecay()
                return Velocity.Zero
            }
        }
    }

    CompositionLocalProvider(
        LocalOverscrollFactory provides null,
        LocalElasticScrollState provides state,
    ) {
        Box(
            modifier = modifier.nestedScroll(connection),
            content = content,
        )
    }
}

/**
 * 级联惯性卡片包装器：
 * 放在 [ElasticOverscrollBox] 内的每一个矩形区块都套上它，传入顺序 [index] 和总区块数 [totalCount]：
 * - 顶部下拉时：index 越大的矩形往下拉得越远 → 相邻矩形之间肉眼可见地逐个拉开空隙；
 * - 底部上拉时：靠近顶部的矩形往上推得越远 → 相邻矩形从下往上逐个拉开空隙；
 * - 松手回弹时：每个矩形拥有略微递减的弹簧刚度，因此会像有惯性一样「一个接一个」依次弹性归位！
 */
@Composable
fun ElasticCard(
    index: Int,
    totalCount: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val state = LocalElasticScrollState.current
    val safeCount = totalCount.coerceAtLeast(1)
    val clampedIdx = index.coerceIn(0, safeCount - 1)
    val fromBottom = (safeCount - 1 - clampedIdx).coerceAtLeast(0)

    val pull = state?.overscrollY ?: 0f
    val impulse = state?.scrollImpulse ?: 0f
    val dragging = state?.isDraggingEdge ?: false
    val pullSign = state?.lastPullSign ?: 1f

    // 关键物理保证：无论拉哪个方向或顺滑滚动，相邻卡片的位移都严格保持「拉大间距」，绝不互相重叠！
    val targetY = when {
        pull > 0.2f -> {
            // 顶部下拉：越靠下的卡片位移越大 -> 卡片依次分开下滑
            val factor = 0.26f + clampedIdx * 0.28f
            pull * factor
        }
        pull < -0.2f -> {
            // 底部上拉：越靠上的卡片位移越大 -> 卡片依次分开上滑
            val factor = 0.26f + fromBottom * 0.28f
            pull * factor
        }
        impulse > 0.2f -> {
            // 手指向下快速滑动（内容往下跑）：下方卡片轻带惯性延迟向下张开
            impulse * (0.18f + clampedIdx * 0.22f)
        }
        impulse < -0.2f -> {
            // 手指向上快速滑动（内容往上跑）：上方卡片轻带惯性延迟向上张开
            impulse * (0.18f + fromBottom * 0.22f)
        }
        else -> 0f
    }

    // 波浪先后次序：下拉时由上往下依次传递，上拉时由下往上依次传递
    val waveOrder = if (pullSign >= 0f) clampedIdx else fromBottom
    val stiffness = if (dragging) {
        (760f - waveOrder * 82f).coerceAtLeast(240f)
    } else {
        (385f - waveOrder * 38f).coerceAtLeast(155f)
    }
    val damping = if (dragging) {
        0.78f
    } else {
        (0.58f - waveOrder * 0.022f).coerceAtLeast(0.45f)
    }

    val animatedY by animateFloatAsState(
        targetValue = targetY,
        animationSpec = spring(
            dampingRatio = damping,
            stiffness = stiffness,
        ),
        label = "elasticCard$index",
    )

    Box(
        modifier = modifier.graphicsLayer {
            translationY = animatedY
        },
    ) {
        content()
    }
}

/**
 * 弹窗与页面区块的微错峰节奏入场：
 * 轻快克制（40–45ms 错峰），让弹层与首页卡片显得有呼吸、有秩序。
 */
@Composable
fun StaggeredReveal(
    index: Int,
    modifier: Modifier = Modifier,
    stepDelayMs: Int = 42,
    offsetDp: Dp = 14.dp,
    content: @Composable () -> Unit,
) {
    val progress = remember { Animatable(0f) }
    val offsetPx = with(LocalDensity.current) { offsetDp.toPx() }

    LaunchedEffect(Unit) {
        if (index > 0) delay((index * stepDelayMs).toLong())
        progress.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                dampingRatio = 0.78f,
                stiffness = 430f,
            ),
        )
    }

    Box(
        modifier = modifier.graphicsLayer {
            val p = progress.value
            alpha = p.coerceIn(0f, 1f)
            translationY = (1f - p) * offsetPx
            val s = 0.975f + 0.025f * p
            scaleX = s
            scaleY = s
        },
    ) {
        content()
    }
}

@Composable
fun JellySegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    accentActive: Boolean = false,
    dangerActive: Boolean = false,
) {
    val colors = LocalKbColors.current
    val haptic = LocalHapticFeedback.current
    val count = options.size.coerceAtLeast(1)
    val pos = remember { Animatable(selectedIndex.toFloat()) }

    LaunchedEffect(selectedIndex) {
        pos.animateTo(
            targetValue = selectedIndex.toFloat(),
            animationSpec = spring(dampingRatio = 0.56f, stiffness = 380f),
        )
    }

    val frac = abs(pos.value - pos.value.roundToInt())
    val stretchX = 1f + sin(frac * Math.PI).toFloat() * 0.14f
    val squishY = 1f - sin(frac * Math.PI).toFloat() * 0.08f
    val outerShape = RoundedCornerShape(14.dp)
    val innerShape = RoundedCornerShape(10.dp)
    val pad = 3.dp

    val pillBg = when {
        dangerActive -> colors.must
        accentActive -> colors.accent
        else -> colors.surface
    }
    val activeText = when {
        dangerActive -> Color.White
        accentActive -> colors.onAccent
        else -> colors.text
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(outerShape)
            .background(colors.surfaceSubtle)
            .border(1.dp, colors.border, outerShape)
            .padding(pad),
    ) {
        val itemW = maxWidth / count
        val density = LocalDensity.current
        val offsetPx = with(density) { (itemW * pos.value).toPx() }

        Box(
            modifier = Modifier
                .offset { IntOffset(offsetPx.roundToInt(), 0) }
                .width(itemW)
                .fillMaxHeight()
                .graphicsLayer {
                    scaleX = stretchX
                    scaleY = squishY
                }
                .shadow(
                    elevation = 4.dp,
                    shape = innerShape,
                    ambientColor = Color.Black.copy(alpha = if (colors.dark) 0.4f else 0.14f),
                    spotColor = Color.Black.copy(alpha = if (colors.dark) 0.4f else 0.14f),
                )
                .clip(innerShape)
                .background(pillBg),
        )

        Row(modifier = Modifier.fillMaxSize()) {
            options.forEachIndexed { idx, label ->
                val active = idx == selectedIndex
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelect(idx)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        fontSize = 12.5.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        color = if (active) activeText else colors.muted,
                        maxLines = 1,
                        style = TabNumStyle,
                    )
                }
            }
        }
    }
}

/**
 * 精致弹簧玻璃确认弹窗：替代生硬瞬现的系统 AlertDialog。
 */
@Composable
fun SpringConfirmDialog(
    title: String,
    body: String,
    confirmText: String,
    dismissText: String = "取消",
    isDestructive: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalKbColors.current
    val anim = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        anim.animateTo(
            targetValue = 1f,
            animationSpec = spring(dampingRatio = 0.64f, stiffness = 420f),
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val p = anim.value
        val shape = RoundedCornerShape(24.dp)
        Column(
            modifier = Modifier
                .padding(horizontal = 28.dp)
                .widthIn(max = 360.dp)
                .graphicsLayer {
                    alpha = p.coerceIn(0f, 1f)
                    val s = 0.88f + 0.12f * p
                    scaleX = s
                    scaleY = s
                    translationY = (1f - p) * 28.dp.toPx()
                }
                .shadow(
                    elevation = 24.dp,
                    shape = shape,
                    ambientColor = Color.Black.copy(alpha = 0.35f),
                    spotColor = Color.Black.copy(alpha = 0.35f),
                )
                .clip(shape)
                .background(colors.surface)
                .border(1.dp, colors.border, shape)
                .padding(22.dp),
        ) {
            Text(
                text = title,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = colors.text,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = body,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = colors.muted,
            )
            Spacer(Modifier.height(20.dp))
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
                        .bouncyClick(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = dismissText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.text,
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isDestructive) colors.must else colors.dockActiveBg)
                        .bouncyClick(onClick = onConfirm),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = confirmText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isDestructive) colors.onMust else colors.dockActiveInk,
                    )
                }
            }
        }
    }
}
