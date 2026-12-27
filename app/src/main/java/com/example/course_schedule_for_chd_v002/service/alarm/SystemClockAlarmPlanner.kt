package com.example.course_schedule_for_chd_v002.service.alarm

import com.example.course_schedule_for_chd_v002.domain.model.Campus
import com.example.course_schedule_for_chd_v002.domain.model.Course
import com.example.course_schedule_for_chd_v002.domain.model.ReminderSettings
import com.example.course_schedule_for_chd_v002.service.calendar.CalendarSyncService
import com.example.course_schedule_for_chd_v002.util.TimeUtils
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Calendar

/**
 * [v205] 要添加到手机自带时钟的一条早课闹钟计划。
 * [v206] 支持合并同一时刻的多个星期几（如周二、周四都是 09:55 → 1 条闹钟），减少重复响铃条数并避开厂商时钟同刻吞单。
 */
data class SystemClockAlarmItem(
    val daysOfWeek: List<DayOfWeek>,
    val alarmTime: LocalTime,
    val classStartTime: LocalTime,
    val courseName: String,
    val weeksText: String,
    val label: String,
) {
    /** 是否为不重复的一次性闹钟（不向手机时钟传 EXTRA_DAYS） */
    val isOneTime: Boolean get() = daysOfWeek.isEmpty()

    /** 兼容单日访问；一次性闹钟返回空 */
    val dayOfWeek: DayOfWeek? get() = daysOfWeek.firstOrNull()

    /** 转为 `java.util.Calendar` 的星期常量列表（`AlarmClock.EXTRA_DAYS` 使用；空表示只响一次） */
    val calendarDays: ArrayList<Int>
        get() = ArrayList(
            daysOfWeek.sortedBy { it.value }.map { day ->
                when (day) {
                    DayOfWeek.MONDAY -> Calendar.MONDAY
                    DayOfWeek.TUESDAY -> Calendar.TUESDAY
                    DayOfWeek.WEDNESDAY -> Calendar.WEDNESDAY
                    DayOfWeek.THURSDAY -> Calendar.THURSDAY
                    DayOfWeek.FRIDAY -> Calendar.FRIDAY
                    DayOfWeek.SATURDAY -> Calendar.SATURDAY
                    DayOfWeek.SUNDAY -> Calendar.SUNDAY
                }
            }
        )

    val dayLabel: String
        get() = if (daysOfWeek.isEmpty()) {
            weeksText
        } else {
            daysOfWeek.sortedBy { it.value }.joinToString("、") { day ->
                when (day) {
                    DayOfWeek.MONDAY -> "周一"
                    DayOfWeek.TUESDAY -> "周二"
                    DayOfWeek.WEDNESDAY -> "周三"
                    DayOfWeek.THURSDAY -> "周四"
                    DayOfWeek.FRIDAY -> "周五"
                    DayOfWeek.SATURDAY -> "周六"
                    DayOfWeek.SUNDAY -> "周日"
                }
            }
        }
}

/**
 * [v205] 手机自带时钟闹钟规划器（纯函数，无 Android 依赖，可直接在 JVM 单测）。
 *
 * 两种添加策略（均基于上午第 1–4 节、每天只取最早一节课、遵守周次位图）：
 * - [ReminderSettings.SCOPE_NEXT_WEEK]：未来 7 天（明天起共 7 天，每天只出现一次星期几）。
 * - [ReminderSettings.SCOPE_FULL_SEMESTER]：统计本学期所有周次，按「星期几 + 最早开课时刻」去重，标签注明适用周次。
 */
object SystemClockAlarmPlanner {

    private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    /**
     * 按当前设置生成手机自带时钟待添加的闹钟列表。
     */
    fun buildItems(
        courses: List<Course>,
        semesterStartDate: String,
        campus: Campus,
        settings: ReminderSettings,
        now: ZonedDateTime,
        classTimes: Map<Int, Pair<String, String>> = CalendarSyncService.getClassTimes(campus),
        weekStartResolver: (String, Int) -> LocalDate? = TimeUtils::calculateWeekStartDate
    ): List<SystemClockAlarmItem> {
        val advanceMinutes = settings.morningAlarmAdvanceMinutes.coerceIn(5, 120).toLong()
        if (settings.morningAlarmClockScope == ReminderSettings.SCOPE_TOMORROW_ONCE) {
            return buildNextOnceItems(courses, semesterStartDate, campus, settings, now, classTimes, weekStartResolver)
        }
        val raw = when (settings.morningAlarmClockScope) {
            ReminderSettings.SCOPE_FULL_SEMESTER ->
                buildFullSemesterItems(courses, advanceMinutes, classTimes)
            else ->
                buildNextWeekItems(courses, semesterStartDate, advanceMinutes, now, classTimes, weekStartResolver)
        }
        return mergeSameAlarmTime(raw, settings.morningAlarmClockScope)
    }

    /**
     * [v208] 未来 24 小时内最近一节早课（只响一次，不传 EXTRA_DAYS）。
     * 若最近早课响铃时刻超过 24 小时，返回空列表，避免手机时钟在错误的一天提前响铃。
     */
    fun buildNextOnceItems(
        courses: List<Course>,
        semesterStartDate: String,
        campus: Campus,
        settings: ReminderSettings,
        now: ZonedDateTime,
        classTimes: Map<Int, Pair<String, String>> = CalendarSyncService.getClassTimes(campus),
        weekStartResolver: (String, Int) -> LocalDate? = TimeUtils::calculateWeekStartDate
    ): List<SystemClockAlarmItem> {
        val next = MorningAlarmCalculator.findNextMorningAlarm(
            courses = courses,
            semesterStartDate = semesterStartDate,
            campus = campus,
            settings = settings.copy(morningAlarmEnabled = true),
            now = now,
            lookAheadDays = 2L,
            classTimes = classTimes,
            weekStartResolver = weekStartResolver
        ) ?: return emptyList()
        if (next.alarmDateTime.isAfter(now.plusHours(24))) return emptyList()
        val dayTag = if (next.alarmDateTime.toLocalDate() == now.toLocalDate()) "今天" else "明天"
        val dateStr = next.classDate.format(DateTimeFormatter.ofPattern("M/d"))
        val shortName = shortCourseName(next.courseName, 16)
        return listOf(
            SystemClockAlarmItem(
                daysOfWeek = emptyList(),
                alarmTime = next.alarmDateTime.toLocalTime(),
                classStartTime = next.classStartTime,
                courseName = next.courseName,
                weeksText = "${dayTag}${dateStr}（只响一次）",
                label = "早课 $shortName (${next.classStartTime.format(TIME_FMT)})"
            )
        )
    }

    /**
     * [v206] 把同一响铃时刻的多个星期几合并成 1 条系统闹钟。
     * 例：周二 09:55 + 周四 09:55 → 1 条 `09:55 · 周二、周四`。
     */
    fun mergeSameAlarmTime(items: List<SystemClockAlarmItem>, scope: String): List<SystemClockAlarmItem> {
        if (items.size <= 1) return items
        return items
            .groupBy { it.alarmTime to it.classStartTime }
            .entries
            .sortedBy { it.key.first }
            .map { (timePair, group) ->
                val allDays = group.flatMap { it.daysOfWeek }.distinct().sortedBy { it.value }
                val allNames = group.flatMap { it.courseName.split(" / ") }
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                val shortFirst = shortCourseName(allNames.firstOrNull().orEmpty(), 12)
                val namePart = if (allNames.size > 1) "${shortFirst}等" else shortFirst
                val weeksText = if (scope == ReminderSettings.SCOPE_FULL_SEMESTER) {
                    group.map { it.weeksText }.distinct().joinToString("/")
                } else {
                    "下7天"
                }
                val label = if (scope == ReminderSettings.SCOPE_FULL_SEMESTER) {
                    "早课 $namePart [$weeksText]"
                } else {
                    "早课 $namePart (${timePair.second.format(TIME_FMT)})"
                }
                SystemClockAlarmItem(
                    daysOfWeek = allDays,
                    alarmTime = timePair.first,
                    classStartTime = timePair.second,
                    courseName = allNames.joinToString(" / "),
                    weeksText = weeksText,
                    label = label
                )
            }
    }

    /**
     * 下一周策略：取明天起的未来 7 天，每天取最早的上午课（第 1–4 节）。
     */
    fun buildNextWeekItems(
        courses: List<Course>,
        semesterStartDate: String,
        advanceMinutes: Long,
        now: ZonedDateTime,
        classTimes: Map<Int, Pair<String, String>>,
        weekStartResolver: (String, Int) -> LocalDate? = TimeUtils::calculateWeekStartDate
    ): List<SystemClockAlarmItem> {
        if (courses.isEmpty() || semesterStartDate.isBlank()) return emptyList()
        val morningCourses = courses.filter {
            it.startNode in MorningAlarmCalculator.MORNING_MIN_START_NODE..MorningAlarmCalculator.MORNING_MAX_START_NODE
        }
        if (morningCourses.isEmpty()) return emptyList()

        val startDate = now.toLocalDate().plusDays(1)
        val endDate = startDate.plusDays(6)
        val earliestByDate = mutableMapOf<LocalDate, Course>()

        for (course in morningCourses) {
            val activeWeeks = course.getActiveWeeks().ifEmpty { (course.startWeek..course.endWeek).toList() }
            for (week in activeWeeks) {
                val weekStart = weekStartResolver(semesterStartDate, week) ?: continue
                val classDate = weekStart.plusDays((course.dayOfWeek.value - 1).toLong())
                if (classDate.isBefore(startDate) || classDate.isAfter(endDate)) continue

                val existing = earliestByDate[classDate]
                if (existing == null ||
                    course.startNode < existing.startNode ||
                    (course.startNode == existing.startNode && course.name < existing.name)
                ) {
                    earliestByDate[classDate] = course
                }
            }
        }

        return earliestByDate.entries
            .sortedBy { it.key }
            .mapNotNull { (date, course) ->
                val classStart = classStartTime(course.startNode, classTimes) ?: return@mapNotNull null
                val alarmTime = classStart.minusMinutes(advanceMinutes)
                val shortName = shortCourseName(course.name, 18)
                SystemClockAlarmItem(
                    daysOfWeek = listOf(date.dayOfWeek),
                    alarmTime = alarmTime,
                    classStartTime = classStart,
                    courseName = course.name,
                    weeksText = "下7天",
                    label = "早课 $shortName (${classStart.format(TIME_FMT)})"
                )
            }
    }

    /**
     * 本学期全部早课策略：逐周找出每天最早一节上午课，再按「星期几 + 最早开课节次」去重并压缩周次标签。
     */
    fun buildFullSemesterItems(
        courses: List<Course>,
        advanceMinutes: Long,
        classTimes: Map<Int, Pair<String, String>>
    ): List<SystemClockAlarmItem> {
        if (courses.isEmpty()) return emptyList()
        val morningCourses = courses.filter {
            it.startNode in MorningAlarmCalculator.MORNING_MIN_START_NODE..MorningAlarmCalculator.MORNING_MAX_START_NODE
        }
        if (morningCourses.isEmpty()) return emptyList()

        // 按 (周次, 星期几) 找当周当天最早一节上午课
        val earliestPerWeekDay = mutableMapOf<Pair<Int, DayOfWeek>, Course>()
        for (course in morningCourses) {
            val day = DayOfWeek.of(course.dayOfWeek.value)
            val activeWeeks = course.getActiveWeeks().ifEmpty { (course.startWeek..course.endWeek).toList() }
            for (week in activeWeeks) {
                val key = week to day
                val existing = earliestPerWeekDay[key]
                if (existing == null ||
                    course.startNode < existing.startNode ||
                    (course.startNode == existing.startNode && course.name < existing.name)
                ) {
                    earliestPerWeekDay[key] = course
                }
            }
        }

        // 按 (星期几, 开始节次) 去重归组，记录适用周次和代表课名
        data class Bucket(val weeks: MutableSet<Int> = mutableSetOf(), val names: MutableSet<String> = linkedSetOf())
        val grouped = linkedMapOf<Pair<DayOfWeek, Int>, Bucket>()
        for ((weekDay, course) in earliestPerWeekDay.entries.sortedWith(compareBy({ it.key.second.value }, { it.key.first }))) {
            val groupKey = weekDay.second to course.startNode
            val bucket = grouped.getOrPut(groupKey) { Bucket() }
            bucket.weeks.add(weekDay.first)
            bucket.names.add(course.name)
        }

        return grouped.entries
            .sortedWith(compareBy({ it.key.first.value }, { it.key.second }))
            .mapNotNull { (dayNode, bucket) ->
                val classStart = classStartTime(dayNode.second, classTimes) ?: return@mapNotNull null
                val alarmTime = classStart.minusMinutes(advanceMinutes)
                val weeksText = formatWeekRanges(bucket.weeks)
                val primaryName = shortCourseName(bucket.names.firstOrNull().orEmpty(), 14)
                val labelName = if (bucket.names.size > 1) "${primaryName}等" else primaryName
                SystemClockAlarmItem(
                    daysOfWeek = listOf(dayNode.first),
                    alarmTime = alarmTime,
                    classStartTime = classStart,
                    courseName = bucket.names.joinToString(" / "),
                    weeksText = weeksText,
                    label = "早课 $labelName [$weeksText]"
                )
            }
    }

    /**
     * 计算稳定指纹，用来在打开应用时检查「是否还没添加到手机时钟 / 课表是否变化」。
     */
    fun computeSignature(
        scope: String,
        semester: String,
        advanceMinutes: Int,
        items: List<SystemClockAlarmItem>
    ): String {
        if (items.isEmpty()) return ""
        val body = items
            .sortedWith(compareBy({ it.alarmTime }, { it.dayOfWeek?.value ?: 0 }, { it.weeksText }))
            .joinToString(";") {
                val days = if (it.daysOfWeek.isEmpty()) "once" else {
                    it.daysOfWeek.sortedBy { d -> d.value }.joinToString(",") { d -> d.value.toString() }
                }
                "$days@${it.alarmTime.format(TIME_FMT)}@${it.weeksText}@${it.courseName}"
            }
        return "$scope|$semester|$advanceMinutes|$body"
    }

    /** 是否应该在课表页展示「去添加到手机时钟」轻提示 */
    fun needsPrompt(
        enabled: Boolean,
        mode: String,
        signature: String,
        savedSignature: String?
    ): Boolean {
        return enabled &&
            mode == ReminderSettings.MODE_SYSTEM_CLOCK &&
            signature.isNotEmpty() &&
            signature != savedSignature.orEmpty()
    }

    /** 将整数周次集合压缩为易读区间，例如 `{1,2,3,5,7,8}` → `1–3、5、7–8周` */
    fun formatWeekRanges(weeks: Set<Int>): String {
        if (weeks.isEmpty()) return ""
        val sorted = weeks.sorted()
        val parts = mutableListOf<String>()
        var start = sorted.first()
        var prev = start
        for (i in 1 until sorted.size) {
            val cur = sorted[i]
            if (cur == prev + 1) {
                prev = cur
            } else {
                parts.add(if (start == prev) "$start" else "$start–$prev")
                start = cur
                prev = cur
            }
        }
        parts.add(if (start == prev) "$start" else "$start–$prev")
        return parts.joinToString("、") + "周"
    }

    /** 截断课程名，避免在括号或空格中间断开（如 `模式识别与机器学习 (一)` → `模式识别与机器学习`） */
    internal fun shortCourseName(name: String, maxLen: Int): String {
        val trimmed = name.trim()
        if (trimmed.length <= maxLen) return trimmed
        val cut = trimmed.take(maxLen)
        val openIdx = maxOf(cut.lastIndexOf('('), cut.lastIndexOf('（'))
        val closeIdx = maxOf(cut.lastIndexOf(')'), cut.lastIndexOf('）'))
        val safe = if (openIdx > closeIdx && openIdx > 0) {
            cut.substring(0, openIdx)
        } else {
            cut
        }
        return safe.trimEnd(' ', '、', '-', '—', '(', '（', '·').ifEmpty { cut }
    }

    private fun classStartTime(startNode: Int, classTimes: Map<Int, Pair<String, String>>): LocalTime? {
        val raw = classTimes[startNode]?.first ?: return null
        return runCatching { LocalTime.parse(raw, TIME_FMT) }.getOrNull()
    }
}
