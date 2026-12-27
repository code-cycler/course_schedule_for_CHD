package com.example.course_schedule_for_chd_v002.service.alarm

import com.example.course_schedule_for_chd_v002.domain.model.Campus
import com.example.course_schedule_for_chd_v002.domain.model.Course
import com.example.course_schedule_for_chd_v002.domain.model.ReminderSettings
import com.example.course_schedule_for_chd_v002.service.calendar.CalendarSyncService
import com.example.course_schedule_for_chd_v002.util.TimeUtils
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * [v204] 单次早课起床闹钟计划（纯数据模型，供调度器、响铃服务与界面预览共用）。
 */
data class MorningAlarmPlan(
    val courseName: String,
    val location: String,
    val classDate: LocalDate,
    val classStartTime: LocalTime,
    val alarmDateTime: ZonedDateTime,
    val round: Int,
    val totalRounds: Int,
    val ringSeconds: Int,
    val isTest: Boolean = false
)

/**
 * [v204] 早课起床闹钟计算器（纯函数，无 Android 依赖，可直接在 JVM 单测验证）。
 *
 * 口径：
 * - 「早上的课」= 上午第 1–4 节（[MORNING_MAX_START_NODE] = 4）。
 * - 每天只取最早那一节设 1 个起床闹钟。
 * - 周次判断严格复用 [Course.getActiveWeeks]（周次位图为真值来源）。
 * - 重复响铃 = 每隔 [ReminderSettings.MORNING_ALARM_SNOOZE_MINUTES] 分钟再响一次，共 [totalRounds] 轮。
 */
object MorningAlarmCalculator {

    const val MORNING_MIN_START_NODE = 1
    const val MORNING_MAX_START_NODE = 4
    private const val DEFAULT_LOOK_AHEAD_DAYS = 30L
    private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    private val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日")

    /**
     * 计算从 [now] 之后最近的一次早课起床闹钟。
     * @param courses 应传入合并视图口径的课程列表（已过滤「这不是我的课」）
     */
    fun findNextMorningAlarm(
        courses: List<Course>,
        semesterStartDate: String,
        campus: Campus,
        settings: ReminderSettings,
        now: ZonedDateTime,
        lookAheadDays: Long = DEFAULT_LOOK_AHEAD_DAYS,
        classTimes: Map<Int, Pair<String, String>> = CalendarSyncService.getClassTimes(campus),
        weekStartResolver: (String, Int) -> LocalDate? = TimeUtils::calculateWeekStartDate
    ): MorningAlarmPlan? {
        if (!settings.morningAlarmEnabled || courses.isEmpty() || semesterStartDate.isBlank()) {
            return null
        }

        val morningCourses = courses.filter { it.startNode in MORNING_MIN_START_NODE..MORNING_MAX_START_NODE }
        if (morningCourses.isEmpty()) return null

        val advanceMinutes = settings.morningAlarmAdvanceMinutes.coerceIn(5, 120).toLong()
        val repeatCount = settings.morningAlarmRepeatCount.coerceIn(1, 5)
        val ringSeconds = settings.morningAlarmRingSeconds.coerceIn(15, 180)
        val today = now.toLocalDate()
        val maxDate = today.plusDays(lookAheadDays)

        // 先按日期归集未来窗口内的上午课，每天只选最早一节
        val earliestByDate = mutableMapOf<LocalDate, Course>()
        for (course in morningCourses) {
            val activeWeeks = course.getActiveWeeks().ifEmpty {
                (course.startWeek..course.endWeek).toList()
            }
            for (week in activeWeeks) {
                val weekStart = weekStartResolver(semesterStartDate, week) ?: continue
                val classDate = weekStart.plusDays((course.dayOfWeek.value - 1).toLong())
                if (classDate.isBefore(today) || classDate.isAfter(maxDate)) continue

                val existing = earliestByDate[classDate]
                if (existing == null ||
                    course.startNode < existing.startNode ||
                    (course.startNode == existing.startNode && course.name < existing.name)
                ) {
                    earliestByDate[classDate] = course
                }
            }
        }

        val sortedDates = earliestByDate.keys.sorted()
        for (date in sortedDates) {
            val earliest = earliestByDate.getValue(date)
            val startStr = classTimes[earliest.startNode]?.first ?: continue
            val classStartTime = runCatching { LocalTime.parse(startStr, TIME_FMT) }.getOrNull() ?: continue
            val alarmTime = ZonedDateTime.of(date, classStartTime, now.zone).minusMinutes(advanceMinutes)
            if (alarmTime.isAfter(now)) {
                return MorningAlarmPlan(
                    courseName = earliest.name,
                    location = earliest.location,
                    classDate = date,
                    classStartTime = classStartTime,
                    alarmDateTime = alarmTime,
                    round = 1,
                    totalRounds = repeatCount,
                    ringSeconds = ringSeconds
                )
            }
        }
        return null
    }

    /**
     * 计算下一轮再响时间（若还有剩余轮数）。
     */
    fun nextSnoozePlan(current: MorningAlarmPlan, now: ZonedDateTime): MorningAlarmPlan? {
        if (current.isTest || current.round >= current.totalRounds) return null
        return current.copy(
            round = current.round + 1,
            alarmDateTime = now.plusMinutes(ReminderSettings.MORNING_ALARM_SNOOZE_MINUTES.toLong())
        )
    }

    /**
     * 生成面向用户的白话预览文本。
     */
    fun formatPreview(plan: MorningAlarmPlan, now: ZonedDateTime): String {
        val dayDiff = ChronoUnit.DAYS.between(now.toLocalDate(), plan.alarmDateTime.toLocalDate())
        val dayLabel = when (dayDiff) {
            0L -> "今天"
            1L -> "明天"
            2L -> "后天"
            else -> plan.alarmDateTime.toLocalDate().format(DATE_FMT)
        }
        val alarmStr = plan.alarmDateTime.toLocalTime().format(TIME_FMT)
        val classStr = plan.classStartTime.format(TIME_FMT)
        return "$dayLabel $alarmStr · ${plan.courseName}（$classStr 上课）· 响 ${plan.totalRounds} 轮，每次 ${plan.ringSeconds} 秒"
    }
}
