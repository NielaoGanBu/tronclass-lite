package top.nyqking.tronclasslite.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import top.nyqking.kb.Schedule
import top.nyqking.tronclasslite.data.Course

class CampusEntryTest {
    private val slot = Schedule.Course("物理", "一教 302", "王老师、陈老师", 1, 1, 2, setOf(1, 2))
    private val course = Course(1, "物理", "物理（双语）", "PHY-201", instructors = listOf("王老师"))

    @Test fun uniqueNameAndCompatibleTeacherOrCodeLinkToTheClassroom() {
        assertEquals(course, findClassroomCourse(slot, listOf(course)))
        assertEquals(course, findClassroomCourse(slot.copy(code = "PHY-201"), listOf(course)))
    }

    @Test fun mismatchedTeacherCodeDuplicateSectionAndCustomClassesStayLocal() {
        assertNull(findClassroomCourse(slot, listOf(course, course.copy(id = 2))))
        assertNull(findClassroomCourse(slot.copy(teacher = "林老师"), listOf(course)))
        assertNull(findClassroomCourse(slot.copy(code = "PHY-102"), listOf(course)))
        assertNull(findClassroomCourse(slot.copy(customId = "local"), listOf(course)))
        assertNull(findClassroomCourse(slot.copy(name = "物理学"), listOf(course)))
    }
}
