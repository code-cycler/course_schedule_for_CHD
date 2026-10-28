package com.example.course_schedule_for_chd_v002.data.local.preferences

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * [v138] C2 周次自推进纯函数单测（ISO 周，周一为界）。
 */
class AdvanceWeekTest {

    private val zone: ZoneId = ZoneId.systemDefault()

    private fun mon(hour: Int = 8): ZonedDateTime {
        // 2026-10-26 是周一（anchor 周）
        return ZonedDateTime.of(2026, 10, 26, hour, 0, 0, 0, zone)
    }

    private fun plusDays(base: ZonedDateTime, days: Long) = base.plusDays(days)

    private fun millis(z: ZonedDateTime) = z.toInstant().toEpochMilli()

    @Test
    fun `same week no advance`() {
        // 周一 08:00 存，同周日 23:00 读：同 ISO 周，不推进
        val saved = millis(mon(8))
        val now = millis(plusDays(mon(8), 6).withHour(23))
        assertEquals(8, UserPreferences.advanceWeek(8, saved, now))
    }

    @Test
    fun `next monday advances one week`() {
        // 周日存第 8 周 → 次周一早晨读：第 9 周（周一早课窗口不漏）
        val saved = millis(plusDays(mon(8), 6).withHour(23)) // 周日 23:00
        val now = millis(plusDays(mon(8), 7).withHour(7))    // 次周一 07:00
        assertEquals(9, UserPreferences.advanceWeek(8, saved, now))
    }

    @Test
    fun `three weeks later advances three`() {
        val saved = millis(mon(8))
        val now = millis(plusDays(mon(8), 21).withHour(12))
        assertEquals(11, UserPreferences.advanceWeek(8, saved, now))
    }

    @Test
    fun `sunday to sunday still same stored week`() {
        // 周日存 → 次周日读：恰好 7 天 = 1 周差，推进 1（周日已属新 ISO 周边界之后？——
        // previousOrSame(MONDAY) 对齐后差整 7 天 → 推进；教学周口径上周日属于上一周，
        // 但边界保守推进不产生漏窗风险（多开窗一天比漏窗一天安全）
        val saved = millis(plusDays(mon(8), 6))  // 周日
        val now = millis(plusDays(mon(8), 13))   // 次周日
        assertEquals(9, UserPreferences.advanceWeek(8, saved, now))
    }

    @Test
    fun `future savedAt no regress`() {
        val saved = millis(plusDays(mon(8), 5))
        val now = millis(mon(8))
        assertEquals(8, UserPreferences.advanceWeek(8, saved, now))
    }

    @Test
    fun `midweek days do not advance`() {
        // 周一存 → 同周三读：不推进
        val saved = millis(mon(8))
        val now = millis(plusDays(mon(8), 2))
        assertEquals(8, UserPreferences.advanceWeek(8, saved, now))
    }
}
