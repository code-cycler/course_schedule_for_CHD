package com.example.course_schedule_for_chd_v002.service.exam

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.course_schedule_for_chd_v002.MainActivity
import com.example.course_schedule_for_chd_v002.R
import com.example.course_schedule_for_chd_v002.data.local.exam.ExamStore
import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.get

/**
 * [v210] 考前本地提醒广播接收器：发出醒目通知，点击直接打开「考试安排」页。
 */
class ExamReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_EXAM_REMINDER) return
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            AppLogger.w(TAG, "缺少通知权限，跳过考前提醒通知")
            return
        }

        ExamReminderScheduler.ensureChannel(context)
        val courseName = intent.getStringExtra(ExamReminderScheduler.EXTRA_COURSE_NAME) ?: "考试提醒"
        val timeText = intent.getStringExtra(ExamReminderScheduler.EXTRA_TIME_TEXT).orEmpty()
        val location = intent.getStringExtra(ExamReminderScheduler.EXTRA_LOCATION).orEmpty()
        val leadMinutes = intent.getIntExtra(ExamReminderScheduler.EXTRA_LEAD_MINUTES, 120)
        val notificationId = intent.getIntExtra(ExamReminderScheduler.EXTRA_NOTIFICATION_ID, 30001)

        val leadLabel = ExamReminderScheduler.formatLeadText(leadMinutes)
        val contentText = buildList {
            if (timeText.isNotBlank()) add(timeText)
            if (location.isNotBlank()) add(location)
        }.joinToString(" · ").ifBlank { "请提前准备证件与文具" }

        val openIntent = MainActivity.targetIntent(context, MainActivity.TARGET_EXAMS)
        val contentPi = PendingIntent.getActivity(
            context,
            notificationId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, ExamReminderScheduler.CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("考前提醒（$leadLabel）：$courseName")
            .setContentText(contentText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(contentText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(contentPi)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        }.onFailure {
            AppLogger.w(TAG, "发送考前提醒通知失败（${it.javaClass.simpleName}）")
        }
    }

    companion object {
        private const val TAG = "ExamReminderReceiver"
        const val ACTION_EXAM_REMINDER = "com.example.course_schedule_for_chd_v002.exam.REMINDER"
    }
}

/**
 * [v210] 开机、时间/时区变更、应用升级、精确闹钟授权变更后自动重排考前提醒。
 */
class ExamReminderRescheduleReceiver : BroadcastReceiver(), KoinComponent {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in SUPPORTED_ACTIONS) return
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val examStore = get<ExamStore>()
                val prefs = get<UserPreferences>()
                ExamReminderScheduler.rescheduleAll(
                    context = appContext,
                    exams = examStore.getAll(),
                    settings = prefs.getExamReminderSettingsOnce()
                )
            } catch (e: Exception) {
                AppLogger.w(TAG, "系统事件后重排考前提醒失败（${e.javaClass.simpleName}）")
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val TAG = "ExamReminderReschedule"
        private val SUPPORTED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        )
    }
}
