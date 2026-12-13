package top.nyqking.tronclasslite.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import top.nyqking.tronclasslite.data.Course

class CourseCoverTitleTest {
    @Test fun removesOnlyIdentifiableTrailingCodes() {
        listOf(
            "(2026-2027-1)-AB001-02", " （2026－2027－1）-101B-03",
            " 01345678", "-AB123456-02", "（123456）", "[课程编号: CS01]", "【编号：03】",
            "_CS101", "（CS101）", "　cs101", "（教学班号：03）",
        ).forEach { suffix ->
            assertEquals(suffix, "大学英语 2", Course(fullName = "大学英语 2$suffix", code = "CS101").coverTitle())
        }
    }

    @Test fun keepsMeaningfulNumbersAndAmbiguousSuffixes() {
        assertEquals("英语 A1", Course(fullName = "英语 A1", code = "A1").coverTitle())
        listOf(
            "大学英语 2", "高等数学 II", "数学（Ⅱ）", "C++", "C++ 20", "艺术史-2026", "历史（2026）",
            "2025-2026", "课程设计 101", "编程-01", "第 3 章", "实验 123456 中级", "ISO 9001",
        ).forEach { title ->
            assertEquals(title, title, Course(fullName = title, code = "2026").coverTitle())
        }
    }

    @Test fun keepsLongOriginalAndIdentityForNavigation() {
        val title = "智能材料与跨学科工程设计".repeat(30)
        val raw = "$title（编号：AB001）"
        val course = Course(id = 42L, fullName = raw, name = "旧显示名")
        assertEquals(title, course.coverTitle())
        assertEquals(raw, course.fullName)
        assertEquals(42L, course.id)
        assertEquals("旧显示名", course.name)
    }

    @Test fun normalizesOnlyCoverWhitespaceAndNeverReturnsAnEmptyLabel() {
        assertEquals("大学物理 实验", Course(name = " 大学物理\n\t 实验 ").coverTitle())
        assertEquals("（123456）", Course(fullName = "（123456）").coverTitle())
        assertEquals("未命名课程", Course().coverTitle())
    }
}
