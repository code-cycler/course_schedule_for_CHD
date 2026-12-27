package com.example.course_schedule_for_chd_v002.service.exam

import com.example.course_schedule_for_chd_v002.domain.model.Exam
import com.example.course_schedule_for_chd_v002.domain.model.ExamReminderSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class ExamReminderSchedulerTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    @Test
    fun `settings round trip preserves lead minutes and switches`() {
        val original = ExamReminderSettings(
            localNotifyEnabled = true,
            leadMinutes = setOf(1440, 360, 30),
            calendarSyncEnabled = false,
            clockAlarmAdvanceMinutes = 90
        )
        val restored = ExamReminderSettings.fromJson(original.toJson())
        assertEquals(original, restored)
    }

    @Test
    fun `buildReminderPlans skips past reminders and sorts ascending`() {
        val now = ZonedDateTime.of(2027, 1, 5, 8, 0, 0, 0, zone)
        val examSoon = Exam(
            id = "soon",
            courseName = "离散数学",
            examDate = LocalDate.of(2027, 1, 5),
            startTime = LocalTime.of(14, 0),
            endTime = LocalTime.of(16, 0)
        )
        val examLater = Exam(
            id = "later",
            courseName = "计算机网络",
            examDate = LocalDate.of(2027, 1, 8),
            startTime = LocalTime.of(9, 0),
            endTime = LocalTime.of(11, 0)
        )
        val plans = ExamReminderScheduler.buildReminderPlans(
            exams = listOf(examSoon, examLater),
            settings = ExamReminderSettings(),
            now = now,
            zoneId = zone
        )
        // examSoon 只有提前 2 小时 (12:00) 在未来；examLater 提前 1 天和提前 2 小时都在未来
        assertEquals(3, plans.size)
        assertEquals("soon", plans[0].exam.id)
        assertEquals(120, plans[0].leadMinutes)
        assertEquals("later", plans[1].exam.id)
        assertEquals(1440, plans[1].leadMinutes)
        assertEquals("later", plans[2].exam.id)
        assertEquals(120, plans[2].leadMinutes)
    }

    @Test
    fun `disabled notification produces no plans`() {
        val now = ZonedDateTime.of(2027, 1, 5, 8, 0, 0, 0, zone)
        val exam = Exam(
            id = "1",
            courseName = "软件工程",
            examDate = LocalDate.of(2027, 1, 8),
            startTime = LocalTime.of(9, 0),
            endTime = LocalTime.of(11, 0)
        )
        val plans = ExamReminderScheduler.buildReminderPlans(
            exams = listOf(exam),
            settings = ExamReminderSettings(localNotifyEnabled = false),
            now = now,
            zoneId = zone
        )
        assertTrue(plans.isEmpty())
    }
}
