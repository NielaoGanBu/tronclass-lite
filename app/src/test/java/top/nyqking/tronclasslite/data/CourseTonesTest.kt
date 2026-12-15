package top.nyqking.tronclasslite.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CourseTonesTest {
    private val disk = mutableMapOf<String, String>()

    private fun preferences(user: Long = 1, site: String = "https://school.example") =
        CourseTonePreferences(site, user, disk::get) { key, value -> disk[key] = value }

    @Test
    fun hashAndMotifsMatchPreview() {
        assertEquals(listOf(6, 2, 8), listOf(58213L, 120002L, 1L).map(::preferredTone))
        assertEquals(listOf(3, 0, 2), listOf(58213L, 120002L, 1L).map(::courseMotif))
    }

    @Test
    fun twelveFormerlyGreenCoursesAndSingleResidueUseEverySlot() {
        val extreme = listOf(120002L, 120004L, 120005L, 120007L, 120009L, 120011L,
            120012L, 120014L, 120016L, 120018L, 120021L, 120023L)
        for (ids in listOf(extreme, List(12) { 7L * it + 1 })) {
            val tones = assignCourseTones(ids, emptyMap())
            assertEquals((0..11).toSet(), tones.values.toSet())
            assertEquals(tones, assignCourseTones(ids, emptyMap()))
        }
    }

    @Test
    fun sequentialCoursesAreBalancedAndAvoidNearbyDuplicates() {
        val ids = (1L..24L).toList()
        val tones = assignCourseTones(ids, emptyMap())
        assertEquals(List(12) { 2 }, tones.values.groupingBy { it }.eachCount().values.toList())
        ids.map(tones::getValue).windowed(4).forEach { assertEquals(4, it.distinct().size) }
    }

    @Test
    fun probesPastSimilarHuesAndNeutralPairOnBothSidesOfAnInsertion() {
        // 58213 首选鸢尾，前方钴蓝相差 22°。后方已有石墨，跳过岩灰与天青后选莓粉。
        val tones = assignCourseTones(listOf(1L, 58213L, 2L), mapOf(1L to 5, 2L to 10))
        assertEquals(9, tones.getValue(58213L))
    }

    @Test
    fun stickyAssignmentsSurviveInsertsAndOnlyCurrentTermCounts() {
        val ids = (1L..10L).toList()
        val initial = assignCourseTones(ids, emptyMap())
        val updated = assignCourseTones(listOf(11L) + ids.reversed() + 12L, initial)
        assertEquals(initial, updated.filterKeys { it in ids })
        assertEquals(12, updated.values.distinct().size)
        val next = assignCourseTones(listOf(58213L), mapOf(32L to 6))
        assertEquals(6, next.getValue(58213L))
    }

    @Test
    fun customChoiceWinsUntilResetAndNeverChangesTheDefaults() {
        val prefs = preferences()
        val initial = prefs.assign(prefs.load(), listOf(1L, 2L))
        val chosen = initial.slot(2L)
        val custom = prefs.select(initial, 1L, chosen)
        assertEquals(chosen, custom.slot(1L))
        assertEquals(initial.defaults, custom.defaults)
        assertEquals(custom, preferences().load())
        val refreshed = prefs.assign(custom, listOf(2L, 1L, 3L))
        assertEquals(chosen, refreshed.slot(1L))
        val reset = prefs.select(refreshed, 1L, null)
        assertFalse(1L in reset.overrides)
        assertEquals(initial.slot(1L), reset.slot(1L))
        assertEquals(reset, preferences().load())
    }

    @Test
    fun malformedOrOutOfRangeValuesFallBackSafely() {
        val bad = CourseTones(mapOf(1L to 4, 2L to -1), mapOf(1L to 12, 2L to Int.MAX_VALUE))
        assertEquals(4, bad.slot(1L))
        assertEquals(preferredTone(2L), bad.slot(2L))
        val assigned = assignCourseTones(listOf(2L, 3L), bad.defaults)
        assertTrue(assigned.values.all { it in 0 until ToneCount })
        val prefs = preferences()
        val initial = prefs.assign(prefs.load(), listOf(1L, 2L))
        assertEquals(initial, prefs.select(initial, 1L, -1))
        assertEquals(initial, prefs.select(initial, 1L, ToneCount))
        prefs.select(initial, 1L, 4)
        disk[disk.keys.single { it.startsWith("overrides.") }] = "1:12;2:-1;3:7;4;5:1:2;:;broken"
        assertEquals(mapOf(3L to 7), preferences().load().overrides)
        assertEquals(initial.slot(1L), preferences().load().slot(1L))
    }

    @Test
    fun switchingAccountsOrSchoolsAndReturningRestoresOnlyOwnChoices() {
        val first = preferences(user = 7)
        val a = first.select(first.assign(first.load(), listOf(42L)), 42L, 3)
        val second = preferences(user = 8)
        assertEquals(CourseTones(), second.load())
        val b = second.select(second.load(), 42L, 5)
        val otherSite = preferences(user = 7, site = "https://other.example")
        assertEquals(CourseTones(), otherSite.load())
        otherSite.select(otherSite.load(), 42L, 9)
        assertEquals(a, preferences(user = 7).load())
        assertEquals(b, preferences(user = 8).load())
        assertEquals(9, otherSite.load().slot(42L))
    }

    @Test
    fun automaticCacheIsBoundedWithoutEvictingCustomChoices() {
        val prefs = preferences()
        val first = prefs.assign(prefs.load(), (1L..240L).toList())
        val custom = prefs.select(first, 1L, 11)
        val revisited = prefs.assign(custom, listOf(2L))
        prefs.assign(revisited, listOf(241L, 242L))
        val restored = preferences().load()
        assertEquals(240, restored.defaults.size)
        assertTrue(2L in restored.defaults)
        assertFalse(1L in restored.defaults)
        assertEquals(11, restored.slot(1L))
    }
}
