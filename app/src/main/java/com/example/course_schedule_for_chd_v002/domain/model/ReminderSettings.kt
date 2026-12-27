package com.example.course_schedule_for_chd_v002.domain.model

import com.example.course_schedule_for_chd_v002.util.AppLogger

/**
 * 日历同步设置领域模型
 *
 * 用于存储用户的日历同步偏好设置
 */
data class ReminderSettings(
    // ============ 系统日历集成设置 ============
    /** 是否启用系统日历同步 */
    val calendarSyncEnabled: Boolean = false,

    /** 选中的日历ID (null表示使用应用专用日历) */
    val calendarId: Long? = null,

    // ============ 日历提醒设置 ============
    /** 是否在日历中添加课前提醒 */
    val calendarBeforeClassReminderEnabled: Boolean = true,

    /** 课前提醒提前分钟数 */
    val beforeClassReminderMinutes: Int = 15,

    /** 是否在日历中添加早八提醒 */
    val calendarEarlyMorningReminderEnabled: Boolean = true,

    /** 早八提醒时间 - 小时 */
    val earlyMorningReminderHour: Int = 23,

    /** 早八提醒时间 - 分钟 */
    val earlyMorningReminderMinute: Int = 0,

    // ============ [v204] 早课起床闹钟设置 ============
    /** 是否启用早课起床闹钟（当天上午第 1–4 节最早一节课前响铃） */
    val morningAlarmEnabled: Boolean = false,

    /** 提前多久响铃（分钟，范围 5–120） */
    val morningAlarmAdvanceMinutes: Int = DEFAULT_MORNING_ALARM_ADVANCE_MINUTES,

    /** 重复响铃轮数（每 5 分钟再响，范围 1–5） */
    val morningAlarmRepeatCount: Int = DEFAULT_MORNING_ALARM_REPEAT_COUNT,

    /** 单次响铃时长（秒，范围 15–180） */
    val morningAlarmRingSeconds: Int = DEFAULT_MORNING_ALARM_RING_SECONDS,

    // ============ [v205] 早课闹钟方式与手机时钟添加策略 ============
    /** 闹钟模式：[MODE_SYSTEM_CLOCK]（默认，交给手机自带时钟）或 [MODE_APP_ALARM]（本应用精确闹钟） */
    val morningAlarmMode: String = MODE_SYSTEM_CLOCK,

    /** 手机时钟添加策略：[SCOPE_NEXT_WEEK]（默认，只添加未来 7 天）、[SCOPE_FULL_SEMESTER]（本学期全部早课）或 [SCOPE_TOMORROW_ONCE]（未来 24 小时内最近一节，只响一次） */
    val morningAlarmClockScope: String = SCOPE_NEXT_WEEK
) {
    /**
     * 序列化为 JSON 字符串
     */
    fun toJson(): String {
        return buildString {
            append("{")
            append("\"calendarSyncEnabled\":$calendarSyncEnabled,")
            append("\"calendarId\":${calendarId ?: "null"},")
            append("\"calendarBeforeClassReminderEnabled\":$calendarBeforeClassReminderEnabled,")
            append("\"beforeClassReminderMinutes\":$beforeClassReminderMinutes,")
            append("\"calendarEarlyMorningReminderEnabled\":$calendarEarlyMorningReminderEnabled,")
            append("\"earlyMorningReminderHour\":$earlyMorningReminderHour,")
            append("\"earlyMorningReminderMinute\":$earlyMorningReminderMinute,")
            append("\"morningAlarmEnabled\":$morningAlarmEnabled,")
            append("\"morningAlarmAdvanceMinutes\":$morningAlarmAdvanceMinutes,")
            append("\"morningAlarmRepeatCount\":$morningAlarmRepeatCount,")
            append("\"morningAlarmRingSeconds\":$morningAlarmRingSeconds,")
            append("\"morningAlarmMode\":\"$morningAlarmMode\",")
            append("\"morningAlarmClockScope\":\"$morningAlarmClockScope\"")
            append("}")
        }
    }

    companion object {
        const val DEFAULT_MORNING_ALARM_ADVANCE_MINUTES = 30
        const val DEFAULT_MORNING_ALARM_REPEAT_COUNT = 3
        const val DEFAULT_MORNING_ALARM_RING_SECONDS = 60
        const val MORNING_ALARM_SNOOZE_MINUTES = 5

        const val MODE_SYSTEM_CLOCK = "SYSTEM_CLOCK"
        const val MODE_APP_ALARM = "APP_ALARM"

        const val SCOPE_NEXT_WEEK = "NEXT_WEEK"
        const val SCOPE_FULL_SEMESTER = "FULL_SEMESTER"
        const val SCOPE_TOMORROW_ONCE = "TOMORROW_ONCE"

        /**
         * 从 JSON 字符串反序列化
         */
        fun fromJson(json: String): ReminderSettings {
            AppLogger.d("ReminderSettings", "fromJson 输入: $json")
            if (json.isEmpty() || json == "{}") {
                return ReminderSettings()
            }

            return try {
                val content = json.trim().removeSurrounding("{", "}")
                var calendarSyncEnabled = false
                var calendarId: Long? = null
                var calendarBeforeClassReminderEnabled = true
                var beforeClassReminderMinutes = 15
                var calendarEarlyMorningReminderEnabled = true
                var earlyMorningReminderHour = 23
                var earlyMorningReminderMinute = 0
                var morningAlarmEnabled = false
                var morningAlarmAdvanceMinutes = DEFAULT_MORNING_ALARM_ADVANCE_MINUTES
                var morningAlarmRepeatCount = DEFAULT_MORNING_ALARM_REPEAT_COUNT
                var morningAlarmRingSeconds = DEFAULT_MORNING_ALARM_RING_SECONDS
                var morningAlarmMode = MODE_SYSTEM_CLOCK
                var morningAlarmClockScope = SCOPE_NEXT_WEEK

                fun parseValue(key: String, content: String): String? {
                    val keyPattern = "\"$key\""
                    val keyIndex = content.indexOf(keyPattern)
                    if (keyIndex == -1) return null
                    val colonIndex = content.indexOf(':', keyIndex + keyPattern.length)
                    if (colonIndex == -1) return null

                    var start = colonIndex + 1
                    while (start < content.length && content[start].isWhitespace()) start++
                    if (start >= content.length) return null

                    return when {
                        content[start] == 't' || content[start] == 'f' -> {
                            val end = content.indexOfAny(charArrayOf(',', '}'), start).let {
                                if (it == -1) content.length else it
                            }
                            content.substring(start, end).trim()
                        }
                        content[start] == 'n' -> {
                            val end = content.indexOfAny(charArrayOf(',', '}'), start).let {
                                if (it == -1) content.length else it
                            }
                            content.substring(start, end).trim()
                        }
                        content[start] == '"' -> {
                            val end = content.indexOf('"', start + 1)
                            if (end == -1) null else content.substring(start + 1, end)
                        }
                        content[start].isDigit() || content[start] == '-' -> {
                            val end = content.indexOfAny(charArrayOf(',', '}'), start).let {
                                if (it == -1) content.length else it
                            }
                            content.substring(start, end).trim()
                        }
                        else -> null
                    }
                }

                // 解析 boolean
                parseValue("calendarSyncEnabled", content)?.let {
                    calendarSyncEnabled = it == "true"
                }
                parseValue("calendarBeforeClassReminderEnabled", content)?.let {
                    calendarBeforeClassReminderEnabled = it == "true"
                }
                parseValue("calendarEarlyMorningReminderEnabled", content)?.let {
                    calendarEarlyMorningReminderEnabled = it == "true"
                }
                parseValue("morningAlarmEnabled", content)?.let {
                    morningAlarmEnabled = it == "true"
                }

                // 解析 int
                parseValue("beforeClassReminderMinutes", content)?.toIntOrNull()?.let {
                    beforeClassReminderMinutes = it
                }
                parseValue("earlyMorningReminderHour", content)?.toIntOrNull()?.let {
                    earlyMorningReminderHour = it
                }
                parseValue("earlyMorningReminderMinute", content)?.toIntOrNull()?.let {
                    earlyMorningReminderMinute = it
                }
                parseValue("morningAlarmAdvanceMinutes", content)?.toIntOrNull()?.let {
                    morningAlarmAdvanceMinutes = it.coerceIn(5, 120)
                }
                parseValue("morningAlarmRepeatCount", content)?.toIntOrNull()?.let {
                    morningAlarmRepeatCount = it.coerceIn(1, 5)
                }
                parseValue("morningAlarmRingSeconds", content)?.toIntOrNull()?.let {
                    morningAlarmRingSeconds = it.coerceIn(15, 180)
                }

                // 解析 Long?
                parseValue("calendarId", content)?.let {
                    calendarId = if (it == "null") null else it.toLongOrNull()
                }

                // 解析字符串枚举（非法值回退默认）
                parseValue("morningAlarmMode", content)?.let {
                    if (it == MODE_SYSTEM_CLOCK || it == MODE_APP_ALARM) morningAlarmMode = it
                }
                parseValue("morningAlarmClockScope", content)?.let {
                    if (it == SCOPE_NEXT_WEEK || it == SCOPE_FULL_SEMESTER || it == SCOPE_TOMORROW_ONCE) {
                        morningAlarmClockScope = it
                    }
                }

                ReminderSettings(
                    calendarSyncEnabled = calendarSyncEnabled,
                    calendarId = calendarId,
                    calendarBeforeClassReminderEnabled = calendarBeforeClassReminderEnabled,
                    beforeClassReminderMinutes = beforeClassReminderMinutes,
                    calendarEarlyMorningReminderEnabled = calendarEarlyMorningReminderEnabled,
                    earlyMorningReminderHour = earlyMorningReminderHour,
                    earlyMorningReminderMinute = earlyMorningReminderMinute,
                    morningAlarmEnabled = morningAlarmEnabled,
                    morningAlarmAdvanceMinutes = morningAlarmAdvanceMinutes,
                    morningAlarmRepeatCount = morningAlarmRepeatCount,
                    morningAlarmRingSeconds = morningAlarmRingSeconds,
                    morningAlarmMode = morningAlarmMode,
                    morningAlarmClockScope = morningAlarmClockScope
                )
            } catch (e: Exception) {
                AppLogger.e("ReminderSettings", "Failed to parse JSON: ${e.message}")
                ReminderSettings()
            }
        }

        val DEFAULT = ReminderSettings()
    }

    private inline fun buildString(builderAction: StringBuilder.() -> Unit): String {
        return StringBuilder().apply(builderAction).toString()
    }
}
