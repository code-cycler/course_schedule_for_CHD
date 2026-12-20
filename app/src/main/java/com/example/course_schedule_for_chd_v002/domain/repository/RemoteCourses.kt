package com.example.course_schedule_for_chd_v002.domain.repository

import com.example.course_schedule_for_chd_v002.domain.model.Course

/**
 * [v173] 只读取数的结果（[ICourseRepository.fetchRemoteCoursesOnly]）：远端课表，加「这次取数中途重登过没有」。
 *
 * 标记由仓库层在静默重登成功后置位。静默同步据它留痕：重登过就记「过期后重登成功」，
 * 没重登过才看有没有差异。做法由人在开工面板选定
 */
data class RemoteCourses(
    val courses: List<Course>,
    val relogined: Boolean,
)
