package com.example.course_schedule_for_chd_v002.util

import android.content.Context

/**
 * [v164] 正式包不写课表直读的诊断输出（构建层 S1 甲：诊断输出仅调试包）。
 * 调试包那份见 debug 源集。主代码里的调用挂在构建类型常量 [BuildFlags.DUMP_COURSE_TABLE] 后面，
 * 正式包里常量为假，走不到这里。
 */
@Suppress("UNUSED_PARAMETER")
object CourseTableDebugDump {
    fun save(context: Context, tableJson: String, pageHtml: String) = Unit
}
