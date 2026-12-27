package com.example.course_schedule_for_chd_v002.ui.components

import com.example.course_schedule_for_chd_v002.domain.model.Campus
import com.example.course_schedule_for_chd_v002.domain.model.Exam
import java.time.LocalDate
import java.time.LocalTime

/**
 * [v210] 考试卡片在课表网格纵向时间轴上的映射结果（单位：dp）。
 */
data class ExamGridBounds(
    val topDp: Float,
    val heightDp: Float,
    val clampedTop: Boolean = false,
    val clampedBottom: Boolean = false
)

/**
 * [v210] 纯函数：把考试真实起止时间按校区节次时间刻度线性映射到课表网格的上下限（topDp / heightDp）。
 *
 * 分段线性锚点：
 * - 每节 n 的开始时刻 ↔ `nodeTopDp(n)`，结束时刻 ↔ `nodeBottomDp(n)`；
 * - 节间休息（含午休、晚饭的 `separatorHeight`）在相邻两锚点之间线性插值；
 * - 早于第 1 节开始时刻或晚于最后显示节次结束时刻时，夹紧到网格边界并标注 clamped。
 */
object ExamGridMapper {

    const val MIN_CARD_HEIGHT_DP = 28f

    data class TimeAnchor(val minutes: Int, val offsetDp: Float)

    fun buildAnchors(
        campus: Campus,
        displayNodes: Int,
        cellHeightDp: Float,
        separatorHeightDp: Float,
        separatorAfterMorning: Int = 4,
        separatorAfterAfternoon: Int = 8
    ): List<TimeAnchor> {
        val count = displayNodes.coerceIn(1, campus.timeSlots.size)
        val anchors = ArrayList<TimeAnchor>(count * 2)
        for (i in 0 until count) {
            val node = i + 1
            var topDp = cellHeightDp * i
            if (node > separatorAfterMorning) topDp += separatorHeightDp
            if (node > separatorAfterAfternoon) topDp += separatorHeightDp
            val bottomDp = topDp + cellHeightDp

            val parts = campus.timeSlots[i].split("-")
            val startMin = parseMinutes(parts.getOrNull(0)) ?: continue
            val endMin = parseMinutes(parts.getOrNull(1)) ?: continue
            anchors.add(TimeAnchor(startMin, topDp))
            anchors.add(TimeAnchor(endMin, bottomDp))
        }
        return anchors
    }

    /** 把某个时刻（分钟数）映射为网格上的纵向 dp 偏移 */
    fun minuteToOffsetDp(minutes: Int, anchors: List<TimeAnchor>): Pair<Float, Boolean> {
        if (anchors.isEmpty()) return 0f to true
        val first = anchors.first()
        val last = anchors.last()
        if (minutes <= first.minutes) return first.offsetDp to (minutes < first.minutes)
        if (minutes >= last.minutes) return last.offsetDp to (minutes > last.minutes)

        for (i in 0 until anchors.lastIndex) {
            val a = anchors[i]
            val b = anchors[i + 1]
            if (minutes in a.minutes..b.minutes) {
                val span = (b.minutes - a.minutes).coerceAtLeast(1)
                val fraction = (minutes - a.minutes).toFloat() / span.toFloat()
                return (a.offsetDp + (b.offsetDp - a.offsetDp) * fraction) to false
            }
        }
        return last.offsetDp to true
    }

    /** 计算某场考试在课表网格中的顶部偏移与高度（dp） */
    fun mapExam(
        exam: Exam,
        campus: Campus,
        displayNodes: Int,
        cellHeightDp: Float,
        separatorHeightDp: Float,
        separatorAfterMorning: Int = 4,
        separatorAfterAfternoon: Int = 8
    ): ExamGridBounds {
        val anchors = buildAnchors(
            campus = campus,
            displayNodes = displayNodes,
            cellHeightDp = cellHeightDp,
            separatorHeightDp = separatorHeightDp,
            separatorAfterMorning = separatorAfterMorning,
            separatorAfterAfternoon = separatorAfterAfternoon
        )
        val startMin = exam.startTime.toMinutes()
        val endMin = exam.endTime.toMinutes().coerceAtLeast(startMin + 1)
        val (topDp, clampedTop) = minuteToOffsetDp(startMin, anchors)
        val (bottomDp, clampedBottom) = minuteToOffsetDp(endMin, anchors)
        val maxBottom = anchors.lastOrNull()?.offsetDp ?: (cellHeightDp * displayNodes)
        val rawHeight = (bottomDp - topDp).coerceAtLeast(MIN_CARD_HEIGHT_DP)
        val safeTop = if (topDp + rawHeight > maxBottom) (maxBottom - rawHeight).coerceAtLeast(0f) else topDp
        return ExamGridBounds(
            topDp = safeTop,
            heightDp = rawHeight.coerceAtMost(maxBottom),
            clampedTop = clampedTop,
            clampedBottom = clampedBottom
        )
    }

    /**
     * 计算为了完整显示本周考试（不截断晚间或下午考试），网格至少需要展开到第几节。
     */
    fun requiredDisplayNodesForExams(
        weekExams: List<Exam>,
        campus: Campus,
        totalNodes: Int = 11
    ): Int {
        var needed = 0
        for (exam in weekExams) {
            val endMin = exam.endTime.toMinutes()
            for (i in 0 until totalNodes.coerceAtMost(campus.timeSlots.size)) {
                val parts = campus.timeSlots[i].split("-")
                val slotStart = parseMinutes(parts.getOrNull(0)) ?: continue
                if (endMin > slotStart) {
                    needed = maxOf(needed, i + 1)
                }
            }
        }
        return needed.coerceIn(0, totalNodes)
    }

    /** 过滤落在指定周一 `weekStartDate` 所在 7 天内的考试 */
    fun filterExamsForWeek(exams: List<Exam>, weekStartDate: LocalDate?): List<Exam> {
        if (weekStartDate == null || exams.isEmpty()) return emptyList()
        val weekEndDate = weekStartDate.plusDays(6)
        return exams.filter { !it.examDate.isBefore(weekStartDate) && !it.examDate.isAfter(weekEndDate) }
    }

    /**
     * [v213] 把最大周次扩展到能够覆盖本学期考试周（如课程只到第 18 周，期末考试在第 20 周），
     * 上限默认 25 周，避免滑不到考试周看不到时间刻度映射的考试卡片。
     */
    fun maxWeekIncludingExams(
        courseMaxWeek: Int,
        exams: List<Exam>,
        semesterStartDate: String?,
        cap: Int = 25
    ): Int {
        if (exams.isEmpty() || semesterStartDate.isNullOrBlank()) return courseMaxWeek
        val start = runCatching { LocalDate.parse(semesterStartDate) }.getOrNull() ?: return courseMaxWeek
        var result = courseMaxWeek
        for (exam in exams) {
            val days = java.time.temporal.ChronoUnit.DAYS.between(start, exam.examDate)
            if (days < 0) continue
            val examWeek = (days / 7 + 1).toInt()
            if (examWeek in (result + 1)..cap) {
                result = examWeek
            }
        }
        return result
    }

    private fun LocalTime.toMinutes(): Int = hour * 60 + minute

    private fun parseMinutes(hhmm: String?): Int? {
        if (hhmm.isNullOrBlank()) return null
        val parts = hhmm.trim().split(":")
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        return h * 60 + m
    }
}
