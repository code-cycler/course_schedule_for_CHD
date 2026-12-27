package com.example.course_schedule_for_chd_v002.service.alarm

import com.example.course_schedule_for_chd_v002.domain.model.Campus
import com.example.course_schedule_for_chd_v002.domain.model.Course
import com.example.course_schedule_for_chd_v002.domain.model.CourseType
import com.example.course_schedule_for_chd_v002.domain.model.DayOfWeek
import com.example.course_schedule_for_chd_v002.domain.model.ReminderSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * [v204] 早课起床闹钟计算器与设置序列化单测。
 */
class MorningAlarmCalculatorTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val semesterStart = "2026-09-07" // 周一

    private fun course(
        id: Long,
        name: String,
        day: DayOfWeek,
        startNode: Int,
        endNode: Int,
        bitmap: String = "01111100000000000000000000000000000000000000000000000"
    ): Course = Course(
        id = id,
        name = name,
        teacher = "教师",
        location = "WH1201",
        dayOfWeek = day,
        startNode = startNode,
        endNode = endNode,
        startWeek = 1,
        endWeek = 5,
        courseType = CourseType.REQUIRED,
        credit = 2.0,
        semester = "2026-2027-1",
        remark = "weeksBitmap:$bitmap"
    )

    @Test
    fun `disabled setting returns null`() {
        val settings = ReminderSettings(morningAlarmEnabled = false)
        val result = MorningAlarmCalculator.findNextMorningAlarm(
            courses = listOf(course(1, "高等数学", DayOfWeek.MONDAY, 1, 2)),
            semesterStartDate = semesterStart,
            campus = Campus.WEISHUI,
            settings = settings,
            now = ZonedDateTime.of(2026, 9, 6, 22, 0, 0, 0, zone)
        )
        assertNull(result)
    }

    @Test
    fun `picks only earliest morning class per day and ignores afternoon classes`() {
        val settings = ReminderSettings(
            morningAlarmEnabled = true,
            morningAlarmAdvanceMinutes = 30,
            morningAlarmRepeatCount = 3,
            morningAlarmRingSeconds = 60
        )
        val courses = listOf(
            course(1, "下午体育", DayOfWeek.MONDAY, 5, 6),
            course(2, "大学英语", DayOfWeek.MONDAY, 3, 4),
            course(3, "高等数学", DayOfWeek.MONDAY, 1, 2)
        )
        val plan = MorningAlarmCalculator.findNextMorningAlarm(
            courses = courses,
            semesterStartDate = semesterStart,
            campus = Campus.WEISHUI,
            settings = settings,
            now = ZonedDateTime.of(2026, 9, 6, 22, 0, 0, 0, zone)
        )
        assertNotNull(plan)
        assertEquals("高等数学", plan!!.courseName)
        assertEquals(LocalDate.of(2026, 9, 7), plan.classDate)
        assertEquals(LocalTime.of(8, 30), plan.classStartTime)
        assertEquals(LocalTime.of(8, 0), plan.alarmDateTime.toLocalTime())
        assertEquals(3, plan.totalRounds)
        assertEquals(60, plan.ringSeconds)
    }

    @Test
    fun `benbu campus uses 08_00 start time for node 1`() {
        val settings = ReminderSettings(morningAlarmEnabled = true, morningAlarmAdvanceMinutes = 30)
        val plan = MorningAlarmCalculator.findNextMorningAlarm(
            courses = listOf(course(1, "线性代数", DayOfWeek.MONDAY, 1, 2)),
            semesterStartDate = semesterStart,
            campus = Campus.BENBU,
            settings = settings,
            now = ZonedDateTime.of(2026, 9, 6, 21, 0, 0, 0, zone)
        )
        assertNotNull(plan)
        assertEquals(LocalTime.of(8, 0), plan!!.classStartTime)
        assertEquals(LocalTime.of(7, 30), plan.alarmDateTime.toLocalTime())
    }

    @Test
    fun `skips already passed alarm today and picks next day morning class`() {
        val settings = ReminderSettings(morningAlarmEnabled = true, morningAlarmAdvanceMinutes = 30)
        val courses = listOf(
            course(1, "周一早八", DayOfWeek.MONDAY, 1, 2),
            course(2, "周二三四节", DayOfWeek.TUESDAY, 3, 4)
        )
        val plan = MorningAlarmCalculator.findNextMorningAlarm(
            courses = courses,
            semesterStartDate = semesterStart,
            campus = Campus.WEISHUI,
            settings = settings,
            now = ZonedDateTime.of(2026, 9, 7, 8, 5, 0, 0, zone)
        )
        assertNotNull(plan)
        assertEquals("周二三四节", plan!!.courseName)
        assertEquals(LocalDate.of(2026, 9, 8), plan.classDate)
        assertEquals(LocalTime.of(9, 55), plan.alarmDateTime.toLocalTime())
    }

    @Test
    fun `respects weeks bitmap holes`() {
        // 仅第 2 周有课（bitmap[2] = '1'，下标即周次）
        val onlyWeek2 = "001" + "0".repeat(50)
        val settings = ReminderSettings(morningAlarmEnabled = true, morningAlarmAdvanceMinutes = 30)
        val plan = MorningAlarmCalculator.findNextMorningAlarm(
            courses = listOf(course(1, "实验课", DayOfWeek.MONDAY, 1, 2, bitmap = onlyWeek2)),
            semesterStartDate = semesterStart,
            campus = Campus.WEISHUI,
            settings = settings,
            now = ZonedDateTime.of(2026, 9, 6, 20, 0, 0, 0, zone)
        )
        assertNotNull(plan)
        assertEquals(LocalDate.of(2026, 9, 14), plan!!.classDate)
    }

    @Test
    fun `nextSnoozePlan advances round by 5 minutes and stops at totalRounds`() {
        val now = ZonedDateTime.of(2026, 9, 7, 8, 0, 0, 0, zone)
        val round1 = MorningAlarmPlan(
            courseName = "高数",
            location = "WH1201",
            classDate = LocalDate.of(2026, 9, 7),
            classStartTime = LocalTime.of(8, 30),
            alarmDateTime = now,
            round = 1,
            totalRounds = 2,
            ringSeconds = 60
        )
        val round2 = MorningAlarmCalculator.nextSnoozePlan(round1, now)
        assertNotNull(round2)
        assertEquals(2, round2!!.round)
        assertEquals(now.plusMinutes(5), round2.alarmDateTime)
        assertNull(MorningAlarmCalculator.nextSnoozePlan(round2, now.plusMinutes(5)))
    }

    @Test
    fun `old reminder settings json keeps defaults and round trips new alarm fields`() {
        val legacyJson = """{"calendarSyncEnabled":true,"calendarId":null,"calendarBeforeClassReminderEnabled":true,"beforeClassReminderMinutes":15,"calendarEarlyMorningReminderEnabled":true,"earlyMorningReminderHour":23,"earlyMorningReminderMinute":0}"""
        val parsedLegacy = ReminderSettings.fromJson(legacyJson)
        assertTrue(parsedLegacy.calendarSyncEnabled)
        assertEquals(false, parsedLegacy.morningAlarmEnabled)
        assertEquals(30, parsedLegacy.morningAlarmAdvanceMinutes)
        assertEquals(3, parsedLegacy.morningAlarmRepeatCount)
        assertEquals(60, parsedLegacy.morningAlarmRingSeconds)

        val updated = parsedLegacy.copy(
            morningAlarmEnabled = true,
            morningAlarmAdvanceMinutes = 45,
            morningAlarmRepeatCount = 4,
            morningAlarmRingSeconds = 90
        )
        val roundTripped = ReminderSettings.fromJson(updated.toJson())
        assertEquals(updated, roundTripped)
    }
}
