package top.nyqking.kb

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class V2FeaturesTest {
    private fun basePayload(): JSONObject {
        val data = JSONObject()
            .put("calendar", JSONObject().put("start", "2026-09-07").put("end", "2027-01-15"))
            .put(
                "courses",
                JSONArray().put(
                    JSONObject()
                        .put("name", "高等数学A(1)")
                        .put("room", "三教410")
                        .put("teacher", "王老师")
                        .put("day", 1)
                        .put("startSection", 1)
                        .put("endSection", 2)
                        .put("weeks", JSONArray(listOf(1, 2, 3, 4))),
                ),
            )
        return JSONObject().put("data", data).put("must", JSONObject())
    }

    @Test
    fun customCoursesAndSingleSessionOverrideAffectSlotsAndWeekView() {
        val payload = basePayload()
            .put(
                "custom",
                JSONArray().put(
                    JSONObject()
                        .put("customId", "c1")
                        .put("name", "考研强化")
                        .put("room", "一教202")
                        .put("teacher", "张老师")
                        .put("day", 3)
                        .put("startSection", 6)
                        .put("endSection", 7)
                        .put("weeks", JSONArray(listOf(2))),
                ),
            )
            .put(
                "overrides",
                JSONObject().put(
                    "高等数学A(1)|2|1|1",
                    JSONObject()
                        .put("cancelled", false)
                        .put("room", "四教301")
                        .put("day", 4)
                        .put("startSection", 3)
                        .put("endSection", 4),
                ).put(
                    "高等数学A(1)|3|1|1",
                    JSONObject().put("cancelled", true),
                ),
            )
            .put(
                "notes",
                JSONObject().put(
                    "高等数学A(1)",
                    JSONObject().put("grading", "平时30%+期末70%").put("groupCode", "QQ 123456"),
                ),
            )

        val schedule = Schedule.parse(payload)
        assertEquals(2, schedule.courses.size)
        assertTrue(schedule.courses.last().isCustom)

        // 第 2 周周一原本的高数被调到了周四 3-4 节 四教301
        val w2Mon = LocalDate.of(2026, 9, 14)
        val w2Thu = LocalDate.of(2026, 9, 17)
        val w2Wed = LocalDate.of(2026, 9, 16)
        assertTrue(schedule.slotsOn(w2Mon).isEmpty())
        val thuSlots = schedule.slotsOn(w2Thu)
        assertEquals(1, thuSlots.size)
        assertEquals("四教301", thuSlots[0].course.room)
        assertTrue(thuSlots[0].overridden)
        assertEquals(1, thuSlots[0].originalCourse.day)

        // 自定义课在第 2 周周三正常出现
        val wedSlots = schedule.slotsOn(w2Wed)
        assertEquals(1, wedSlots.size)
        assertEquals("考研强化", wedSlots[0].course.name)

        // 第 3 周周一高数临时停课：slotsOn 为空，weekView 保留并标 cancelled=true
        val w3Mon = LocalDate.of(2026, 9, 21)
        assertTrue(schedule.slotsOn(w3Mon).isEmpty())
        val w3View = schedule.weekView(3)
        assertEquals(1, w3View.items.size)
        assertTrue(w3View.items[0].cancelled)

        // 课程轻档案 & 进度推算
        val note = schedule.noteFor("高等数学A(1)")
        assertEquals("平时30%+期末70%", note?.grading)
        val prog = schedule.courseProgress(schedule.courses[0], LocalDate.of(2026, 9, 23))
        assertEquals(3, prog.completedWeeks)
        assertEquals(4, prog.totalWeeks)
        assertEquals(1, prog.remainingWeeks)
    }

    @Test
    fun gradesMathCalculatesAndSimulatesUsstGpa() {
        // 上理 4.5 满绩，分档与教务实测 jd 一致
        assertEquals(4.5, GradesMath.usstGpa(96.0), 0.001)
        assertEquals(4.5, GradesMath.usstGpa(95.0), 0.001)
        assertEquals(4.0, GradesMath.usstGpa(92.0), 0.001)
        assertEquals(3.5, GradesMath.usstGpa(86.0), 0.001)
        assertEquals(3.0, GradesMath.usstGpa(82.0), 0.001)
        assertEquals(2.5, GradesMath.usstGpa(76.0), 0.001)
        assertEquals(2.0, GradesMath.usstGpa(73.0), 0.001)
        assertEquals(1.5, GradesMath.usstGpa(65.0), 0.001)
        assertEquals(1.0, GradesMath.usstGpa(60.0), 0.001)
        assertEquals(0.0, GradesMath.usstGpa(59.0), 0.001)

        val real = listOf(
            GradeItem("1", "高数", "2026-1", "2026-2027 第1学期", 4.0, "85", 85.0, 3.5, "必修", "正常", true),
            GradeItem("2", "英语", "2026-1", "2026-2027 第1学期", 2.0, "80", 80.0, 3.0, "必修", "正常", true),
        )
        val base = GradesMath.summarize(real)
        assertEquals(6.0, base.totalCredits, 0.01)
        assertEquals(3.333, base.weightedGpa, 0.001)

        // 试算一门 4 学分考 96 分：(4×3.5 + 2×3.0 + 4×4.5) / 10 = 3.8
        val sim = GradesMath.summarize(real, listOf(WhatIfItem("s1", "大物", 4.0, 96.0)))
        assertEquals(10.0, sim.totalCredits, 0.01)
        assertEquals(3.8, sim.weightedGpa, 0.001)
    }

    @Test
    fun backupInspectCountsAllSections() {
        val raw = JSONObject()
            .put("app", "usst-kb")
            .put("version", 2)
            .put("exportedAt", "2026-11-30T00:00:00Z")
            .put("schedule", basePayload().put("custom", JSONArray().put(JSONObject())))
            .put("agenda", JSONArray().put(JSONObject()).put(JSONObject()))
            .put("friends", JSONArray().put(JSONObject()))
            .put("grades", JSONObject().put("items", JSONArray().put(JSONObject())))
        val summary = Backup.inspect(raw.toString())
        assertTrue(summary.hasSchedule)
        assertEquals(1, summary.courseCount)
        assertEquals(1, summary.customCount)
        assertEquals(2, summary.agendaCount)
        assertEquals(1, summary.friendCount)
        assertEquals(1, summary.gradeCount)
        assertFalse(summary.exportedAt.isBlank())
    }
}
