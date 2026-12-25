package com.example.course_schedule_for_chd_v002.domain.model

/**
 * [v185] 课程记录的来源（dual-table-drawer-onboarding，决策记录 0018）
 *
 * 教务「我的课表」页有两张表：学生课表是页面默认显示的那张，班级课表是把「课表类型」
 * 切到班级后显示的那张。每条课程记录记自己从哪张表来。两张表里七个字段都相同的安排
 * 只存一条，来源记为「两张表都有」。
 *
 * [storedValue] 是数据库与导出文件里的存储值：三个固定的英文词，不随界面文案变。
 */
enum class CourseSource(val storedValue: String) {
    /** 只在学生课表里。升级前的全部记录、导入文件里没有来源字段的记录，都按它算 */
    STUDENT("student"),

    /** 只在班级课表里。界面上带「班」字标记 */
    CLASS("class"),

    /** 两张表里都有 */
    BOTH("both");

    companion object {
        /** 默认值：学生课表 */
        val DEFAULT = STUDENT

        /**
         * 从存储值取枚举
         * @param value 数据库或导出文件里的存储值
         * @return 对应的来源；认不出的按学生课表
         */
        fun fromStoredValue(value: String?): CourseSource {
            return entries.find { it.storedValue == value } ?: DEFAULT
        }
    }
}
