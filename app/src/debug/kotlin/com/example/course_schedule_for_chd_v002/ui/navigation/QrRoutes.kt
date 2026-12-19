package com.example.course_schedule_for_chd_v002.ui.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.example.course_schedule_for_chd_v002.ui.screens.checkinassist.qr.QrScanTestScreen
import com.example.course_schedule_for_chd_v002.ui.screens.checkinassist.qr.QrSubmitScreen
import com.example.course_schedule_for_chd_v002.util.AppLogger

private const val TAG = "QrRoutes"

/**
 * [v160] 二维码的两个页面注册（这一份是调试包）。正式包那份是同名空实现，见 release 源集。
 * 两个页面只进调试包（契约层 §2.5），2026-12-19 从 AppNavigation 原样搬到这里。
 */
fun NavGraphBuilder.qrRoutes(onBack: () -> Unit) {
    // [v152] E1 识别栈实测闸门：QR 拍码/相册识别回填原文
    composable(Screen.QrScanTest.route) {
        QrScanTestScreen(onBack = onBack)
    }

    // [v152] E3 二维码代提交屏（三入口 + 深链一致性警示 + 首次确认）
    composable(
        route = Screen.QrSubmit.route,
        arguments = listOf(
            navArgument(Screen.QrSubmit.ROLLCALL_ARG) {
                type = NavType.StringType
                // 路径参数必填；NONE 占位由屏内归一为 null（手动入口无深链 id 场景）
                defaultValue = Screen.QrSubmit.NONE
            },
            navArgument(Screen.QrSubmit.COURSE_HINT_ARG) {
                type = NavType.StringType
                defaultValue = "" // query 参数可选（Navigation 对 query 值自动 decode）
            }
        )
    ) { backStackEntry ->
        val rollcallId = backStackEntry.arguments?.getString(Screen.QrSubmit.ROLLCALL_ARG)
            ?.takeIf { it.isNotBlank() && it != Screen.QrSubmit.NONE }
        val courseHint = backStackEntry.arguments?.getString(Screen.QrSubmit.COURSE_HINT_ARG)
            ?.takeIf { it.isNotBlank() }
        AppLogger.i(TAG, "[NAV] 进入 QrSubmit rollcall=$rollcallId hint=$courseHint")
        QrSubmitScreen(
            deepLinkRollcallId = rollcallId,
            courseHint = courseHint,
            onBack = onBack
        )
    }
}
