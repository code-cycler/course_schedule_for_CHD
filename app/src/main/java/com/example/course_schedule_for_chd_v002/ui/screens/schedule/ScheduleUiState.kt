package com.example.course_schedule_for_chd_v002.ui.screens.schedule

import com.example.course_schedule_for_chd_v002.domain.merge.ArrangementFingerprint
import com.example.course_schedule_for_chd_v002.domain.model.Campus
import com.example.course_schedule_for_chd_v002.domain.model.Course
import com.example.course_schedule_for_chd_v002.domain.model.CourseType
import com.example.course_schedule_for_chd_v002.domain.model.DayOfWeek
import com.example.course_schedule_for_chd_v002.domain.model.ScheduleView
import com.example.course_schedule_for_chd_v002.domain.model.SemesterOption
import com.example.course_schedule_for_chd_v002.util.AppLogger
import com.example.course_schedule_for_chd_v002.util.ScheduleDiff
import com.example.course_schedule_for_chd_v002.util.ScheduleStats
import java.io.File

/**
 * [v125] 启动静默同步状态机（L1 契约第 3 条）。
 * Failed 与 NoUpdate 在 UI 层同表现（完全静默，grill-W01 Q5）。
 */
sealed class SilentSyncState {
    object Idle : SilentSyncState()
    object Checking : SilentSyncState()
    object NoUpdate : SilentSyncState()
    data class HasUpdate(val diff: ScheduleDiff) : SilentSyncState()
    object Failed : SilentSyncState()
}

/**
 * 日历同步状态
 */
sealed class CalendarSyncState {
    object Idle : CalendarSyncState()
    object Syncing : CalendarSyncState()
    data class Synced(val count: Int) : CalendarSyncState()
    object Deleting : CalendarSyncState()
    object Deleted : CalendarSyncState()
    data class Error(val message: String) : CalendarSyncState()
}

/**
 * 课程表界面UI状态
 */
data class ScheduleUiState(
    val semester: String = "",
    val courses: List<Course> = emptyList(),
    val isLoading: Boolean = true,
    val errorMessage: String? = null,
    val currentWeek: Int = 1,
    val maxWeeks: Int = 16,
    val isLoggedOut: Boolean = false,
    val selectedCourse: Course? = null,
    val conflictingCourseIds: Set<Long> = emptySet(),
    val campus: Campus = Campus.WEISHUI,

    // 当前教学周相关
    val actualCurrentWeek: Int? = null,
    val todayDayOfWeek: DayOfWeek? = null,
    val weekStartDate: java.time.LocalDate? = null,
    val semesterStartDate: String = "",
    val waterCourseNames: Set<String> = emptySet(),

    // [v210] 纯接口全链路同步状态
    val isHeadlessSyncing: Boolean = false,
    val headlessSyncFallbackMessage: String? = null,

    // [v210] 考试列表（用于顶部倒计时卡与课表网格按时间刻度映射）
    val exams: List<com.example.course_schedule_for_chd_v002.domain.model.Exam> = emptyList(),

    // [切换学期] 本地已存的所有学期（供学期选择器列出）
    val allSemesters: List<String> = emptyList(),

    // ================ [获取新学期] 远程学期抓取 ================
    /** 教务系统返回、智能筛选后的候选学期（前2+当前+往后1） */
    val remoteSemesterOptions: List<SemesterOption> = emptyList(),
    /** 正在获取候选列表 / 正在抓取指定学期 */
    val isFetchingSemester: Boolean = false,
    /** 抓取错误信息（Cookie 过期 / 网络失败 / 该学期无课） */
    val fetchSemesterError: String? = null,

    // ================ [跨学期] 学期过期检测 ================
    /** 新学期横幅（本地 currentSemester < 日期推断学期 且 当日未关闭）；null = 不显示 */
    val newSemesterBanner: NewSemesterBanner? = null,
    /** 横幅点击后正在免登录获取/抓取新学期 */
    val isFetchingNewSemester: Boolean = false,
    /** 新学期获取失败提示（登录过期 / 教务未发布） */
    val newSemesterError: String? = null,

    // ================ [v177] 静默重登挂起时的轻提示（构建层 S3a「轻提示」） ================
    /**
     * 课表页顶部的「登录已过期」横幅要不要显示。
     * 挂起标记在、且用户没关过当前这个原因才显示。网络不通没有挂起标记，所以不提示
     */
    val reloginBannerVisible: Boolean = false,

    // ================ [v189] 班级课表没取到时的轻提示（dual-table-drawer-onboarding 构建层 S2） ================
    /** 课表页顶部的「班级课表没取到」横幅要不要显示。这次同步没取到、且用户没关过才显示 */
    val classTableUnavailable: Boolean = false,

    // ================ [v205] 手机自带时钟闹钟待添加轻提示 ================
    /** 课表页顶部「早课闹钟待添加/有变化」轻提示 */
    val systemClockAlarmBannerVisible: Boolean = false,
    val systemClockAlarmBannerText: String = "",

    // ================ [v191] 三种视图（dual-table-drawer-onboarding 契约层 §2.4） ================
    /** 当前课表视图：合并、只看学生课表、只看班级课表。每次启动回到合并，不持久化 */
    val scheduleView: ScheduleView = ScheduleView.MERGED,

    // ================ [v192] 「不上」安排指纹集合（构建层 S2「班」字标记与「不上」） ================
    val skippedFingerprints: Set<String> = emptySet(),

    // 日历同步状态
    val calendarSyncState: CalendarSyncState = CalendarSyncState.Idle,

    // 预计算缓存
    val displayCourses: List<Course> = emptyList(),
    val coursesByWeek: Map<Int, List<Course>> = emptyMap(),

    // 课程编辑
    val editCourseGroup: CourseEditGroup? = null,
    val suggestedTeachers: List<String> = emptyList(),
    val suggestedLocations: List<String> = emptyList(),
    val editConflicts: List<CourseConflictInfo> = emptyList(),

    // 课程识别错误报告
    val showCourseReport: Boolean = false,
    val reportTargetCourse: Course? = null,
    val reportState: ReportState = ReportState.Idle,

    // [v124] 本学期课表统计（设置抽屉「课表统计」区数据源，loadSchedule 时派生）
    val scheduleStats: ScheduleStats = ScheduleStats(0.0, 0, 0, 0)
) {
    fun isWaterCourse(courseName: String): Boolean {
        return courseName in waterCourseNames
    }

    /** [v192] 该安排在当前学期是否已标「不上」（按七字段指纹判断） */
    fun isSkippedArrangement(course: Course): Boolean {
        return ArrangementFingerprint.of(course) in skippedFingerprints
    }

    fun isViewingCurrentWeek(): Boolean {
        return actualCurrentWeek != null && currentWeek == actualCurrentWeek
    }

    fun getTitleText(): String {
        return if (actualCurrentWeek != null) {
            "第${actualCurrentWeek}周"
        } else {
            "第${currentWeek}周"
        }
    }

    fun getSubtitleText(): String? {
        val weekPart = if (actualCurrentWeek != null && currentWeek != actualCurrentWeek) {
            "查看第${currentWeek}周"
        } else {
            null
        }
        // [v191] 当前不是合并视图时，副行带上视图名（构建层 S2「三种视图」第 2 条）
        val viewPart = if (scheduleView != ScheduleView.MERGED) scheduleView.displayLabel else null
        return listOfNotNull(weekPart, viewPart).joinToString(" · ").ifEmpty { null }
    }

    fun hasConflict(course: Course): Boolean {
        return course.id in conflictingCourseIds
    }

    fun getWeekRangeText(): String {
        return "Week $currentWeek / $maxWeeks"
    }
}

/**
 * [v194] 导出课表图片标题（契约层 §2.4 第 6 条）：
 * 合并视图不标视图名；单表视图在末尾标「学生课表」或「班级课表」。
 */
fun exportImageTitle(
    semester: String,
    week: Int,
    campusName: String,
    view: ScheduleView,
): String {
    val parts = semester.split("-")
    val semDisplay = if (parts.size == 3) "${parts[0]}-${parts[1]} 第${parts[2]}学期" else semester
    val base = "$semDisplay 第${week}周·$campusName"
    return if (view == ScheduleView.MERGED) base else "$base·${view.displayLabel}"
}

/**
 * [跨学期] 新学期横幅数据
 * @param inferredSemester 日期推断的应处学期（本地串，如 "2026-2027-1"）
 * @param localExists 本地 Room 是否已有该学期课表（有则点击直接切换，无则走免登录抓取）
 */
data class NewSemesterBanner(
    val inferredSemester: String,
    val localExists: Boolean
)

/**
 * 同名课程编辑组
 */
data class CourseEditGroup(
    val courseName: String,
    val semester: String,
    val instances: List<Course>,
    val courseType: CourseType,
    val credit: Double
)

/**
 * 课程冲突信息
 */
data class CourseConflictInfo(
    val course1: Course,
    val course2: Course,
    val overlappingWeeks: List<Int>
)

/**
 * 报告生成状态
 */
sealed class ReportState {
    object Idle : ReportState()
    object Generating : ReportState()
    data class Success(val file: File) : ReportState()
    data class Error(val message: String) : ReportState()
}
