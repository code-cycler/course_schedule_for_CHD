package com.example.course_schedule_for_chd_v002.util

/**
 * [v160] 按构建类型各放一份的编译期常量（这一份是正式包）。
 * 调试包那份在同包同名的 debug 源集文件里，两个开关都是真。
 *
 * 主代码里挂在后面的界面入口，常量为假时由混淆直接裁掉（契约层 §2.5）。
 * [v181] 原有的数字码与二维码两个开关随手动提交代码一起删了（F051，目标层乙-2）。
 */
object BuildFlags {
    /** [v164] 课表直读的诊断输出：正式包不带 */
    const val DUMP_COURSE_TABLE = false

    /** [v168] 调试维护区：换票链探测与维护动作，连同手册里的条目。正式包不带（构建层 S1 丙、丁） */
    const val MAINTENANCE_TOOLS = false
}
