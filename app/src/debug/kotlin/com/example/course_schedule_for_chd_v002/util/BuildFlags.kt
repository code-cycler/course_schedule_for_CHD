package com.example.course_schedule_for_chd_v002.util

/**
 * [v160] 按构建类型各放一份的编译期常量（这一份是调试包）。
 * 正式包那份在同包同名的 release 源集文件里，两个开关都是假。
 *
 * [v181] 原有的数字码与二维码两个开关随手动提交代码一起删了（F051，目标层乙-2）：
 * 二维码与数字码不再支持，两种包检出后都只提醒用户去畅课自行签到。
 */
object BuildFlags {
    /** [v164] 课表直读的诊断输出：同步后把读到的课表数据与整页源码成对存进私有目录，供取样（构建层 S1 甲） */
    const val DUMP_COURSE_TABLE = true

    /** [v168] 调试维护区：换票链探测与维护动作，连同手册里的条目（构建层 S1 丙、丁） */
    const val MAINTENANCE_TOOLS = true
}
