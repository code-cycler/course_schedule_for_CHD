package com.example.course_schedule_for_chd_v002.domain.model

/**
 * [v191] 课表页的三种视图（dual-table-drawer-onboarding 契约层 §2.4，构建层 S2「三种视图」）
 *
 * 每次启动回到 [MERGED]，不持久化上次所选的视图。
 */
enum class ScheduleView(
    /** 底部菜单里的文案 */
    val menuLabel: String,
    /** 顶栏副行（非合并视图时）和导出图片标题用的视图名 */
    val displayLabel: String,
) {
    /** 默认：全部课程，过滤掉标了「不上」的安排 */
    MERGED(menuLabel = "合并", displayLabel = "合并视图"),

    /** 只看学生课表（含两张表都有的）；不过滤「不上」 */
    STUDENT(menuLabel = "只看学生课表", displayLabel = "学生课表"),

    /** 只看班级课表（含两张表都有的）；不过滤「不上」 */
    CLASS(menuLabel = "只看班级课表", displayLabel = "班级课表"),
}
