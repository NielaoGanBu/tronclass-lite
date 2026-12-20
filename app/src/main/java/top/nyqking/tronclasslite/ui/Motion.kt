package top.nyqking.tronclasslite.ui

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.composed
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sign
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 课表同款不对称弹簧按压：按下干脆、松手欠阻尼 Q 弹回弹，并支持轻触觉反馈。
 */
fun Modifier.springClickable(
    enabled: Boolean = true,
    scaleTarget: Float = 0.958f,
    haptic: Boolean = true,
    pressedColor: Color = Color.Transparent,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    onClick: () -> Unit,
): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val hapticFeedback = LocalHapticFeedback.current
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) scaleTarget else 1f,
        animationSpec = if (pressed) {
            spring(dampingRatio = 0.9f, stiffness = 950f)
        } else {
            spring(dampingRatio = 0.46f, stiffness = 420f)
        },
        label = "press_scale",
    )
    val click = {
        if (haptic) hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onClick()
    }
    val gesture = if (onLongClick == null) {
        Modifier.clickable(interaction, indication = null, enabled = enabled, onClick = click)
    } else {
        Modifier.combinedClickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            onLongClickLabel = onLongClickLabel,
            hapticFeedbackEnabled = false,
            onLongClick = {
                if (haptic) hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                onLongClick()
            },
            onClick = click,
        )
    }
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .drawWithContent {
            drawContent()
            if (pressed && enabled) drawRect(pressedColor)
        }
        .then(gesture)
}

/**
 * 多卡片级联惯性弹性状态（参考课表 App ElasticScrollState）：
 * 仅消费纵向滚动与越界拖拽，绝不干扰 HorizontalPager 横向切页手势。
 */
@Stable
class LiteElasticScrollState {
    var overscrollY by mutableFloatStateOf(0f)
        internal set
    var scrollImpulse by mutableFloatStateOf(0f)
        internal set
    var isDraggingEdge by mutableStateOf(false)
        internal set
    var lastPullSign by mutableFloatStateOf(1f)
        internal set
}

val LocalLiteElasticScroll = compositionLocalOf<LiteElasticScrollState?> { null }

@Composable
fun LiteElasticOverscrollBox(
    modifier: Modifier = Modifier,
    maxPullDp: Dp = 110.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val maxPullPx = with(density) { maxPullDp.toPx() }
    val maxImpulsePx = with(density) { 15.dp.toPx() }
    val state = remember { LiteElasticScrollState() }
    val overscrollAnim = remember { Animatable(0f) }
    var impulseDecayJob by remember { mutableStateOf<Job?>(null) }

    fun releaseEdge() {
        state.isDraggingEdge = false
        if (abs(state.overscrollY) > 0.5f) {
            scope.launch {
                overscrollAnim.snapTo(state.overscrollY)
                overscrollAnim.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(dampingRatio = 0.62f, stiffness = 320f),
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
                if (abs(consumed.y) > 0.5f && state.overscrollY == 0f) {
                    val push = (consumed.y * 0.22f).coerceIn(-maxImpulsePx, maxImpulsePx)
                    state.scrollImpulse = (state.scrollImpulse * 0.55f + push * 0.45f)
                        .coerceIn(-maxImpulsePx, maxImpulsePx)
                    state.lastPullSign = if (consumed.y > 0f) 1f else -1f
                    scheduleImpulseDecay()
                }

                if (source == NestedScrollSource.UserInput && available.y != 0f) {
                    state.isDraggingEdge = true
                    state.scrollImpulse = 0f
                    val cur = state.overscrollY
                    val resistance = 1f / (1f + abs(cur) / (maxPullPx * 0.68f))
                    val delta = available.y * 0.48f * resistance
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
                    val kick = (available.y / 260f).coerceIn(-maxImpulsePx, maxImpulsePx)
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
        LocalLiteElasticScroll provides state,
    ) {
        Box(
            modifier = modifier.nestedScroll(connection),
            content = content,
        )
    }
}

/**
 * 级联果冻弹性卡片：每张卡片按索引递进跟随纵向拖拽和惯性波动，松手时波浪回弹。
 */
@Composable
fun LiteElasticCard(
    index: Int,
    totalCount: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val state = LocalLiteElasticScroll.current
    val safeCount = totalCount.coerceAtLeast(1)
    // Bound displacement on long lists so far-away rows cannot overshoot the viewport.
    val clampedIdx = index.coerceIn(0, safeCount - 1).coerceAtMost(8)
    val fromBottom = (safeCount - 1 - index).coerceIn(0, 8)

    val pull = state?.overscrollY ?: 0f
    val impulse = state?.scrollImpulse ?: 0f
    val dragging = state?.isDraggingEdge ?: false
    val pullSign = state?.lastPullSign ?: 1f

    val targetY = when {
        pull > 0.2f -> pull * (0.26f + clampedIdx * 0.22f)
        pull < -0.2f -> pull * (0.26f + fromBottom * 0.22f)
        impulse > 0.2f -> impulse * (0.16f + clampedIdx * 0.16f)
        impulse < -0.2f -> impulse * (0.16f + fromBottom * 0.16f)
        else -> 0f
    }

    val waveOrder = if (pullSign >= 0f) clampedIdx else fromBottom
    val stiffness = if (dragging) {
        (760f - waveOrder * 80f).coerceAtLeast(240f)
    } else {
        (385f - waveOrder * 36f).coerceAtLeast(155f)
    }
    val damping = if (dragging) 0.78f else (0.58f - waveOrder * 0.02f).coerceAtLeast(0.45f)

    val animatedY by animateFloatAsState(
        targetValue = targetY,
        animationSpec = spring(dampingRatio = damping, stiffness = stiffness),
        label = "liteElasticCard$index",
    )

    Box(modifier = modifier.graphicsLayer { translationY = animatedY }) {
        content()
    }
}

/**
 * 兼容常规容器的果冻越界修饰符。
 */
fun Modifier.jellyOverscroll(
    allowTopPull: Boolean = true,
): Modifier = composed {
    val scope = rememberCoroutineScope()
    val offsetY = remember { Animatable(0f) }

    val connection = remember(allowTopPull) {
        object : NestedScrollConnection {
            private fun damped(raw: Float): Float {
                val maxPx = 120f
                return sign(raw) * maxPx * (1f - exp(-abs(raw) / 240f))
            }

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                val cur = offsetY.value
                if ((cur > 0.5f && available.y < 0f) || (cur < -0.5f && available.y > 0f)) {
                    val next = cur + available.y * 0.55f
                    val clamped = if ((cur > 0f && next <= 0f) || (cur < 0f && next >= 0f)) 0f else next
                    val consumed = (clamped - cur) / 0.55f
                    scope.launch { offsetY.snapTo(clamped) }
                    return Offset(0f, consumed)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                if (abs(available.y) < 0.5f) return Offset.Zero
                if (!allowTopPull && available.y > 0f && offsetY.value >= 0f) return Offset.Zero
                val target = damped(offsetY.value + available.y * 0.42f)
                scope.launch { offsetY.snapTo(target) }
                return Offset(0f, available.y)
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (abs(offsetY.value) > 0.5f) {
                    offsetY.animateTo(0f, spring(dampingRatio = 0.56f, stiffness = 320f))
                }
                return Velocity.Zero
            }
        }
    }

    this
        .nestedScroll(connection)
        .graphicsLayer {
            val y = offsetY.value
            translationY = y
            val ratio = (abs(y) / 120f).coerceIn(0f, 1f)
            scaleY = 1f + ratio * 0.02f
            scaleX = 1f - ratio * 0.006f
            transformOrigin = if (y >= 0f) TransformOrigin(0.5f, 0f) else TransformOrigin(0.5f, 1f)
        }
}

/**
 * 子页面左边缘 1:1 跟手右滑返回容器：
 * 仅在屏幕左侧 36.dp 热区响应向右拖拽，松手按位置/速度弹簧回弹或滑出返回。
 */
@Composable
fun InteractiveSwipeBackContainer(
    enabled: Boolean = true,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val edgeZonePx = with(density) { 36.dp.toPx() }
    val dragX = remember { Animatable(0f) }
    val back by rememberUpdatedState(onBack)

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val progress = (dragX.value / widthPx).coerceIn(0f, 1f)

        // 父级只在边缘向右越过触摸阈值后接管。透明的覆盖层会截走返回按钮的点击和左侧滚动。
        val swipe = Modifier.pointerInput(enabled, widthPx, edgeZonePx) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (down.position.x > edgeZonePx) return@awaitEachGesture
                var rejected = false
                val start = awaitTouchSlopOrCancellation(down.id) { change, delta ->
                    if (!rejected && delta.x > abs(delta.y)) change.consume() else rejected = true
                } ?: return@awaitEachGesture
                val tracker = VelocityTracker()
                tracker.addPosition(down.uptimeMillis, down.position)
                tracker.addPosition(start.uptimeMillis, start.position)
                val from = start.position.x - dragX.value
                var distance = dragX.value
                val released = drag(start.id) { change ->
                    change.consume()
                    tracker.addPosition(change.uptimeMillis, change.position)
                    distance = (change.position.x - from).coerceIn(0f, widthPx)
                    val next = distance
                    scope.launch { dragX.snapTo(next) }
                }
                val pop = released && (distance > widthPx * .28f ||
                    (tracker.calculateVelocity().x > 850f && distance > 24f))
                scope.launch {
                    if (pop) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        dragX.animateTo(widthPx, spring(dampingRatio = .9f, stiffness = 460f))
                        back()
                    } else {
                        dragX.animateTo(0f, spring(dampingRatio = .72f, stiffness = 420f))
                    }
                }
            }
        }

        // 底层半透明压暗遮罩随拖拽进度消散
        if (progress > 0.005f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.24f * (1f - progress))),
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(swipe)
                .graphicsLayer {
                    translationX = dragX.value
                    val s = 1f - progress * 0.028f
                    scaleX = s
                    scaleY = s
                    val corner = progress * 24.dp.toPx()
                    if (corner > 0.5f) {
                        shape = RoundedCornerShape(corner)
                        clip = true
                    }
                },
        ) {
            content()
        }
    }
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    radius: Dp = LiteSize.card,
    onClick: (() -> Unit)? = null,
    glow: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalLiteColors.current
    val shape = RoundedCornerShape(radius)
    val base = if (onClick == null) modifier else modifier.clip(shape).springClickable(
        scaleTarget = .98f, pressedColor = p.ink.copy(alpha = if (p.dark) .04f else .03f), onClick = onClick,
    )
    Surface(
        modifier = base,
        shape = shape,
        color = p.card,
        border = if (p.dark) BorderStroke(.5.dp, p.paperEdge) else null,
    ) {
        Column(
            modifier = if (!glow) Modifier else Modifier.drawBehind {
                drawRect(Brush.radialGradient(
                    listOf(p.signalGlow, Color.Transparent), Offset(size.width, 0f), size.width * .74f,
                ))
            },
            content = content,
        )
    }
}

@Composable
fun SpotCard(
    modifier: Modifier = Modifier,
    radius: Dp = LiteSize.hero,
    onClick: (() -> Unit)? = null,
    glow: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) = GlassCard(modifier.fillMaxWidth(), radius, onClick, glow, content)

@Composable
internal fun SignalDot(size: Dp = 6.dp) {
    val color = LocalLiteColors.current.signal
    val pulse by rememberInfiniteTransition(label = "live").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1600, easing = CubicBezierEasing(0f, 0f, .2f, 1f))),
        label = "pulse",
    )
    Canvas(Modifier.size(size)) {
        drawCircle(color.copy(alpha = .55f * (1f - pulse)), this.size.width * (.5f + .8f * pulse))
        drawCircle(color)
    }
}

@Composable
internal fun SkeletonBlock(modifier: Modifier, radius: Dp = LiteSize.card) {
    val p = LocalLiteColors.current
    val phase by rememberInfiniteTransition(label = "loading").animateFloat(
        -1f, 1f, infiniteRepeatable(tween(1200, easing = LinearEasing)), label = "shimmer",
    )
    Box(modifier.clip(RoundedCornerShape(radius)).background(p.cardAlt).drawBehind {
        val x = phase * size.width
        val shine = Color.White.copy(alpha = if (p.dark) .06f else .55f)
        drawRect(Brush.horizontalGradient(listOf(Color.Transparent, shine, Color.Transparent), x, x + size.width))
    })
}

@Composable
internal fun LoadingPaper() {
    Column(Modifier.fillMaxWidth().padding(LiteSize.page), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(5) { SkeletonBlock(Modifier.fillMaxWidth().height(if (it == 0) 156.dp else 72.dp)) }
    }
}

// Record only the scrolling pager. The two small glass panes sample that layer,
// so the blur never includes their own labels, icons or touch feedback.
private class GlassBackdrop(val layer: GraphicsLayer) {
    var origin by mutableStateOf(Offset.Zero)
}

private val LocalBackdrop = compositionLocalOf<GlassBackdrop?> { null }

@Composable
internal fun HomeSurface(content: @Composable BoxScope.(Modifier) -> Unit) {
    val p = LocalLiteColors.current
    val backdrop = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val layer = rememberGraphicsLayer()
        remember(layer) { GlassBackdrop(layer) }
    } else null
    val capture = if (backdrop == null) Modifier else Modifier
        .onGloballyPositioned { backdrop.origin = it.positionInRoot() }
        .drawWithContent {
            backdrop.layer.record { this@drawWithContent.drawContent() }
            drawLayer(backdrop.layer)
        }
    CompositionLocalProvider(LocalBackdrop provides backdrop) {
        Box(Modifier.fillMaxSize()) {
            content(capture)
            Spacer(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .windowInsetsBottomHeight(WindowInsets.navigationBars).background(p.canvas.copy(alpha = .84f)))
        }
    }
}

@Composable
internal fun BoxScope.GlassBackdropPane() {
    val backdrop = LocalBackdrop.current
    if (backdrop == null) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            Spacer(Modifier.matchParentSize().background(LocalLiteColors.current.card.copy(alpha = .62f)))
        }
        return
    }
    var position by remember { mutableStateOf(Offset.Zero) }
    Spacer(
        Modifier.matchParentSize()
            .onGloballyPositioned { position = it.positionInRoot() }
            .blur(24.dp)
            .drawBehind {
                val delta = backdrop.origin - position
                translate(delta.x, delta.y) { drawLayer(backdrop.layer) }
            },
    )
}

@Composable
internal fun homePadding(hasDock: Boolean = true): PaddingValues = PaddingValues(
    start = LiteSize.page, end = LiteSize.page,
    top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + LiteSize.bar + LiteSize.gap,
    bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() +
        if (hasDock) LiteSize.dock + 28.dp else LiteSize.page,
)

// One mounted layout. Reversing during exit resumes from the current opacity.
// The entry clock is shared by all rows, so scrolling never restarts a card animation.
@Stable
internal class CourseLayoutMotion(initialGrid: Boolean) {
    var grid by mutableStateOf(initialGrid)
        private set
    private val exit = Animatable(0f)
    private val elapsed = Animatable(245f)

    suspend fun select(target: Boolean) {
        if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f) {
            grid = target
            exit.snapTo(0f)
            elapsed.snapTo(245f)
            return
        }
        val leaving = target != grid
        val distance = if (leaving) 1f - exit.value else exit.value
        if (distance > 0f) {
            exit.animateTo(if (leaving) 1f else 0f, tween((120 * distance).toInt(), easing = FastOutLinearInEasing))
        }
        if (leaving) {
            elapsed.snapTo(0f)
            grid = target
            exit.snapTo(0f)
        }
        if (elapsed.value < 245f) {
            elapsed.animateTo(245f, tween((245f - elapsed.value).toInt(), easing = LinearEasing))
        }
    }

    val exitFraction: Float get() = exit.value

    fun entryFraction(row: Int): Float {
        val t = ((elapsed.value - row.coerceIn(0, 4) * 10) / 205f).coerceIn(0f, 1f)
        val position = t * CourseEntry.lastIndex
        val index = position.toInt().coerceAtMost(CourseEntry.lastIndex - 1)
        return CourseEntry[index] + (CourseEntry[index + 1] - CourseEntry[index]) * (position - index)
    }
}

// Samples of the simulator's normalized --ease-pager spring, including its small overshoot.
private val CourseEntry = floatArrayOf(
    0f, .038f, .131f, .253f, .385f, .514f, .631f, .733f, .817f, .885f, .936f, .974f, 1f,
    1.017f, 1.027f, 1.031f, 1.031f, 1.03f, 1.026f, 1.022f, 1.018f, 1.014f, 1.011f, 1.007f, 1f,
)

internal fun Modifier.courseCard(motion: CourseLayoutMotion, row: Int) = graphicsLayer {
    val progress = motion.entryFraction(row)
    alpha = progress.coerceIn(0f, 1f) * (1f - motion.exitFraction)
    translationY = (1f - progress) * 7.dp.toPx()
    scaleX = 1f - .016f * motion.exitFraction
    scaleY = scaleX
}

@Composable
fun SectionLabel(
    title: String,
    modifier: Modifier = Modifier,
    trailing: String? = null,
    urgent: Boolean = false,
) {
    val p = LocalLiteColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (urgent) {
            Box(Modifier.size(6.dp).background(p.signal, CircleShape))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = title, modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.sp, lineHeight = 18.sp),
            color = p.ink2,
        )
        if (!trailing.isNullOrBlank()) {
            Text(
                text = trailing,
                style = MaterialTheme.typography.labelMedium,
                color = p.ink3,
            )
        }
    }
}

@Composable
fun GlassBadge(
    text: String,
    fg: Color,
    bg: Color,
    modifier: Modifier = Modifier,
    live: Boolean = false,
) {
    Row(
        modifier = modifier.background(bg, CircleShape).heightIn(min = 22.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (live) {
            SignalDot()
            Spacer(Modifier.width(6.dp))
        }
        Text(text, color = fg, style = MaterialTheme.typography.labelMedium,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun GlassTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    scrolled: Boolean = false,
    animateHeading: Boolean = false,
    status: Color? = null,
    headingContent: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val p = LocalLiteColors.current
    val rule by animateFloatAsState(if (scrolled) 1f else 0f, tween(160), label = "bar_rule")
    Box(modifier) {
        GlassBackdropPane()
        Column(
            modifier = Modifier.fillMaxWidth().background(p.glass).statusBarsPadding().drawBehind {
                drawLine(p.line.copy(alpha = p.line.alpha * rule), Offset(0f, size.height),
                    Offset(size.width, size.height), 1.dp.toPx())
            },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = LiteSize.bar)
                    .padding(start = if (onBack != null) 8.dp else if (headingContent != null) 12.dp else 20.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) {
                    GlassIconButton(LiteIcon.Back, onBack)
                    Spacer(Modifier.width(4.dp))
                }
                val heading: @Composable (Pair<String, String?>) -> Unit = { (title, subtitle) ->
                    Column {
                        Text(
                            text = title,
                            color = p.ink,
                            style = if (onBack == null) MaterialTheme.typography.headlineSmall
                                else MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!subtitle.isNullOrBlank()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (status != null) {
                                    Box(Modifier.size(6.dp).background(status, CircleShape))
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = p.ink2,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                Box(Modifier.weight(1f)) {
                    if (headingContent != null) headingContent()
                    else if (animateHeading) {
                        AnimatedContent(
                            targetState = title to subtitle,
                            contentKey = { it.first },
                            transitionSpec = {
                                (fadeIn(tween(140)) + slideInVertically(tween(165)) { it / 5 })
                                    .togetherWith(fadeOut(tween(90)) + slideOutVertically(tween(105)) { -it / 5 })
                            },
                            label = "campus_page_heading",
                        ) { heading(it) }
                    } else heading(title to subtitle)
                }
                Row(verticalAlignment = Alignment.CenterVertically, content = actions)
            }
        }
    }
}

@Composable
fun GlassIconButton(
    icon: LiteIcon,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = LocalLiteColors.current.ink,
    bg: Color = Color.Transparent,
    spinning: Boolean = false,
    label: String? = null,
) {
    val p = LocalLiteColors.current
    val spin = if (spinning) rememberInfiniteTransition(label = "refresh").animateFloat(
        0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "spin",
    ) else null
    val description = label ?: when (icon) {
        LiteIcon.Back -> "返回"
        LiteIcon.Scan -> "扫一扫"
        LiteIcon.Refresh -> "刷新"
        LiteIcon.More -> "课程管理与配色"
        LiteIcon.Palette -> "课程配色"
        LiteIcon.Settings -> "设置"
        LiteIcon.Close -> "关闭"
        LiteIcon.Download -> "下载"
        LiteIcon.External -> "打开网页版"
        LiteIcon.Share -> "分享文件"
        LiteIcon.Plus -> "新增"
        LiteIcon.Torch -> "手电筒"
        LiteIcon.School -> "选择学校"
        else -> null
    }
    Box(
        modifier.size(44.dp).padding(2.dp).clip(CircleShape).background(bg)
            .semantics { if (description != null) contentDescription = description }
            .springClickable(scaleTarget = .9f, pressedColor = p.cardAlt.copy(alpha = .55f), onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        LiteIconView(icon, tint, size = 20.dp, modifier = Modifier.graphicsLayer { rotationZ = spin?.value ?: 0f })
    }
}

@Composable
fun EmptyPlaceholder(
    icon: LiteIcon,
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val p = LocalLiteColors.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Surface(
                modifier = Modifier.size(64.dp),
                shape = CircleShape,
                color = p.primarySoft,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    LiteIconView(icon, tint = p.primary, size = 24.dp)
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, color = p.ink)
            Spacer(Modifier.height(4.dp))
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = p.ink2, textAlign = TextAlign.Center)
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.height(14.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(p.primary)
                        .springClickable(onClick = onAction)
                        .padding(horizontal = 18.dp, vertical = 9.dp),
                ) {
                    Text(actionLabel, color = p.onPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
