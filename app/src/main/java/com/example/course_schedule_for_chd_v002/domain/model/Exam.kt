package com.example.course_schedule_for_chd_v002.domain.model

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * [v210] 考试信息领域模型（存储在应用私有 JSON 文件中，不动 Room schema）。
 */
data class Exam(
    val id: String = UUID.randomUUID().toString(),
    val courseName: String,
    val examDate: LocalDate,
    val startTime: LocalTime,
    val endTime: LocalTime,
    val location: String = "",
    val seatNumber: String = "",
    val examType: String = "",
    val semester: String = "",
    val note: String = "",
    val source: String = SOURCE_MANUAL
) {
    val startDateTime: LocalDateTime get() = examDate.atTime(startTime)
    val endDateTime: LocalDateTime get() = examDate.atTime(endTime)

    fun isFinished(now: LocalDateTime = LocalDateTime.now()): Boolean = endDateTime.isBefore(now)

    fun isWithinDays(days: Long, now: LocalDateTime = LocalDateTime.now()): Boolean =
        !isFinished(now) && !startDateTime.isAfter(now.plusDays(days))

    fun isWithin24Hours(now: LocalDateTime = LocalDateTime.now()): Boolean =
        !startDateTime.isBefore(now) && !startDateTime.isAfter(now.plusHours(24))

    fun timeRangeText(): String =
        "${startTime.format(TIME_FMT)}–${endTime.format(TIME_FMT)}"

    fun shortLocationText(): String = buildList {
        if (location.isNotBlank()) add(location.trim())
        if (seatNumber.isNotBlank()) add("${seatNumber.trim()}号")
    }.joinToString(" · ")

    companion object {
        const val SOURCE_MANUAL = "manual"
        const val SOURCE_EAMS = "eams"
        private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    }
}

/**
 * [v210] 考前提醒设置（JSON 序列化存在应用私有偏好中）。
 * 默认：应用内精确提醒开启，提前 1 天（1440 分钟）+ 提前 2 小时（120 分钟）。
 */
data class ExamReminderSettings(
    val localNotifyEnabled: Boolean = true,
    val leadMinutes: Set<Int> = DEFAULT_LEAD_MINUTES,
    val calendarSyncEnabled: Boolean = true,
    val clockAlarmAdvanceMinutes: Int = 60
) {
    fun toJson(): String {
        val leads = leadMinutes.sortedDescending().joinToString(",")
        return """{"localNotifyEnabled":$localNotifyEnabled,"leadMinutes":[$leads],"calendarSyncEnabled":$calendarSyncEnabled,"clockAlarmAdvanceMinutes":$clockAlarmAdvanceMinutes}"""
    }

    companion object {
        const val LEAD_1_DAY = 1440
        const val LEAD_6_HOURS = 360
        const val LEAD_2_HOURS = 120
        const val LEAD_1_HOUR = 60
        const val LEAD_30_MIN = 30

        val AVAILABLE_LEADS = listOf(
            LEAD_1_DAY to "提前 1 天",
            LEAD_6_HOURS to "提前 6 小时",
            LEAD_2_HOURS to "提前 2 小时",
            LEAD_1_HOUR to "提前 1 小时",
            LEAD_30_MIN to "提前 30 分钟"
        )

        val DEFAULT_LEAD_MINUTES: Set<Int> = setOf(LEAD_1_DAY, LEAD_2_HOURS)

        fun fromJson(raw: String?): ExamReminderSettings {
            if (raw.isNullOrBlank()) return ExamReminderSettings()
            return runCatching {
                val notifyMatch = Regex(""""localNotifyEnabled"\s*:\s*(true|false)""").find(raw)
                val calMatch = Regex(""""calendarSyncEnabled"\s*:\s*(true|false)""").find(raw)
                val clockMatch = Regex(""""clockAlarmAdvanceMinutes"\s*:\s*(\d+)""").find(raw)
                val leadsMatch = Regex(""""leadMinutes"\s*:\s*\[([^\]]*)]""").find(raw)
                val leads = leadsMatch?.groupValues?.get(1)
                    ?.split(",")
                    ?.mapNotNull { it.trim().toIntOrNull() }
                    ?.filter { it in 5..10080 }
                    ?.toSet()
                    ?: DEFAULT_LEAD_MINUTES
                ExamReminderSettings(
                    localNotifyEnabled = notifyMatch?.groupValues?.get(1)?.toBooleanStrictOrNull() ?: true,
                    leadMinutes = leads,
                    calendarSyncEnabled = calMatch?.groupValues?.get(1)?.toBooleanStrictOrNull() ?: true,
                    clockAlarmAdvanceMinutes = clockMatch?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(15, 180) ?: 60
                )
            }.getOrDefault(ExamReminderSettings())
        }
    }
}
