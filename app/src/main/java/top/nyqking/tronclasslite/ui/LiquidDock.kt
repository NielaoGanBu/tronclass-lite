package top.nyqking.tronclasslite.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.launch

enum class LiteTab(val label: String, val icon: LiteIcon) {
    Today("今天", LiteIcon.Today),
    Schedule("课表", LiteIcon.Calendar),
    Rollcall("签到", LiteIcon.Radar),
    Tasks("作业", LiteIcon.Task),
    Courses("课程", LiteIcon.Book),
    Tools("校园", LiteIcon.Tools);

    val academic get() = this == Today || this == Schedule || this == Tools
}

/** 扫码只占一个按钮，不分配 Pager 页码，预加载、拖动和外部通知都不能打开相机。 */
internal sealed interface DockItem {
    val label: String
    val icon: LiteIcon
    data object Scan : DockItem {
        override val label = "扫码"
        override val icon = LiteIcon.Scan
    }
}

internal enum class DockPage(
    val section: LiteTab, override val label: String = section.label, override val icon: LiteIcon = section.icon,
) : DockItem {
    Today(LiteTab.Today),
    Schedule(LiteTab.Schedule),
    Study(LiteTab.Tasks, "学习", LiteIcon.Book),
    Campus(LiteTab.Tools),
    Rollcall(LiteTab.Rollcall),
    Tasks(LiteTab.Tasks),
    Courses(LiteTab.Courses);

    operator fun contains(tab: LiteTab) = tab == section || (this == Study && tab == LiteTab.Courses)

    fun target(lastStudy: LiteTab): LiteTab =
        if (this == Study && lastStudy in Study) lastStudy else section

    companion object {
        private val campus = listOf(Today, Schedule, Study, Campus)
        private val campusDock = listOf(Today, Schedule, DockItem.Scan, Study, Campus)
        private val classroom = listOf(Rollcall, Tasks, Courses)
        fun pages(usst: Boolean) = if (usst) campus else classroom
        fun dock(usst: Boolean) = if (usst) campusDock else classroom

        fun progress(page: Float, usst: Boolean): Float =
            if (usst) page + (page - 1f).coerceIn(0f, 1f) else page
    }
}

internal fun List<DockItem>.dragDestination(from: Int, position: Float): Int {
    val slot = position.roundToInt().coerceIn(indices)
    if (this[slot] != DockItem.Scan || from == slot) return slot
    return if (from < slot) slot + 1 else slot - 1
}

/**
 * 全应用共用的悬浮底栏。
 * - 支持直接点击、沿底栏横向跟手拖拽、以及与全屏 HorizontalPager 1:1 实时联动；
 * - 滑动过程产生果冻弹性拉伸形变，切格时触发轻触觉刻度反馈。
 */
@Composable
internal fun LiquidGlassDock(
    selected: DockItem,
    liveRollcallCount: Int,
    todoCount: Int,
    onSelect: (DockItem) -> Unit,
    modifier: Modifier = Modifier,
    externalProgress: Float? = null,
    tabs: List<DockItem>,
) {
    val p = LocalLiteColors.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val select by rememberUpdatedState(onSelect)
    val selectedIndex by rememberUpdatedState(tabs.indexOf(selected))
    val count = tabs.size
    val selectedIdx = tabs.indexOf(selected).coerceAtLeast(0)
    val shape = RoundedCornerShape(999.dp)

    val pillPos = remember { Animatable(selectedIdx.toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    var dragSpeed by remember { mutableFloatStateOf(0f) }
    var lastHapticIndex by remember { mutableIntStateOf(selectedIdx) }

    LaunchedEffect(externalProgress, dragging) {
        if (!dragging && externalProgress != null) {
            val clamped = externalProgress.coerceIn(0f, (count - 1).toFloat())
            pillPos.snapTo(clamped)
            val nearest = clamped.roundToInt().coerceIn(0, count - 1)
            if (nearest != lastHapticIndex && (tabs[nearest] != DockItem.Scan || selected == DockItem.Scan)) {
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
            .widthIn(max = 640.dp)
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = if (count > 3) 12.dp else 28.dp, vertical = 10.dp),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(LiteSize.dock)
                .shadow(
                    elevation = if (p.dark) 20.dp else 14.dp,
                    shape = shape,
                    ambientColor = if (p.dark) Color.Black.copy(alpha = 0.65f) else Color(0x38101828),
                    spotColor = if (p.dark) Color.Black.copy(alpha = 0.65f) else Color(0x20101828),
                ),
            shape = shape,
            color = Color.Transparent,
            border = BorderStroke(.5.dp, p.glassBorder),
        ) {
            Box {
                GlassBackdropPane()
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(listOf(p.glassTop, p.glassBottom)))
                        .drawBehind {
                            drawLine(p.glassHighlight, Offset(0f, 1f), Offset(size.width, 1f), 1.dp.toPx())
                        }
                        .padding(6.dp)
                        .pointerInput(tabs) {
                            var position = 0f
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    position = selectedIndex.toFloat()
                                    dragging = true
                                    dragSpeed = 0f
                                },
                                onHorizontalDrag = { change, dragAmount ->
                                    change.consume()
                                    val slotW = size.width / count.toFloat()
                                    if (slotW > 1f) {
                                        dragSpeed = dragAmount
                                        val target = (position + dragAmount / slotW).coerceIn(-0.14f, (count - 1) + 0.14f)
                                        position = target
                                        scope.launch { pillPos.snapTo(target) }
                                        val nearest = tabs.dragDestination(selectedIndex, target)
                                        if (nearest != lastHapticIndex) {
                                            lastHapticIndex = nearest
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                    }
                                },
                                onDragEnd = {
                                    val target = tabs.dragDestination(selectedIndex, position)
                                    dragging = false
                                    dragSpeed = 0f
                                    if (tabs[target] != DockItem.Scan) select(tabs[target])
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
                                            targetValue = selectedIndex.toFloat(),
                                            animationSpec = spring(dampingRatio = 0.55f, stiffness = 360f),
                                        )
                                    }
                                },
                            )
                        }
                        .pointerInput(tabs) {
                            awaitEachGesture {
                                val down = awaitFirstDown().position
                                val offset = waitForUpOrCancellation()?.position ?: return@awaitEachGesture
                                val idx = ((offset.x / size.width) * count).toInt().coerceIn(0, count - 1)
                                if (tabs[idx] == DockItem.Scan && (dragging ||
                                    (down - offset).getDistance() > viewConfiguration.touchSlop ||
                                    (down.x / size.width * count).toInt() != idx)) return@awaitEachGesture
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                select(tabs[idx])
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
                                if (count == 5 && selected != DockItem.Scan) alpha = abs(current - 2f).coerceAtMost(1f)
                            }
                            .clip(shape)
                            .background(Brush.verticalGradient(listOf(p.dockLensTop, p.dockLensBottom)))
                            .drawBehind {
                                drawLine(p.glassHighlight, Offset.Zero, Offset(size.width, 0f), 2.dp.toPx())
                            }
                            .border(.5.dp, p.dockLensBorder, shape),
                    )

                    Row(modifier = Modifier.fillMaxSize()) {
                        tabs.forEachIndexed { idx, tab ->
                            val scan = tab == DockItem.Scan
                            val proximity = if (scan && selected != tab) 0f else (1f - abs(current - idx)).coerceIn(0f, 1f)
                            val tint by animateColorAsState(
                                targetValue = if (proximity > 0.5f) p.primary else p.ink2,
                                animationSpec = tween(140),
                                label = "dock_tint_$idx",
                            )
                            val badgeCount = when (tab) {
                                DockPage.Rollcall -> liveRollcallCount
                                DockPage.Study, DockPage.Tasks -> todoCount
                                else -> 0
                            }

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .semantics(mergeDescendants = true) {
                                        role = Role.Tab
                                        this.selected = selected == tab
                                        if (badgeCount > 0) contentDescription = if (tab == DockPage.Rollcall)
                                            "签到，$badgeCount 项进行中" else "${tab.label}，$badgeCount 项作业待交"
                                        onClick { select(tab); true }
                                    }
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
                                        if (scan) Box(
                                            Modifier.size(34.dp, 26.dp).background(
                                                Brush.verticalGradient(listOf(p.accent, p.primary)), RoundedCornerShape(10.dp),
                                            ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            LiteIconView(tab.icon, p.onPrimary, size = 20.dp, strokeWidthDp = 2f)
                                        } else LiteIconView(
                                            icon = tab.icon,
                                            tint = tint,
                                            size = if (count > 3) 20.dp else 22.dp,
                                            strokeWidthDp = if (proximity > 0.5f) 2.0f else 1.7f,
                                        )
                                        if (badgeCount > 0) {
                                            val scale = remember(badgeCount) { Animatable(.8f) }
                                            LaunchedEffect(scale) { scale.animateTo(1f, spring(.46f, 420f)) }
                                            Box(
                                                Modifier.offset(x = 10.dp, y = (-5).dp)
                                                    .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
                                                    .background(p.raised, CircleShape).padding(1.5.dp),
                                            ) {
                                                if (tab == DockPage.Rollcall) SignalDot(8.dp)
                                                else Text(
                                                    if (badgeCount > 99) "99+" else badgeCount.toString(),
                                                    modifier = Modifier.widthIn(min = 16.dp).background(p.primary, CircleShape)
                                                        .padding(horizontal = 5.dp),
                                                    color = p.onPrimary, fontWeight = FontWeight.Bold,
                                                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 10.5.sp),
                                                    maxLines = 1,
                                                )
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(if (scan) 0.dp else 2.dp))
                                    Text(
                                        text = tab.label,
                                        color = if (scan) p.primary else tint,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (scan || proximity > 0.5f) FontWeight.Bold else FontWeight.Medium,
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
}
