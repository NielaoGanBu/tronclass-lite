package top.nyqking.tronclasslite.data

import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class HomeCacheTest {
    private val saved = CachedHome("林一凡", HomeSnapshot(
        semesters = listOf(Semester(2, "2026-2027 第一学期", true), Semester(1, "旧学期")),
        selectedSemesterId = 2,
        courses = listOf(Course(5, "工程光学", "工程光学 A", "22000123", "光电学院", listOf("唐老师", "李老师"), 2), Course(6, "大学物理")),
        todos = listOf(TodoItem(11, "实验报告", "homework", 5, "工程光学", "22000123", "2026-12-25T13:00:00Z", true), TodoItem(12)),
    ))

    @Test fun roundTripKeepsEveryField() {
        assertEquals(saved, HomeCache.decode(HomeCache.encode(saved)))
        val empty = CachedHome("同学", HomeSnapshot())
        assertEquals(empty, HomeCache.decode(HomeCache.encode(empty)))
    }

    @Test fun damagedOrUnknownContentIsDiscardedAsAWhole() {
        val text = HomeCache.encode(saved)
        for (bad in listOf("", "{}", "[]", text.dropLast(5), text.replace("\"v\":1", "\"v\":2"), text.replace("\"title\"", "\"other\""))) {
            assertNull(bad.take(40), HomeCache.decode(bad))
        }
    }

    @Test fun cacheIsReadableOnlyByTheSameAccountOnThisInstall() {
        val site = "https://school.example"
        val key = KeyGenerator.getInstance("AES").generateKey()
        val binding = SchoolBinding { key }
        val sealed = binding.sealText(site, 7, HomeCache.encode(saved))
        assertFalse(sealed.contains("林一凡"))
        assertEquals(saved, HomeCache.decode(binding.openText(site, 7, sealed)))
        assertThrows(Exception::class.java) { binding.openText(site, 8, sealed) }
        assertThrows(Exception::class.java) { binding.openText("https://other.example", 7, sealed) }
        val other = KeyGenerator.getInstance("AES").generateKey()
        assertThrows(Exception::class.java) { SchoolBinding { other }.openText(site, 7, sealed) }
    }
}
