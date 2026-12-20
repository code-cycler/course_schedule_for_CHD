package com.example.course_schedule_for_chd_v002

import android.app.Application
import android.util.Log
import com.example.course_schedule_for_chd_v002.di.appModule
import com.example.course_schedule_for_chd_v002.di.databaseModule
import com.example.course_schedule_for_chd_v002.di.networkModule
import com.example.course_schedule_for_chd_v002.service.checkin.NlsHealthMonitor
import com.example.course_schedule_for_chd_v002.util.AppForegroundTracker
import com.example.course_schedule_for_chd_v002.util.AppLogger
import com.example.course_schedule_for_chd_v002.util.CrashHandler
import com.example.course_schedule_for_chd_v002.util.HtmlCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.core.logger.Level

/**
 * 自定义 Application 类
 *
 * 职责:
 * - 最先安装 CrashHandler 捕获未处理异常
 * - 检测上次是否非正常退出
 * - 初始化 AppLogger 并开启会话日志持久化
 * - 初始化 Koin 依赖注入
 */
class CourseApplication : Application() {

    companion object {
        private const val TAG = "CourseApplication"

        @Volatile
        private var wasCrashLastSession: Boolean = false

        /**
         * 检查上次是否非正常退出
         * 供 UI 层调用以决定是否显示崩溃报告弹窗
         */
        fun wasLastSessionCrash(): Boolean = wasCrashLastSession
    }

    override fun onCreate() {
        super.onCreate()

        // 1. 最先安装 CrashHandler
        CrashHandler.install(this)

        // 2. 检测上次是否崩溃（基于堆栈文件是否存在）
        wasCrashLastSession = CrashHandler.wasLastSessionCrash(this)
        if (wasCrashLastSession) {
            Log.w(TAG, "检测到上次崩溃，将在 UI 层显示崩溃报告")
        }

        // 3. 初始化 AppLogger 并开启新会话
        AppLogger.init(this)
        AppLogger.startNewSession(this)
        AppLogger.i(TAG, "========== 应用启动 (CourseApplication) ==========")
        AppLogger.i(TAG, "上次是否崩溃: $wasCrashLastSession")

        // 4. 初始化 Koin 依赖注入（从 MainActivity 移至此处）
        startKoin {
            androidLogger(Level.ERROR)
            androidContext(this@CourseApplication)
            modules(
                networkModule,
                databaseModule,
                appModule
            )
        }
        AppLogger.i(TAG, "Koin 依赖注入初始化完成")

        // 5. 初始化 HtmlCache（不能通过 Koin single 懒加载，必须在 App 启动时初始化）。
        //    [v170] 它现在存课表数据；启动时顺带清掉旧版本留下的整页源码缓存
        HtmlCache.init(this)

        // 5.5 [v135] 前后台追踪：进程被 NLS/START_STICKY 服务从后台拉起时无 Activity，
        // 签到触发管线据此判定能否启动 location 型前台服务（eligible state 预判）
        registerActivityLifecycleCallbacks(AppForegroundTracker)

        // 6. [v126] NLS 健康冷启动：无条件预防性 requestRebind（grill W01 Q4）+ 心跳超阈值低优提醒
        appScope.launch {
            runCatching {
                GlobalContext.get().get<NlsHealthMonitor>().onAppColdStart()
            }.onFailure { AppLogger.w(TAG, "[v126] NLS 健康冷启动失败: ${it.message}") }
        }

        // 7. [v138] C2 保活任务族冷启动恢复：开关开则幂等重排（装机/清后台后 WorkManager 任务不丢）
        appScope.launch {
            runCatching {
                val prefs = GlobalContext.get()
                    .get<com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences>()
                if (prefs.pollingEnabled.first()) {
                    com.example.course_schedule_for_chd_v002.service.checkin.polling.PollingKeepAlive
                        .schedule(this@CourseApplication)
                }
            }.onFailure { AppLogger.w(TAG, "[v138] 保活任务冷启动恢复失败: ${it.message}") }
        }
    }
    /** [v126] 应用级协程域（冷启动健康检查等一次性异步任务） */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
}
