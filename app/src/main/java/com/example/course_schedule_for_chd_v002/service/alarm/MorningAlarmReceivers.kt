package com.example.course_schedule_for_chd_v002.service.alarm

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.domain.repository.ICourseRepository
import com.example.course_schedule_for_chd_v002.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.get

/**
 * [v204] 闹钟到点接收器：拉起 [MorningAlarmService] 响铃并点亮提醒界面。
 */
class MorningAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_TRIGGER_ALARM) return
        val serviceIntent = MorningAlarmService.actionIntent(context, MorningAlarmService.ACTION_START).apply {
            putExtras(intent)
        }
        runCatching {
            ContextCompat.startForegroundService(context, serviceIntent)
        }.onFailure {
            AppLogger.e(TAG, "无法拉起闹钟服务（${it.javaClass.simpleName}），尝试直接打开响铃页")
            runCatching {
                val courseName = intent.getStringExtra(MorningAlarmScheduler.EXTRA_COURSE_NAME) ?: "早课提醒"
                val activityIntent = Intent(context, MorningAlarmActivity::class.java).apply {
                    putExtras(intent)
                    putExtra(MorningAlarmScheduler.EXTRA_COURSE_NAME, courseName)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                context.startActivity(activityIntent)
            }
        }
    }

    companion object {
        private const val TAG = "MorningAlarmReceiver"
        const val ACTION_TRIGGER_ALARM = "com.example.course_schedule_for_chd_v002.alarm.TRIGGER"
    }
}

/**
 * [v204] 系统事件重排接收器：开机、改时间、改时区、应用升级、精确闹钟授权变更后自动重排早课闹钟。
 */
class MorningAlarmRescheduleReceiver : BroadcastReceiver(), KoinComponent {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in SUPPORTED_ACTIONS) return
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                MorningAlarmScheduler.rescheduleFromLocal(
                    context = appContext,
                    repository = get<ICourseRepository>(),
                    prefs = get<UserPreferences>()
                )
            } catch (e: Exception) {
                AppLogger.w(TAG, "系统事件后重排早课闹钟失败（${e.javaClass.simpleName}）")
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val TAG = "MorningAlarmReschedule"
        private val SUPPORTED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        )
    }
}
