package top.nyqking.tronclasslite.ui

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

// LazyGrid 的 offset 以内容起点为零，viewportStartOffset 通常为负数。
// 只共享完整可见的行（含列表小封面的内边距），边缘卡片沿用普通页面转场。
internal class CoverViewport(
    viewportStart: Int,
    viewportEnd: Int,
    beforeContentPadding: Int = 0,
    afterContentPadding: Int = 0,
    barHeight: Int = 0,
    dockHeight: Int = 0,
) {
    private val start = viewportStart + maxOf(beforeContentPadding, barHeight)
    private val end = viewportEnd - maxOf(afterContentPadding, dockHeight)

    fun contains(top: Int, height: Int): Boolean =
        height > 0 && top >= start && top.toLong() + height <= end
}

internal fun canShareCourseCover(
    courseId: Long,
    visibleIds: Set<Long>,
    tab: LiteTab,
    pagerOnCourses: Boolean,
    selectedGrid: Boolean,
    coverGrid: Boolean?,
): Boolean = tab == LiteTab.Courses && pagerOnCourses && selectedGrid == coverGrid && courseId in visibleIds

// 两页同时存在时，三条栏必须都已放置；不能将未测量或重叠的区域回退为无限制绘制。
internal fun coverOverlayBounds(width: Int, home: Rect?, detail: Rect?, dock: Rect?): Rect? {
    if (home == null || detail == null || dock == null) return null
    val top = maxOf(home.bottom, detail.bottom)
    return if (top < dock.top) Rect(0f, top, width.toFloat(), dock.top) else null
}

/**
 * AnimatedContent 可能先卸载离场页，共享层则在之后的绘制帧才撤掉。
 * 交接期间只裁切仍在屏幕上的页面。此时共享内容已落在目标位置，额外限制在头图自身范围内。
 */
internal fun coverHandoffBounds(
    width: Int,
    height: Int,
    bounds: Rect,
    home: Rect?,
    detail: Rect?,
    dock: Rect?,
    homeDisposed: Boolean,
    detailDisposed: Boolean,
): Rect? {
    if (!homeDisposed && !detailDisposed) return coverOverlayBounds(width, home, detail, dock)
    val viewport = when {
        homeDisposed && !detailDisposed && detail != null && home == null && dock == null ->
            Rect(0f, detail.bottom, width.toFloat(), height.toFloat())
        detailDisposed && !homeDisposed && detail == null && home != null && dock != null ->
            Rect(0f, home.bottom, width.toFloat(), dock.top)
        else -> return null
    }
    return bounds.intersect(viewport).takeUnless { it.isEmpty }
}

internal class CoverBar {
    var disposed = false
    var coordinates: LayoutCoordinates? = null
    var height by mutableIntStateOf(0)
}

@Composable
internal fun Modifier.trackCoverBar(bar: CoverBar?): Modifier {
    if (bar == null) return this
    // 保留最后一次高度供返回前判断；区分“尚未放置”和“已经离场”。
    DisposableEffect(bar) {
        bar.disposed = false
        onDispose {
            bar.disposed = true
            bar.coordinates = null
        }
    }
    return onPlaced {
        bar.coordinates = it
        bar.height = it.size.height
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
internal class CourseCoverClip : SharedTransitionScope.OverlayClip {
    var root: LayoutCoordinates? = null
    val homeBar = CoverBar()
    val detailBar = CoverBar()
    val dock = CoverBar()

    // 两页各自缩放、平移。每帧在共享层的坐标系内裁切，保留玻璃栏原有的透明度和背景采样。
    private val path = Path()
    override fun getClipPath(
        sharedContentState: SharedTransitionScope.SharedContentState,
        bounds: Rect,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Path {
        path.reset()
        val scope = root?.takeIf { it.isAttached } ?: return path
        fun boundsOf(bar: CoverBar): Rect? =
            bar.coordinates?.takeIf { it.isAttached }?.let { scope.localBoundingBoxOf(it, clipBounds = false) }

        coverHandoffBounds(
            scope.size.width, scope.size.height, bounds,
            boundsOf(homeBar), boundsOf(detailBar), boundsOf(dock),
            homeDisposed = homeBar.disposed && dock.disposed,
            detailDisposed = detailBar.disposed,
        )?.let { path.addRect(it) }
        return path
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
internal class CourseCoverTransition(
    val scope: SharedTransitionScope,
    val visibility: AnimatedVisibilityScope,
    val clip: CourseCoverClip,
    val visibleIds: State<Set<Long>>,
    val tab: LiteTab,
    val pagerOnCourses: Boolean,
    val selectedGrid: Boolean,
    val originGrid: Boolean?,
) {
    fun canShare(courseId: Long, tiles: Boolean?) = canShareCourseCover(
        courseId, visibleIds.value, tab, pagerOnCourses, selectedGrid, tiles ?: originGrid,
    )
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun rememberVisibleCourses(grid: LazyGridState, clip: CourseCoverClip): State<Set<Long>> =
    remember(grid, clip) {
        derivedStateOf {
            val layout = grid.layoutInfo
            val viewport = CoverViewport(
                layout.viewportStartOffset, layout.viewportEndOffset,
                layout.beforeContentPadding, layout.afterContentPadding,
                clip.homeBar.height, clip.dock.height,
            )
            layout.visibleItemsInfo.mapNotNullTo(mutableSetOf()) { item ->
                (item.key as? Long)?.takeIf { viewport.contains(item.offset.y, item.size.height) }
            }
        }
    }

@OptIn(ExperimentalSharedTransitionApi::class)
internal val LocalCoverTransition = compositionLocalOf<CourseCoverTransition?> { null }

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun Modifier.courseBounds(courseId: Long, tiles: Boolean? = null): Modifier {
    val transition = LocalCoverTransition.current ?: return this
    if (!transition.canShare(courseId, tiles)) return this
    return with(transition.scope) {
        this@courseBounds.sharedBounds(
            sharedContentState = rememberSharedContentState("cover:$courseId"),
            animatedVisibilityScope = transition.visibility,
            // 缩略图的单字、方块标题和头图排版不同，缩放的前半程就交给目标绘制。
            enter = fadeIn(tween(100)),
            exit = fadeOut(tween(100, delayMillis = 30)),
            boundsTransform = { _, _ -> spring(.9f, 480f) },
            clipInOverlayDuringTransition = transition.clip,
        )
    }
}
