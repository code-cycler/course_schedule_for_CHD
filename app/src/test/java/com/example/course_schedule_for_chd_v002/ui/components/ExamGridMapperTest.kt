package com.example.course_schedule_for_chd_v002.ui.components

import com.example.course_schedule_for_chd_v002.domain.model.Campus
import com.example.course_schedule_for_chd_v002.domain.model.Exam
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class ExamGridMapperTest {

    private fun examOn(date: LocalDate, start: String, end: String) = Exam(
        id = "test",
        courseName = "编译原理",
        examDate = date,
        startTime = LocalTime.parse(start),
        endTime = LocalTime.parse(end)
    )

    @Test
    fun `exact slot boundaries map to exact node top and bottom`() {
        // 渭水第1节: 8:30-9:15 -> 0..70dp；第2节: 9:20-10:05 -> 70..140dp
        val exam = examOn(LocalDate.of(2027, 1, 5), "08:30", "10:05")
        val bounds = ExamGridMapper.mapExam(
            exam = exam,
            campus = Campus.WEISHUI,
            displayNodes = 11,
            cellHeightDp = 70f,
            separatorHeightDp = 4f
        )
        assertEquals(0f, bounds.topDp, 0.01f)
        assertEquals(140f, bounds.heightDp, 0.01f)
        assertFalse(bounds.clampedTop)
        assertFalse(bounds.clampedBottom)
    }

    @Test
    fun `mid-slot exam interpolates proportionally inside node`() {
        // 渭水第1节 8:30-9:15 (45分钟 -> 70dp), 8:52.5 ≈ 中点; 9:00 = 30/45 = 2/3 * 70
        val exam = examOn(LocalDate.of(2027, 1, 5), "09:00", "11:00")
        val bounds = ExamGridMapper.mapExam(
            exam = exam,
            campus = Campus.WEISHUI,
            displayNodes = 11,
            cellHeightDp = 70f,
            separatorHeightDp = 4f
        )
        assertEquals(70f * (30f / 45f), bounds.topDp, 0.1f)
        // 11:00 在第3节 10:25-11:10 (140..210dp), 35/45
        val expectedBottom = 140f + 70f * (35f / 45f)
        assertEquals(expectedBottom - bounds.topDp, bounds.heightDp, 0.1f)
    }

    @Test
    fun `out-of-range times clamp to grid edges and set flags`() {
        val early = examOn(LocalDate.of(2027, 1, 5), "07:00", "08:00")
        val earlyBounds = ExamGridMapper.mapExam(early, Campus.WEISHUI, 11, 70f, 4f)
        assertEquals(0f, earlyBounds.topDp, 0.01f)
        assertTrue(earlyBounds.clampedTop)
        assertTrue(earlyBounds.heightDp >= ExamGridMapper.MIN_CARD_HEIGHT_DP)

        val late = examOn(LocalDate.of(2027, 1, 5), "21:30", "23:00")
        val lateBounds = ExamGridMapper.mapExam(late, Campus.WEISHUI, 11, 70f, 4f)
        assertTrue(lateBounds.clampedBottom)
        assertTrue(lateBounds.heightDp >= ExamGridMapper.MIN_CARD_HEIGHT_DP)
    }

    @Test
    fun `filterExamsForWeek keeps only Monday through Sunday`() {
        val monday = LocalDate.of(2027, 1, 4)
        val prevSun = examOn(monday.minusDays(1), "09:00", "11:00").copy(id = "prev")
        val monExam = examOn(monday, "09:00", "11:00").copy(id = "mon")
        val sunExam = examOn(monday.plusDays(6), "14:00", "16:00").copy(id = "sun")
        val nextMon = examOn(monday.plusDays(7), "09:00", "11:00").copy(id = "next")

        val filtered = ExamGridMapper.filterExamsForWeek(
            listOf(prevSun, monExam, sunExam, nextMon),
            monday
        )
        assertEquals(listOf("mon", "sun"), filtered.map { it.id })
    }

    @Test
    fun `requiredDisplayNodesForExams expands past folded afternoon`() {
        val eveningExam = examOn(LocalDate.of(2027, 1, 5), "19:00", "21:00")
        assertEquals(11, ExamGridMapper.requiredDisplayNodesForExams(listOf(eveningExam), Campus.WEISHUI))
        val morningExam = examOn(LocalDate.of(2027, 1, 5), "08:30", "10:05")
        assertEquals(2, ExamGridMapper.requiredDisplayNodesForExams(listOf(morningExam), Campus.WEISHUI))
    }

    @Test
    fun `maxWeekIncludingExams extends max week to reach exam week`() {
        val examWeek20 = examOn(LocalDate.of(2027, 1, 12), "14:30", "16:30")
        assertEquals(20, ExamGridMapper.maxWeekIncludingExams(18, listOf(examWeek20), "2026-08-31"))
        // Out of semester cap stays at course max week
        val farExam = examOn(LocalDate.of(2027, 6, 1), "09:00", "11:00")
        assertEquals(18, ExamGridMapper.maxWeekIncludingExams(18, listOf(farExam), "2026-08-31"))
    }
}
