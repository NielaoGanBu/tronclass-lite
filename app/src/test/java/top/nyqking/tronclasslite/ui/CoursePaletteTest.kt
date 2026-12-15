package top.nyqking.tronclasslite.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import top.nyqking.tronclasslite.data.ToneCount

class CoursePaletteTest {
    @Test
    fun bothModesHaveAllSlotsAndReadableCoverText() {
        assertEquals(ToneCount, CourseToneSpecs.size)
        assertEquals(ToneCount, CourseToneSpecs.distinctBy { it.label }.size)
        for (spec in CourseToneSpecs) {
            for (tone in listOf(spec.light, spec.dark)) {
                for (ink in listOf(tone.ink, tone.inkSoft)) {
                    for (wash in listOf(tone.wash0, tone.wash1)) {
                        assertTrue(spec.label, (contrast(ink, wash) * 100).roundToInt() >= 567)
                    }
                }
                assertTrue(spec.label, contrast(Color.White, tone.glyph) >= 4.5f)
            }
        }
    }

    private fun contrast(a: Color, b: Color): Float {
        val x = a.luminance()
        val y = b.luminance()
        return (maxOf(x, y) + .05f) / (minOf(x, y) + .05f)
    }
}
