package com.example.course_schedule_for_chd_v002.domain.merge

import com.example.course_schedule_for_chd_v002.domain.model.Course
import com.example.course_schedule_for_chd_v002.domain.model.CourseSource
import com.example.course_schedule_for_chd_v002.domain.model.ScheduleView

/**
 * [v191] 按视图过滤课程记录（dual-table-drawer-onboarding 契约层 §2.3 第 3 条、§2.4 第 2 条）
 *
 * 纯函数：不读库、不读偏好。
 * - [ScheduleView.MERGED]：全部记录，过滤掉指纹在 [skippedFingerprints] 里的安排；
 * - [ScheduleView.STUDENT]：来源是学生课表或两张表都有的；不过滤「不上」；
 * - [ScheduleView.CLASS]：来源是班级课表或两张表都有的；不过滤「不上」。
 */
object ScheduleViewFilter {

    fun filter(
        courses: List<Course>,
        view: ScheduleView,
        skippedFingerprints: Set<String> = emptySet(),
    ): List<Course> = when (view) {
        ScheduleView.MERGED -> {
            if (skippedFingerprints.isEmpty()) {
                courses
            } else {
                courses.filterNot { ArrangementFingerprint.of(it) in skippedFingerprints }
            }
        }
        ScheduleView.STUDENT -> courses.filter {
            it.source == CourseSource.STUDENT || it.source == CourseSource.BOTH
        }
        ScheduleView.CLASS -> courses.filter {
            it.source == CourseSource.CLASS || it.source == CourseSource.BOTH
        }
    }
}
