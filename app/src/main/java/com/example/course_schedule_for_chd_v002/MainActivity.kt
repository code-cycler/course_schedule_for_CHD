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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation.compose.rememberNavController
import com.example.course_schedule_for_chd_v002.ui.navigation.AppNavigation
import com.example.course_schedule_for_chd_v002.ui.theme.Course_schedule_for_CHD_v002Theme
import com.example.course_schedule_for_chd_v002.util.AppLogger

/**
 * 应用主Activity
 */
class MainActivity : ComponentActivity() {

    /** [v183] 等着跳过去的目标页。跳过一次就清空，下次点通知才会再触发；界面已存在时由 [onNewIntent] 写入 */
    private var pendingTarget by mutableStateOf<String?>(null)

    companion object {
        private const val TAG = "MainActivity"

        /** [v178] 引导通知的目标页（构建层 S3b）：畅课登录失效提醒写入，主界面创建时读一次，第一帧跳过去 */
        const val EXTRA_TARGET_SCREEN = "extra_target_screen"

        /** [v178] 目标页：畅课连接页 */
        const val TARGET_TRONCLASS_CONNECT = "tronclass_connect"

        /** [v210] 目标页：考试安排页 */
        const val TARGET_EXAMS = "exams"

        /**
         * [v183] 目标页意图的启动标志。应用已经在运行时，只带新任务的意图会被系统丢掉（任务原样切回前台），
         * 真机上点失效提醒到不了连接页就是这个原因。加上这两个标志：主界面在栈里就把它提到栈顶，并把新意图交给它
         */
        const val TARGET_LAUNCH_FLAGS: Int = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP

        /** [v178] 打开主界面的意图。带了目标页就附上，没带就是普通启动。[v183] 带上启动标志，见 [TARGET_LAUNCH_FLAGS] */
        fun targetIntent(context: Context, targetScreen: String?): Intent =
            Intent(context, MainActivity::class.java).apply {
                addFlags(TARGET_LAUNCH_FLAGS)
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

        // [v178] 目标页：畅课登录失效提醒等引导通知带来的（构建层 S3b）。[v183] 界面不存在时从这里进来
        pendingTarget = targetScreenOf(intent)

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
                        targetScreen = pendingTarget,
                        onTargetConsumed = {
                            pendingTarget = null
                            // 用完就从意图里摘掉：界面重建（转屏等）时不会再跳一次
                            intent?.removeExtra(EXTRA_TARGET_SCREEN)
                        }
                    )
                }
            }
        }
    }

    /** [v183] 应用已在运行时点开引导通知：界面不重建，目标页从这里进来 */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        AppLogger.i(TAG, "主界面已在运行，按新意图里的目标页跳转：${targetScreenOf(intent) ?: "无"}")
        pendingTarget = targetScreenOf(intent)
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
