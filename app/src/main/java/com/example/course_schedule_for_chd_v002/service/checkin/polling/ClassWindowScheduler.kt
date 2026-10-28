package com.example.course_schedule_for_chd_v002.service.checkin.polling

import com.example.course_schedule_for_chd_v002.domain.model.Campus
import com.example.course_schedule_for_chd_v002.domain.model.Course
import com.example.course_schedule_for_chd_v002.domain.model.DayOfWeek
import com.example.course_schedule_for_chd_v002.service.calendar.CalendarSyncService
import java.time.LocalTime

/**
 * [v129] 课时有窗判定（B5 轮询通道闸门之一）。
 * [v138] C2 窗口与保活改造：
 * - 校区参数化：节次表从 [CalendarSyncService.getClassTimes] 派生（本部数据 [v98] 已在库，
 *   L1 假设 I 解除），消灭本表与 CalendarSyncService 双表漂移；
 * - 默认窗改「上课前 5 分钟至下课后 10 分钟」（用户 W00：签到窗口期最短 1 分钟）；
 * - 窗口合并：相邻两窗空隙 ≤ 20 分钟并为一个窗（连堂/大课间不断服务，课间不自停再拉起）。
 *
 * 纯函数（无 Android 依赖）。
 */
object ClassWindowScheduler {

    /** 校区感知节次表（LocalTime 版，由 CalendarSyncService 字符串表派生） */
    fun classTimesFor(campus: Campus): Map<Int, Pair<LocalTime, LocalTime>> =
        CalendarSyncService.getClassTimes(campus).mapValues { (_, v) ->
            Pair(LocalTime.parse(v.first), LocalTime.parse(v.second))
        }

    /** 渭水校区节次表（[v129] 兼容保留；现派生自 CalendarSyncService 不再独立维护） */
    val WEISHUI_CLASS_TIMES: Map<Int, Pair<LocalTime, LocalTime>> = classTimesFor(Campus.WEISHUI)

    const val DEFAULT_LEAD_MINUTES: Long = 5
    const val DEFAULT_LAG_MINUTES: Long = 10
    const val DEFAULT_MERGE_GAP_MINUTES: Long = 20

    /** 合并后的单个轮询窗口 */
    data class ClassWindow(val start: LocalTime, val end: LocalTime) {
        fun contains(t: LocalTime): Boolean = t >= start && t <= end
    }

    /**
     * now 是否落在当日任一（合并后）课程窗口内。
     * 越界节次（classTimes 无对应 key，如课表解析出第 12 节）按 null 跳过该课程。
     */
    fun inAnyClassWindow(
        courses: List<Course>,
        currentWeek: Int,
        today: DayOfWeek,
        now: LocalTime,
        classTimes: Map<Int, Pair<LocalTime, LocalTime>> = WEISHUI_CLASS_TIMES,
        leadMinutes: Long = DEFAULT_LEAD_MINUTES,
        lagMinutes: Long = DEFAULT_LAG_MINUTES,
        mergeGapMinutes: Long = DEFAULT_MERGE_GAP_MINUTES
    ): Boolean = windowsForDay(
        courses, currentWeek, today, classTimes, leadMinutes, lagMinutes, mergeGapMinutes
    ).any { it.contains(now) }

    /**
     * 当日当周课程的窗口列表：先逐课算 [start−lead, end+lag]，排序后相邻空隙 ≤ mergeGap 合并
     * （gap 判定基于窗口间空隙，含连堂重叠 gap≤0 的情形）。
     */
    fun windowsForDay(
        courses: List<Course>,
        currentWeek: Int,
        today: DayOfWeek,
        classTimes: Map<Int, Pair<LocalTime, LocalTime>> = WEISHUI_CLASS_TIMES,
        leadMinutes: Long = DEFAULT_LEAD_MINUTES,
        lagMinutes: Long = DEFAULT_LAG_MINUTES,
        mergeGapMinutes: Long = DEFAULT_MERGE_GAP_MINUTES
    ): List<ClassWindow> {
        val raw = courses.asSequence()
            .filter { it.dayOfWeek == today && it.isWeekInRange(currentWeek) }
            .mapNotNull { windowFor(it, classTimes, leadMinutes, lagMinutes) }
            .sortedBy { it.start }
            .toList()
        val merged = mutableListOf<ClassWindow>()
        for (w in raw) {
            val last = merged.lastOrNull()
            if (last != null && !w.start.isAfter(last.end.plusMinutes(mergeGapMinutes))) {
                merged[merged.size - 1] = last.copy(end = maxOf(last.end, w.end))
            } else {
                merged.add(w)
            }
        }
        return merged
    }

    /** 单门课的轮询窗口（开始节起始时间减 lead 至结束节结束时间加 lag）；节次缺失返回 null */
    fun windowFor(
        course: Course,
        classTimes: Map<Int, Pair<LocalTime, LocalTime>> = WEISHUI_CLASS_TIMES,
        leadMinutes: Long = DEFAULT_LEAD_MINUTES,
        lagMinutes: Long = DEFAULT_LAG_MINUTES
    ): ClassWindow? {
        val start = classTimes[course.startNode]?.first ?: return null
        val end = classTimes[course.endNode]?.second ?: return null
        // 跨午夜（如晚课 lag 超过 24:00）按 LocalTime 回绕，contains 仍按当日时刻比较
        return ClassWindow(start.minusMinutes(leadMinutes), end.plusMinutes(lagMinutes))
    }
}
