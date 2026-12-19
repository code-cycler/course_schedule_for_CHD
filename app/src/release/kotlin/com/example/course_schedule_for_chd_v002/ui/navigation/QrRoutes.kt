package com.example.course_schedule_for_chd_v002.ui.navigation

import androidx.navigation.NavGraphBuilder

/**
 * [v160] 正式包不注册二维码的两个页面（契约层 §2.5：正式包无入口）。
 * 调试包那份见 debug 源集。主代码里的跳转都挂在构建类型常量后面，不会走到这里；
 * 即使按路由名跳过来，也到不了任何页面。
 */
@Suppress("UNUSED_PARAMETER")
fun NavGraphBuilder.qrRoutes(onBack: () -> Unit) = Unit
