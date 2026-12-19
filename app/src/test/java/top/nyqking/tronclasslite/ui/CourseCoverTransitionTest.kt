package top.nyqking.tronclasslite.ui

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CourseCoverTransitionTest {
    private val viewport = CoverViewport(
        viewportStart = -88, viewportEnd = 710,
        beforeContentPadding = 88, afterContentPadding = 110,
        barHeight = 80, dockHeight = 100,
    )

    private fun enabled(
        ids: Set<Long> = setOf(42L),
        tab: LiteTab = LiteTab.Courses,
        settled: Boolean = true,
        grid: Boolean = true,
        origin: Boolean? = grid,
    ) = canShareCourseCover(42L, ids, tab, settled, grid, origin)

    @Test
    fun requiresTheCourseKeyInTheVisibleItems() {
        assertFalse(enabled(emptySet()))
        assertFalse(enabled(setOf(41L, 43L)))
        assertTrue(enabled(setOf(41L, 42L)))
        assertTrue(enabled(grid = false))
    }

    @Test
    fun adjacentPagerPagesAndAnUnsettledSwipeCannotShare() {
        assertFalse(enabled(tab = LiteTab.Tasks))
        assertFalse(enabled(tab = LiteTab.Rollcall))
        assertFalse(enabled(settled = false))
        assertFalse(enabled(grid = false, settled = false))
    }

    @Test
    fun rejectsBothDirectionsOfALayoutSwitchAndOtherEntryPoints() {
        assertFalse(enabled(grid = true, origin = false))
        assertFalse(enabled(grid = false, origin = true))
        assertFalse(enabled(origin = null))
        assertFalse(enabled(grid = false, origin = null))
    }

    @Test
    fun negativeViewportOffsetIsNotSubtractedTwice() {
        // The unoccluded range is [0, 600) in item coordinates.
        assertTrue(viewport.contains(0, 180))
        assertTrue(viewport.contains(420, 180))
        assertTrue(viewport.contains(522, 78))
        assertFalse(viewport.contains(-1, 180))
        assertFalse(viewport.contains(523, 78))
    }

    @Test
    fun itemsOutsideTheScreenOrEntirelyBehindGlassAreRejected() {
        assertFalse(viewport.contains(-300, 180))
        assertFalse(viewport.contains(710, 180))
        assertFalse(viewport.contains(-78, 78))
        assertFalse(viewport.contains(610, 78))
    }

    @Test
    fun halfHiddenTilesAndRowsDoNotStartAnOverlay() {
        for (height in listOf(180, 78)) {
            assertFalse(viewport.contains(-height / 2, height))
            assertFalse(viewport.contains(600 - height / 2, height))
        }
    }

    @Test
    fun measuredBarsCanExceedNominalContentPadding() {
        val enlarged = CoverViewport(-88, 710, 88, 110, barHeight = 108, dockHeight = 130)
        assertFalse(enlarged.contains(0, 180))
        assertFalse(enlarged.contains(420, 180))
        assertTrue(enlarged.contains(20, 560))
    }

    @Test
    fun emptyOrUnmeasuredLayoutsCannotShare() {
        assertFalse(CoverViewport(0, 0).contains(0, 180))
        assertFalse(CoverViewport(-88, 80, 88, 110).contains(0, 1))
        assertFalse(viewport.contains(10, 0))
        assertFalse(viewport.contains(10, -1))
        assertFalse(viewport.contains(Int.MAX_VALUE, 180))
    }

    @Test
    fun detailHeroUsesItsOwnListViewportBelowTheTopBar() {
        val detail = CoverViewport(-12, 600)
        assertTrue(detail.contains(0, 176))
        assertTrue(detail.contains(-12, 176))
        assertFalse(detail.contains(-13, 176))
        assertFalse(detail.contains(-200, 176))
    }

    @Test
    fun overlayTracksBothMovingTopBarsAndTheDockInScopeCoordinates() {
        val home = Rect(-45f, 8f, 355f, 89.5f)
        val detail = Rect(60f, 4f, 460f, 96f)
        val dock = Rect(-45f, 660.5f, 355f, 782f)
        val expected = Rect(0f, 96f, 400f, 660.5f)
        assertEquals(expected, coverOverlayBounds(400, home, detail, dock))
        assertEquals(expected, coverOverlayBounds(400, detail, home, dock))
    }

    @Test
    fun overlayHasNoDrawableAreaWithoutAllThreeBarsOrWhenTheyOverlap() {
        val bar = Rect(0f, 0f, 400f, 80f)
        val dock = Rect(0f, 680f, 400f, 800f)
        assertNull(coverOverlayBounds(400, null, bar, dock))
        assertNull(coverOverlayBounds(400, bar, null, dock))
        assertNull(coverOverlayBounds(400, bar, bar, null))
        assertNull(coverOverlayBounds(400, bar, bar, bar))
    }

    @Test fun overlayHandoffKeepsTheLastFramesInsideTheSurvivingPage() {
        val bar = Rect(0f, 0f, 800f, 112f)
        val dock = Rect(0f, 1524f, 800f, 1720f)
        val hero = Rect(32f, 136f, 768f, 488f)
        val tile = Rect(32f, 1200f, 388f, 1560f)
        assertEquals(hero, coverHandoffBounds(800, 1720, hero, null, bar, null, true, false))
        assertEquals(Rect(32f, 1200f, 388f, 1524f), coverHandoffBounds(800, 1720, tile, bar, null, dock, false, true))
        assertNull(coverHandoffBounds(800, 1720, hero, null, bar, null, false, false))
        assertNull(coverHandoffBounds(800, 1720, hero, null, bar, dock, true, false))
        assertNull(coverHandoffBounds(800, 1720, bar, null, bar, null, true, false))
        assertNull(coverHandoffBounds(800, 1720, hero, null, null, null, true, true))
    }
}
