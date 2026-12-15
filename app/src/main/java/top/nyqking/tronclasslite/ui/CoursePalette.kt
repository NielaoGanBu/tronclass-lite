package top.nyqking.tronclasslite.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import top.nyqking.tronclasslite.data.CourseTones

@Immutable
internal data class CourseTone(
    val wash0: Color, val wash1: Color,
    val ink: Color, val inkSoft: Color,
    val mark: Color, val glyph: Color, val pattern: Color,
)

internal class ToneSpec(val key: String, val label: String, val light: CourseTone, val dark: CourseTone)

/** OKLCH 等明度 12 色；顺序即色位编号，持久化依赖此顺序，只能在末尾追加。 */
internal val CourseToneSpecs: List<ToneSpec> = listOf(
    ToneSpec("wheat", "麦穗",
        light = CourseTone(Color(0xFFFDF7EC), Color(0xFFF6E6C4), Color(0xFF453201), Color(0xFF695526), Color(0xFF896802), Color(0xFF896802), Color(0xFFA87F04)),
        dark = CourseTone(Color(0xFF433411), Color(0xFF2C2108), Color(0xFFF8EFDE), Color(0xFFD7C59F), Color(0xFFD9B255), Color(0xFF7D5E04), Color(0xFFD9B255))),
    ToneSpec("clay", "陶土",
        light = CourseTone(Color(0xFFFEF6F0), Color(0xFFFBE2D0), Color(0xFF4B2E16), Color(0xFF6F513A), Color(0xFF955E32), Color(0xFF955E32), Color(0xFFB57542)),
        dark = CourseTone(Color(0xFF473121), Color(0xFF2E1F13), Color(0xFFFAEDE4), Color(0xFFDDC1AE), Color(0xFFE3A97D), Color(0xFF88562E), Color(0xFFE3A97D))),
    ToneSpec("sage", "鼠尾草",
        light = CourseTone(Color(0xFFF1FBF3), Color(0xFFD4F0DA), Color(0xFF183F25), Color(0xFF3E6248), Color(0xFF357F4E), Color(0xFF357F4E), Color(0xFF469A61)),
        dark = CourseTone(Color(0xFF233E2B), Color(0xFF15281A), Color(0xFFE6F5E9), Color(0xFFB2D1B9), Color(0xFF84CA97), Color(0xFF317347), Color(0xFF84CA97))),
    ToneSpec("lagoon", "湖青",
        light = CourseTone(Color(0xFFECFBFB), Color(0xFFC3F2F2), Color(0xFF023E3F), Color(0xFF196465), Color(0xFF017D7E), Color(0xFF017D7E), Color(0xFF0B999B)),
        dark = CourseTone(Color(0xFF043F40), Color(0xFF022929), Color(0xFFDEF6F6), Color(0xFF9ED3D3), Color(0xFF3BCFD0), Color(0xFF017273), Color(0xFF3BCFD0))),
    ToneSpec("sky", "天青",
        light = CourseTone(Color(0xFFF0F9FF), Color(0xFFCCEDFF), Color(0xFF013B52), Color(0xFF295F78), Color(0xFF0177A1), Color(0xFF0177A1), Color(0xFF0392C4)),
        dark = CourseTone(Color(0xFF133B4E), Color(0xFF0A2634), Color(0xFFE0F4FE), Color(0xFFA4CEE5), Color(0xFF5CC5F7), Color(0xFF046C93), Color(0xFF5CC5F7))),
    ToneSpec("cobalt", "钴蓝",
        light = CourseTone(Color(0xFFF4F8FF), Color(0xFFDBE8FF), Color(0xFF1F345C), Color(0xFF42587F), Color(0xFF446BB5), Color(0xFF446BB5), Color(0xFF5684DA)),
        dark = CourseTone(Color(0xFF273653), Color(0xFF182337), Color(0xFFE9F1FF), Color(0xFFB4C8EC), Color(0xFF91B7FE), Color(0xFF3E61A4), Color(0xFF91B7FE))),
    ToneSpec("iris", "鸢尾",
        light = CourseTone(Color(0xFFF7F7FF), Color(0xFFE4E5FE), Color(0xFF312F5A), Color(0xFF53537E), Color(0xFF6661B2), Color(0xFF6661B2), Color(0xFF7D78D7)),
        dark = CourseTone(Color(0xFF333352), Color(0xFF202036), Color(0xFFEEEFFE), Color(0xFFC2C3EB), Color(0xFFAEADFE), Color(0xFF5C58A2), Color(0xFFAEADFE))),
    ToneSpec("violet", "堇紫",
        light = CourseTone(Color(0xFFFAF6FE), Color(0xFFEEE1FE), Color(0xFF3F2A54), Color(0xFF624E77), Color(0xFF7F58A6), Color(0xFF7F58A6), Color(0xFF9B6DC8)),
        dark = CourseTone(Color(0xFF3E2F4D), Color(0xFF281D33), Color(0xFFF4ECFE), Color(0xFFD0BFE4), Color(0xFFCAA3F4), Color(0xFF745097), Color(0xFFCAA3F4))),
    ToneSpec("orchid", "兰紫",
        light = CourseTone(Color(0xFFFEF4FD), Color(0xFFFBDCF7), Color(0xFF4A2647), Color(0xFF6E496B), Color(0xFF954F8F), Color(0xFF954F8F), Color(0xFFB464AE)),
        dark = CourseTone(Color(0xFF472C44), Color(0xFF2E1B2C), Color(0xFFFAEAF8), Color(0xFFDDBBD9), Color(0xFFE39BDC), Color(0xFF874882), Color(0xFFE39BDC))),
    ToneSpec("berry", "莓粉",
        light = CourseTone(Color(0xFFFEF5F8), Color(0xFFFFDDE8), Color(0xFF522337), Color(0xFF774759), Color(0xFFA44A70), Color(0xFFA44A70), Color(0xFFC65E89)),
        dark = CourseTone(Color(0xFF4D2A38), Color(0xFF331A23), Color(0xFFFEEAF0), Color(0xFFE6B9C8), Color(0xFFF496BA), Color(0xFF954465), Color(0xFFF496BA))),
    ToneSpec("graphite", "石墨",
        light = CourseTone(Color(0xFFF6F8FB), Color(0xFFE1E8F0), Color(0xFF2E3640), Color(0xFF515963), Color(0xFF606F82), Color(0xFF606F82), Color(0xFF77889E)),
        dark = CourseTone(Color(0xFF31373F), Color(0xFF1F2329), Color(0xFFEDF0F5), Color(0xFFC1C8D1), Color(0xFFA9B9CD), Color(0xFF576476), Color(0xFFA9B9CD))),
    ToneSpec("taupe", "岩灰",
        light = CourseTone(Color(0xFFFBF7F5), Color(0xFFF0E5DF), Color(0xFF3F322B), Color(0xFF62554E), Color(0xFF80675A), Color(0xFF80675A), Color(0xFF9C7F70)),
        dark = CourseTone(Color(0xFF3E342F), Color(0xFF28211D), Color(0xFFF5EFEC), Color(0xFFD1C4BE), Color(0xFFCBB1A3), Color(0xFF745E52), Color(0xFFCBB1A3))),
)

internal val LocalCourseTones = compositionLocalOf { CourseTones() }

@Composable
@ReadOnlyComposable
internal fun ToneSpec.currentTone(): CourseTone = if (LocalLiteColors.current.dark) dark else light

@Composable
@ReadOnlyComposable
internal fun courseToneOf(id: Long): CourseTone =
    CourseToneSpecs[LocalCourseTones.current.slot(id)].currentTone()
