package com.example.course_schedule_for_chd_v002.data.local.exam

import com.example.course_schedule_for_chd_v002.domain.model.Exam
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.time.LocalDate
import java.time.LocalTime

class ExamStoreTest {

    @Test
    fun `encode and decode preserve all fields and special characters`() {
        val exam = Exam(
            id = "e-1",
            courseName = "数据结构 \"A\" \\ 班",
            examDate = LocalDate.of(2027, 1, 5),
            startTime = LocalTime.of(9, 0),
            endTime = LocalTime.of(11, 0),
            location = "WM2101",
            seatNumber = "23",
            examType = "期末",
            semester = "2026-2027-1",
            note = "带学生证\n2B铅笔",
            source = Exam.SOURCE_MANUAL
        )
        val json = ExamStore.encodeExams(listOf(exam))
        val decoded = ExamStore.decodeExams(json)
        assertEquals(1, decoded.size)
        assertEquals(exam, decoded.first())
    }

    @Test
    fun `upsert sorts chronologically and delete removes target`() = runTest {
        val dir = Files.createTempDirectory("exam_store_test").toFile()
        try {
            val store = ExamStore(dir.resolve("exams_v1.json"))
            val later = Exam(
                id = "2",
                courseName = "操作系统",
                examDate = LocalDate.of(2027, 1, 8),
                startTime = LocalTime.of(14, 30),
                endTime = LocalTime.of(16, 30)
            )
            val earlier = Exam(
                id = "1",
                courseName = "高等数学",
                examDate = LocalDate.of(2027, 1, 5),
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(11, 0)
            )
            store.upsert(later)
            store.upsert(earlier)

            val all = store.getAll()
            assertEquals(listOf("1", "2"), all.map { it.id })

            // Reload from a fresh ExamStore instance to confirm persistence
            val reloaded = ExamStore(dir.resolve("exams_v1.json")).getAll()
            assertEquals(listOf("1", "2"), reloaded.map { it.id })

            store.deleteById("1")
            assertEquals(listOf("2"), store.getAll().map { it.id })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `corrupted json returns empty list gracefully`() {
        assertTrue(ExamStore.decodeExams("{not-an-array").isEmpty())
        assertTrue(ExamStore.decodeExams("").isEmpty())
    }
}
