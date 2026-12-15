package top.nyqking.tronclasslite.ui

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.spring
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

// 未放置、已卸载或上下栏重叠时保持空裁切，不能退回无限制的 Overlay。
internal fun coverOverlayBounds(width: Int, home: Rect?, detail: Rect?, dock: Rect?): Rect? {
    if (home == null || detail == null || dock == null) return null
    val top = maxOf(home.bottom, detail.bottom)
    return if (top < dock.top) Rect(0f, top, width.toFloat(), dock.top) else null
}

internal class CoverBar {
    var coordinates: LayoutCoordinates? = null
    var height by mutableIntStateOf(0)
}

@Composable
internal fun Modifier.trackCoverBar(bar: CoverBar?): Modifier {
    if (bar == null) return this
    // 首页离开组合后只保留上次测量的高度，供详情页返回前判断目标是否可见。
    DisposableEffect(bar) { onDispose { bar.coordinates = null } }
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

        coverOverlayBounds(scope.size.width, boundsOf(homeBar), boundsOf(detailBar), boundsOf(dock))
            ?.let { path.addRect(it) }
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
            boundsTransform = { _, _ -> spring(.82f, 420f) },
            clipInOverlayDuringTransition = transition.clip,
        )
    }
}
