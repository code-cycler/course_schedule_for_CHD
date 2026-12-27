package com.example.course_schedule_for_chd_v002.service.alarm

import com.example.course_schedule_for_chd_v002.domain.model.Campus
import com.example.course_schedule_for_chd_v002.domain.model.Course
import com.example.course_schedule_for_chd_v002.domain.model.CourseType
import com.example.course_schedule_for_chd_v002.domain.model.DayOfWeek
import com.example.course_schedule_for_chd_v002.domain.model.ReminderSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Calendar

/**
 * [v205] 手机自带时钟闹钟规划器与新设置字段单测。
 */
class SystemClockAlarmPlannerTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val semesterStart = "2026-09-07" // 周一

    private fun course(
        id: Long,
        name: String,
        day: DayOfWeek,
        startNode: Int,
        endNode: Int,
        bitmap: String
    ): Course = Course(
        id = id,
        name = name,
        teacher = "教师",
        location = "WH1201",
        dayOfWeek = day,
        startWeek = 1,
        endWeek = 16,
        startNode = startNode,
        endNode = endNode,
        courseType = CourseType.REQUIRED,
        credit = 2.0,
        semester = "2026-2027-1",
        remark = "weeksBitmap:$bitmap"
    )

    private fun bitmapOf(vararg weeks: Int): String {
        val chars = CharArray(53) { '0' }
        weeks.forEach { if (it in chars.indices) chars[it] = '1' }
        return String(chars)
    }

    @Test
    fun `next week builds one earliest morning alarm per day in next 7 days`() {
        val courses = listOf(
            course(1, "下午体育", DayOfWeek.MONDAY, 5, 6, bitmapOf(1, 2)),
            course(2, "高数", DayOfWeek.MONDAY, 1, 2, bitmapOf(1)),
            course(3, "英语", DayOfWeek.MONDAY, 3, 4, bitmapOf(1)),
            course(4, "模式识别", DayOfWeek.TUESDAY, 3, 4, bitmapOf(1)),
            course(5, "下周二实验", DayOfWeek.TUESDAY, 1, 2, bitmapOf(2))
        )
        // 周日 20:00 -> 未来 7 天 = 周一..周日（第 1 周）
        val settings = ReminderSettings(
            morningAlarmEnabled = true,
            morningAlarmMode = ReminderSettings.MODE_SYSTEM_CLOCK,
            morningAlarmClockScope = ReminderSettings.SCOPE_NEXT_WEEK,
            morningAlarmAdvanceMinutes = 30
        )
        val items = SystemClockAlarmPlanner.buildItems(
            courses = courses,
            semesterStartDate = semesterStart,
            campus = Campus.WEISHUI,
            settings = settings,
            now = ZonedDateTime.of(2026, 9, 6, 20, 0, 0, 0, zone)
        )

        assertEquals(2, items.size)
        assertEquals(java.time.DayOfWeek.MONDAY, items[0].dayOfWeek)
        assertEquals(listOf(Calendar.MONDAY), items[0].calendarDays)
        assertEquals(LocalTime.of(8, 0), items[0].alarmTime)
        assertEquals(java.time.DayOfWeek.TUESDAY, items[1].dayOfWeek)
        assertEquals(listOf(Calendar.TUESDAY), items[1].calendarDays)
        assertEquals(LocalTime.of(9, 55), items[1].alarmTime)
    }

    @Test
    fun `full semester deduplicates by weekday and earliest node and compresses week ranges`() {
        val courses = listOf(
            course(1, "高数A", DayOfWeek.MONDAY, 1, 2, bitmapOf(1, 2, 3, 4)),
            course(2, "高数B", DayOfWeek.MONDAY, 1, 2, bitmapOf(5, 6)),
            course(3, "英语", DayOfWeek.MONDAY, 3, 4, bitmapOf(1, 2, 3, 4, 7, 8)),
            course(4, "体育", DayOfWeek.WEDNESDAY, 5, 6, bitmapOf(1, 2, 3, 4))
        )
        val settings = ReminderSettings(
            morningAlarmEnabled = true,
            morningAlarmMode = ReminderSettings.MODE_SYSTEM_CLOCK,
            morningAlarmClockScope = ReminderSettings.SCOPE_FULL_SEMESTER,
            morningAlarmAdvanceMinutes = 30
        )
        val items = SystemClockAlarmPlanner.buildItems(
            courses = courses,
            semesterStartDate = semesterStart,
            campus = Campus.WEISHUI,
            settings = settings,
            now = ZonedDateTime.of(2026, 9, 6, 20, 0, 0, 0, zone)
        )

        // 周一 1–6 周最早是第 1 节，7–8 周最早是第 3 节；周三下午忽略
        assertEquals(2, items.size)
        assertEquals("1–6周", items[0].weeksText)
        assertEquals(LocalTime.of(8, 0), items[0].alarmTime)
        assertEquals("7–8周", items[1].weeksText)
        assertEquals(LocalTime.of(9, 55), items[1].alarmTime)
    }

    @Test
    fun `same alarm time across multiple weekdays merges into one clock alarm`() {
        val courses = listOf(
            course(1, "模式识别", DayOfWeek.TUESDAY, 3, 4, bitmapOf(1)),
            course(2, "数电和模电", DayOfWeek.THURSDAY, 3, 4, bitmapOf(1)),
            course(3, "周一早八", DayOfWeek.MONDAY, 1, 2, bitmapOf(1))
        )
        val settings = ReminderSettings(
            morningAlarmEnabled = true,
            morningAlarmMode = ReminderSettings.MODE_SYSTEM_CLOCK,
            morningAlarmClockScope = ReminderSettings.SCOPE_NEXT_WEEK,
            morningAlarmAdvanceMinutes = 30
        )
        val items = SystemClockAlarmPlanner.buildItems(
            courses = courses,
            semesterStartDate = semesterStart,
            campus = Campus.WEISHUI,
            settings = settings,
            now = ZonedDateTime.of(2026, 9, 6, 20, 0, 0, 0, zone)
        )

        assertEquals(2, items.size)
        assertEquals(LocalTime.of(8, 0), items[0].alarmTime)
        assertEquals(listOf(Calendar.MONDAY), items[0].calendarDays)
        assertEquals(LocalTime.of(9, 55), items[1].alarmTime)
        assertEquals(listOf(Calendar.TUESDAY, Calendar.THURSDAY), items[1].calendarDays)
        assertEquals("周二、周四", items[1].dayLabel)
    }

    @Test
    fun `shortCourseName never cuts inside parentheses`() {
        assertEquals(
            "模式识别与机器学习",
            SystemClockAlarmPlanner.shortCourseName("模式识别与机器学习 (一) (双语)(24ZY1820.01)", 12)
        )
        assertEquals(
            "数电和模电",
            SystemClockAlarmPlanner.shortCourseName("数电和模电（二）(双语)(24ZY1833.01)", 7)
        )
        assertEquals(
            "高等数学",
            SystemClockAlarmPlanner.shortCourseName("高等数学", 12)
        )
    }

    @Test
    fun `tomorrow once returns empty when next alarm is more than 24 hours away and one-time item within 24 hours`() {
        val courses = listOf(
            course(1, "模式识别与机器学习 (一)", DayOfWeek.TUESDAY, 3, 4, bitmapOf(1))
        )
        val settings = ReminderSettings(
            morningAlarmEnabled = true,
            morningAlarmMode = ReminderSettings.MODE_SYSTEM_CLOCK,
            morningAlarmClockScope = ReminderSettings.SCOPE_TOMORROW_ONCE,
            morningAlarmAdvanceMinutes = 30
        )
        // 周一 03:07 -> 周二 09:55 还有 30 小时 48 分，超出 24 小时不误加
        val tooEarly = SystemClockAlarmPlanner.buildItems(
            courses = courses,
            semesterStartDate = semesterStart,
            campus = Campus.WEISHUI,
            settings = settings,
            now = ZonedDateTime.of(2026, 9, 7, 3, 7, 0, 0, zone)
        )
        assertTrue(tooEarly.isEmpty())

        // 周一 20:00 -> 周二 09:55 在 24 小时内，生成不传 EXTRA_DAYS 的一次性闹钟
        val inWindow = SystemClockAlarmPlanner.buildItems(
            courses = courses,
            semesterStartDate = semesterStart,
            campus = Campus.WEISHUI,
            settings = settings,
            now = ZonedDateTime.of(2026, 9, 7, 20, 0, 0, 0, zone)
        )
        assertEquals(1, inWindow.size)
        assertTrue(inWindow.single().isOneTime)
        assertTrue(inWindow.single().calendarDays.isEmpty())
        assertEquals(LocalTime.of(9, 55), inWindow.single().alarmTime)
        assertEquals("明天9/8（只响一次）", inWindow.single().weeksText)
        assertEquals("早课 模式识别与机器学习 (一) (10:25)", inWindow.single().label)
    }

    @Test
    fun `reminder settings round trips SCOPE_TOMORROW_ONCE`() {
        val changed = ReminderSettings(
            morningAlarmEnabled = true,
            morningAlarmMode = ReminderSettings.MODE_SYSTEM_CLOCK,
            morningAlarmClockScope = ReminderSettings.SCOPE_TOMORROW_ONCE
        )
        val parsed = ReminderSettings.fromJson(changed.toJson())
        assertEquals(ReminderSettings.SCOPE_TOMORROW_ONCE, parsed.morningAlarmClockScope)
    }

    @Test
    fun `signature and prompt detection respond to changes and ignore disabled or app mode`() {
        val item = SystemClockAlarmItem(
            daysOfWeek = listOf(java.time.DayOfWeek.TUESDAY),
            alarmTime = LocalTime.of(9, 55),
            classStartTime = LocalTime.of(10, 25),
            courseName = "模式识别",
            weeksText = "下7天",
            label = "早课 模式识别 (10:25)"
        )
        val sig1 = SystemClockAlarmPlanner.computeSignature("NEXT_WEEK", "2026-2027-1", 30, listOf(item))
        val sig2 = SystemClockAlarmPlanner.computeSignature("NEXT_WEEK", "2026-2027-1", 20, listOf(item))
        assertNotEquals(sig1, sig2)
        assertTrue(SystemClockAlarmPlanner.needsPrompt(true, ReminderSettings.MODE_SYSTEM_CLOCK, sig1, null))
        assertFalse(SystemClockAlarmPlanner.needsPrompt(true, ReminderSettings.MODE_SYSTEM_CLOCK, sig1, sig1))
        assertFalse(SystemClockAlarmPlanner.needsPrompt(false, ReminderSettings.MODE_SYSTEM_CLOCK, sig1, null))
        assertFalse(SystemClockAlarmPlanner.needsPrompt(true, ReminderSettings.MODE_APP_ALARM, sig1, null))
    }

    @Test
    fun `reminder settings defaults to system clock and next week and round trips strings`() {
        val legacy = ReminderSettings.fromJson("""{"morningAlarmEnabled":true}""")
        assertEquals(ReminderSettings.MODE_SYSTEM_CLOCK, legacy.morningAlarmMode)
        assertEquals(ReminderSettings.SCOPE_NEXT_WEEK, legacy.morningAlarmClockScope)

        val changed = legacy.copy(
            morningAlarmMode = ReminderSettings.MODE_APP_ALARM,
            morningAlarmClockScope = ReminderSettings.SCOPE_FULL_SEMESTER
        )
        val parsed = ReminderSettings.fromJson(changed.toJson())
        assertEquals(ReminderSettings.MODE_APP_ALARM, parsed.morningAlarmMode)
        assertEquals(ReminderSettings.SCOPE_FULL_SEMESTER, parsed.morningAlarmClockScope)
    }
}
