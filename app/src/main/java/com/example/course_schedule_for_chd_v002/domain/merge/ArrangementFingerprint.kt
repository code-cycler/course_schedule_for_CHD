package com.example.course_schedule_for_chd_v002.domain.merge

import com.example.course_schedule_for_chd_v002.domain.model.Course

/**
 * [v186] 安排指纹（dual-table-drawer-onboarding 契约层 §2.3）
 *
 * 一条课程记录的七个字段按固定顺序拼成的字符串：课程名、教师、教室、星期、起始节、结束节、
 * 周次位图。指纹相同就是同一条安排。两个地方用它，口径只有这一处：
 * - [CourseMerger] 判断两张课表里的两条记录是不是同一条（契约层 §2.2）；
 * - 「不上」记录存的就是指纹。同步会重建课程记录，标记靠它重新套上，不靠数据库主键。
 *
 * 纯函数：不读库、不读偏好。周次位图只取原字符串，不解析、不补齐——位图算法一行不动。
 * 教师按原字符串比较，不拆开：多教师的课，两张表里教师先后不同就算两条（已知的边界）。
 */
object ArrangementFingerprint {

    private const val SEPARATOR = '|'
    private const val ESCAPE = '\\'

    /**
     * 一条课程记录的指纹
     * @param course 课程记录
     * @return 七个字段转义后用竖线连起来的字符串
     */
    fun of(course: Course): String = listOf(
        course.name,
        course.teacher,
        course.location,
        course.dayOfWeek.value.toString(),
        course.startNode.toString(),
        course.endNode.toString(),
        course.weeksBitmap ?: ""
    ).joinToString(SEPARATOR.toString()) { escape(it) }

    /**
     * 字段转义：字段里的转义符与分隔符前面各加一个转义符。
     * 这样字段里的竖线不会和分隔符混淆，不同的记录拼不出同一个指纹。
     */
    internal fun escape(field: String): String = buildString(field.length) {
        for (ch in field) {
            if (ch == ESCAPE || ch == SEPARATOR) append(ESCAPE)
            append(ch)
        }
    }
}
