package top.nyqking.tronclasslite.ui

import top.nyqking.tronclasslite.data.Course

private val spaces = Regex("""[\s　]+""")
private val termAndSection = Regex("""[（(][0-9]{4}[-－][0-9]{4}[-－][0-9][）)] *[-－_] *[A-Za-z0-9_-]+$""")
private const val Serial = """[A-Za-z]{0,8}[0-9]{6,}(?:[-_][A-Za-z0-9]+)*"""
private const val Labelled = """(?:课程编号|课程号|课号|教学班号|编号) *[:：]? *[A-Za-z0-9][A-Za-z0-9._-]{0,63}"""
private val codeShape = Regex("""[A-Za-z0-9][A-Za-z0-9._-]{1,63}""")

/** 仅供方块封面排字。不能用清理后的名称查找课程或代替原始课程名。 */
internal fun Course.coverTitle(): String {
    val raw = fullName.ifBlank { name }.trim().replace(spaces, " ").ifBlank { return "未命名课程" }
    val title = raw.replace(termAndSection, "").trimEnd().ifBlank { return raw }
    // 短数字、年份、分册和罗马数字也是合法课名；用独立课程代码匹配时仍保护这些后缀。
    val known = code.trim().takeIf {
        codeShape.matches(it) && it.count(Char::isDigit) >= 3 && (it.length >= 5 || it.any(Char::isLetter))
    }
    val token = "(?:$Labelled|$Serial" + (known?.let { "|" + Regex.escape(it) } ?: "") + ")"
    val suffix = Regex(
        """(?:[-_—－ ] *$token|\( *$token *\)|（ *$token *）|\[ *$token *]|【 *$token *】)$""",
        RegexOption.IGNORE_CASE,
    )
    return title.replace(suffix, "").trimEnd().ifBlank { title }
}

// 仅对排版文本插入零宽连接符；查找、无障碍名称、路由均保留原始课名。
private val shortCoverGroup = Regex("""[A-Za-z]?[（(][^()（）]{1,4}[）)]""")

internal fun String.keepCoverGroups(): String = replace(shortCoverGroup) {
    it.value.toList().joinToString("\u2060")
}
