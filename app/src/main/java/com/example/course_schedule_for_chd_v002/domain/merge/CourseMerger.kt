package com.example.course_schedule_for_chd_v002.domain.merge

import com.example.course_schedule_for_chd_v002.domain.model.Course
import com.example.course_schedule_for_chd_v002.domain.model.CourseSource

/**
 * [v186] 合并器（dual-table-drawer-onboarding 契约层 §2.2，决策记录 0018 第 5 条）
 *
 * 两张课表的课程记录进，一份带来源的记录出：
 * - 七个字段都相同的记录只出一条，来源记「两张表都有」；
 * - 只在学生课表里的照原样出，来源记「学生课表」；
 * - 只在班级课表里的追加在后，来源记「班级课表」。
 *
 * 顺序固定：学生课表的记录在前，保持原顺序；班级课表独有的在后，保持原顺序。
 * 「相同」由 [ArrangementFingerprint] 判定，与「不上」的匹配是同一个口径。
 *
 * 纯函数：不读数据库、不发请求、不读偏好。输入记录原有的来源不沿用，一律按两张表重新判定。
 * 两张表各自内部的重复记录不去重——去重只针对跨表的相同记录。
 */
object CourseMerger {

    /**
     * 合并学生课表与班级课表
     * @param studentCourses 学生课表的课程记录
     * @param classCourses 班级课表的课程记录
     * @return 合并后的课程记录，每条带来源
     */
    fun merge(studentCourses: List<Course>, classCourses: List<Course>): List<Course> {
        val classPrints = classCourses.mapTo(HashSet()) { ArrangementFingerprint.of(it) }
        val studentPrints = studentCourses.mapTo(HashSet()) { ArrangementFingerprint.of(it) }

        val head = studentCourses.map { course ->
            val source = if (ArrangementFingerprint.of(course) in classPrints) CourseSource.BOTH else CourseSource.STUDENT
            course.copy(source = source)
        }
        val tail = classCourses
            .filter { ArrangementFingerprint.of(it) !in studentPrints }
            .map { it.copy(source = CourseSource.CLASS) }
        return head + tail
    }
}
