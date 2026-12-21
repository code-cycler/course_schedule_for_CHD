package com.example.course_schedule_for_chd_v002

import android.content.Context
import android.content.Intent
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

        /** [v178] 引导通知的目标页（构建层 S3b）：畅课登录失效提醒写入，主界面创建时读一次，第一帧跳过去 */
        const val EXTRA_TARGET_SCREEN = "extra_target_screen"

        /** [v178] 目标页：畅课连接页 */
        const val TARGET_TRONCLASS_CONNECT = "tronclass_connect"

        /** [v178] 打开主界面的意图。带了目标页就附上，没带就是普通启动 */
        fun targetIntent(context: Context, targetScreen: String?): Intent =
            Intent(context, MainActivity::class.java).apply {
                targetScreen?.let { putExtra(EXTRA_TARGET_SCREEN, it) }
            }

        /** [v178] 从意图里取目标页。没有或是空白返回空 */
        fun targetScreenOf(intent: Intent?): String? =
            intent?.getStringExtra(EXTRA_TARGET_SCREEN)?.takeIf { it.isNotBlank() }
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
        // [v178] 目标页：畅课登录失效提醒等引导通知带来的，做法照搬二维码通知（构建层 S3b）
        val targetScreen = targetScreenOf(intent)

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
                        qrSubmitCourseHint = qrCourseHint,
                        targetScreen = targetScreen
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
