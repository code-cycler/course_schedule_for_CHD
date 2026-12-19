package com.example.course_schedule_for_chd_v002.util

/**
 * [v160] 按构建类型各放一份的编译期常量（这一份是正式包）。
 * 调试包那份在同包同名的 debug 源集文件里，四个开关都是真。
 *
 * 正式包无入口、无相机权限、无相机与扫码依赖（契约层 §2.5）。常量为假，
 * 主代码里挂在后面的界面入口、跳转与通知分支由混淆直接裁掉。
 */
object BuildFlags {
    /** 数字码直输入口：正式包不带 */
    const val NUMBER_UI = false

    /** 二维码入口：正式包不带 */
    const val QR_UI = false

    /** [v164] 课表直读的诊断输出：正式包不带 */
    const val DUMP_COURSE_TABLE = false

    /** [v168] 调试维护区：换票链探测与三个维护动作，连同手册里的四条。正式包不带（构建层 S1 丙、丁） */
    const val MAINTENANCE_TOOLS = false
}
