package top.nyqking.tronclasslite.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

const val TabularNums = "tnum"

@Immutable
data class LitePalette(
    val dark: Boolean,
    val canvas: Color,
    val card: Color,
    val cardAlt: Color,
    val primary: Color,
    val primarySoft: Color,
    val onPrimary: Color,
    val accent: Color,
    val accentSoft: Color,
    val spot: Color,
    val spotEnd: Color,
    val spotInk: Color,
    val spotMute: Color,
    val ink: Color,
    val ink2: Color,
    val ink3: Color,
    val line: Color,
    val lineStrong: Color,
    val ok: Color,
    val okSoft: Color,
    val amber: Color,
    val amberSoft: Color,
    val signal: Color,
    val signalSoft: Color,
    val glassTop: Color,
    val glassBottom: Color,
    val glassBorder: Color,
    val glassHighlight: Color,
    val dockLensTop: Color,
    val dockLensBottom: Color,
    val dockLensBorder: Color,
)

private val LightPalette = LitePalette(
    dark = false,
    canvas = Color(0xFFF3EFE7),
    card = Color(0xFFFDFBF7),
    cardAlt = Color(0xFFEEE9DF),
    primary = Color(0xFF233452),
    primarySoft = Color(0x16233452),
    onPrimary = Color(0xFFFAF8F4),
    accent = Color(0xFF2B5796),
    accentSoft = Color(0x1B2B5796),
    spot = Color(0xFF22324F),
    spotEnd = Color(0xFF17233A),
    spotInk = Color(0xFFF6F7FB),
    spotMute = Color(0xB8DDE4F2),
    ink = Color(0xFF1A2130),
    ink2 = Color(0xFF4B5364),
    ink3 = Color(0xFF6B7280),
    line = Color(0xFFE4DDD0),
    lineStrong = Color(0xFFD3C9B7),
    ok = Color(0xFF276E47),
    okSoft = Color(0x1D276E47),
    amber = Color(0xFF966400),
    amberSoft = Color(0x21C48912),
    signal = Color(0xFFC44327),
    signalSoft = Color(0x1EC44327),
    glassTop = Color(0xE8FDFBF7),
    glassBottom = Color(0xCCF3EFE7),
    glassBorder = Color(0xD8FFFFFF),
    glassHighlight = Color(0xF5FFFFFF),
    dockLensTop = Color(0x22233452),
    dockLensBottom = Color(0x11233452),
    dockLensBorder = Color(0x2A233452),
)

private val DarkPalette = LitePalette(
    dark = true,
    canvas = Color(0xFF11141B),
    card = Color(0xFF181D26),
    cardAlt = Color(0xFF212734),
    primary = Color(0xFF8AB0EA),
    primarySoft = Color(0x248AB0EA),
    onPrimary = Color(0xFF0E182B),
    accent = Color(0xFF8AB0EA),
    accentSoft = Color(0x248AB0EA),
    spot = Color(0xFF1C2F54),
    spotEnd = Color(0xFF13203B),
    spotInk = Color(0xFFF0F3FA),
    spotMute = Color(0xB8C5D2E8),
    ink = Color(0xFFECEEF3),
    ink2 = Color(0xFFB3B9C7),
    ink3 = Color(0xFF8890A0),
    line = Color(0xFF28303E),
    lineStrong = Color(0xFF364052),
    ok = Color(0xFF66C28F),
    okSoft = Color(0x2466C28F),
    amber = Color(0xFFE3B34C),
    amberSoft = Color(0x24E3B34C),
    signal = Color(0xFFF08769),
    signalSoft = Color(0x26F08769),
    glassTop = Color(0xD41F2634),
    glassBottom = Color(0xBC141822),
    glassBorder = Color(0x2AFFFFFF),
    glassHighlight = Color(0x3DFFFFFF),
    dockLensTop = Color(0x368AB0EA),
    dockLensBottom = Color(0x1C8AB0EA),
    dockLensBorder = Color(0x368AB0EA),
)

val LocalLiteColors = staticCompositionLocalOf { LightPalette }

private val LiteTypography = Typography(
    headlineSmall = TextStyle(fontSize = 23.sp, fontWeight = FontWeight.Bold, lineHeight = 30.sp),
    titleLarge = TextStyle(fontSize = 18.5.sp, fontWeight = FontWeight.SemiBold, lineHeight = 25.sp),
    titleMedium = TextStyle(fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold, lineHeight = 21.5.sp),
    titleSmall = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, lineHeight = 20.sp),
    bodyMedium = TextStyle(fontSize = 14.5.sp, fontWeight = FontWeight.Normal, lineHeight = 22.sp),
    bodySmall = TextStyle(
        fontSize = 12.5.sp,
        fontWeight = FontWeight.Normal,
        lineHeight = 18.sp,
        fontFeatureSettings = TabularNums,
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        lineHeight = 16.sp,
        fontFeatureSettings = TabularNums,
    ),
    labelSmall = TextStyle(
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        lineHeight = 14.sp,
        fontFeatureSettings = TabularNums,
    ),
)

// 克制书脊/矿石色系：避开红与橙红，避免与朱红「紧急/逾期/缺勤」状态混淆
private val CourseColors = listOf(
    Color(0xFF2B5796),
    Color(0xFF2E7D6B),
    Color(0xFF5B56A8),
    Color(0xFF1F7A8C),
    Color(0xFF4F6D7A),
    Color(0xFF7A5C99),
    Color(0xFF2D6A4F),
)

fun courseColorOf(courseId: Long): Color {
    val idx = ((courseId % CourseColors.size) + CourseColors.size).toInt() % CourseColors.size
    return CourseColors[idx]
}

@Composable
fun TronClassLiteTheme(
    themeMode: String,
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    val palette = if (dark) DarkPalette else LightPalette
    val scheme = if (dark) {
        darkColorScheme(
            primary = palette.primary,
            background = palette.canvas,
            surface = palette.card,
            surfaceVariant = palette.cardAlt,
            onPrimary = palette.onPrimary,
            onBackground = palette.ink,
            onSurface = palette.ink,
            onSurfaceVariant = palette.ink2,
            outline = palette.line,
        )
    } else {
        lightColorScheme(
            primary = palette.primary,
            background = palette.canvas,
            surface = palette.card,
            surfaceVariant = palette.cardAlt,
            onPrimary = palette.onPrimary,
            onBackground = palette.ink,
            onSurface = palette.ink,
            onSurfaceVariant = palette.ink2,
            outline = palette.line,
        )
    }

    CompositionLocalProvider(LocalLiteColors provides palette) {
        MaterialTheme(
            colorScheme = scheme,
            typography = LiteTypography,
            content = content,
        )
    }
}
