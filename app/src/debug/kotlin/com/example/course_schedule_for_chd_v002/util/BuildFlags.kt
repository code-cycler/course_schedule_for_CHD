package com.example.course_schedule_for_chd_v002.util

/**
 * [v160] 按构建类型各放一份的编译期常量（这一份是调试包）。
 * 正式包那份在同包同名的 release 源集文件里，四个开关都是假。
 *
 * 调试包功能完整。挂在后面的界面入口、跳转与通知分支见契约层 §2.5；
 * 正式包里常量为假，这些分支由混淆直接裁掉。
 */
object BuildFlags {
    /** 数字码直输入口：检出数字签到后的通知带「输入数字码」，确认页与回执接收器随它 */
    const val NUMBER_UI = true

    /** 二维码入口：手动提交分区、拍码提交页、识别测试页与二维码引导通知 */
    const val QR_UI = true

    /** [v164] 课表直读的诊断输出：同步后把读到的课表数据与整页源码成对存进私有目录，供取样（构建层 S1 甲） */
    const val DUMP_COURSE_TABLE = true

    /** [v168] 调试维护区：换票链探测与三个维护动作，连同手册里的四条（构建层 S1 丙、丁） */
    const val MAINTENANCE_TOOLS = true
}
