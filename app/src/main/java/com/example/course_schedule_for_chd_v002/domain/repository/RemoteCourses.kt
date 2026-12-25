package com.example.course_schedule_for_chd_v002.domain.repository

import com.example.course_schedule_for_chd_v002.domain.model.Course

/**
 * [v173] 只读取数的结果（[ICourseRepository.fetchRemoteCoursesOnly]）：远端课表，加「这次取数中途重登过没有」。
 *
 * 标记由仓库层在静默重登成功后置位。静默同步据它留痕：重登过就记「过期后重登成功」，
 * 没重登过才看有没有差异。做法由人在开工面板选定
 *
 * [v189] [courses] 是学生课表与班级课表合并之后的一份（dual-table-drawer-onboarding 契约层 §2.5 第 1 条）。
 * [classTableFetched] 是这次班级课表取到没有。没取到时，[courses] 里班级来源的记录是本地原有的
 */
data class RemoteCourses(
    val courses: List<Course>,
    val relogined: Boolean,
    val classTableFetched: Boolean = true,
)
