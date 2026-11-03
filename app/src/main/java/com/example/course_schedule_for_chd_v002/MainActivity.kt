package com.example.course_schedule_for_chd_v002

import android.os.Build
import android.os.Bundle
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.navigation.compose.rememberNavController
import com.example.course_schedule_for_chd_v002.ui.navigation.AppNavigation
import com.example.course_schedule_for_chd_v002.ui.navigation.Screen
import com.example.course_schedule_for_chd_v002.ui.theme.Course_schedule_for_CHD_v002Theme
import com.example.course_schedule_for_chd_v002.util.AppLogger

/**
 * 应用主Activity
 */
class MainActivity : ComponentActivity() {

    companion object {
        private const val TAG = "MainActivity"

        /** [v152] E3 QR 深链 extras（QrGuidanceNotifications 深链 Intent 写入；onCreate 一次性读） */
        const val EXTRA_QR_ROLLCALL_ID = "extra_qr_rollcall_id"
        const val EXTRA_QR_COURSE_HINT = "extra_qr_course_hint"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        logAppStartup()

        AppLogger.i(TAG, "MainActivity 启动，Koin 已在 Application 中初始化")

        // [v152] E3 QR 深链：引导通知/手动入口的 extras → 首帧导航 qr_submit 路由
        // （NONE 占位与非空校验在此归一为 null，AppNavigation 只处理非空目标）
        val qrRollcallId = intent?.getStringExtra(EXTRA_QR_ROLLCALL_ID)
            ?.takeIf { it.isNotBlank() && it != Screen.QrSubmit.NONE }
        val qrCourseHint = intent?.getStringExtra(EXTRA_QR_COURSE_HINT)

        enableEdgeToEdge()
        setContent {
            Course_schedule_for_CHD_v002Theme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    val navController = rememberNavController()
                    AppNavigation(
                        navController = navController,
                        qrSubmitRollcallId = qrRollcallId,
                        qrSubmitCourseHint = qrCourseHint
                    )
                }
            }
        }
    }

    private fun logAppStartup() {
        AppLogger.i(TAG, "========== 应用启动 ==========")
        AppLogger.i(TAG, "进程ID: ${Process.myPid()}")
        AppLogger.i(TAG, "设备: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})")

        try {
            val packageInfo = packageManager.getPackageInfo(packageName, 0)
            val versionName = packageInfo.versionName ?: "未知"
            val versionCode = packageInfo.longVersionCode
            AppLogger.i(TAG, "应用版本: $versionName ($versionCode)")
        } catch (e: Exception) {
            AppLogger.e(TAG, "获取应用版本失败", e)
        }

        AppLogger.i(TAG, "日志缓存状态: ${AppLogger.getStats()}")
    }
}
