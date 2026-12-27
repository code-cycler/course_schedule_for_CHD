package com.example.course_schedule_for_chd_v002.service.exam

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.AlarmClock
import com.example.course_schedule_for_chd_v002.domain.model.Exam
import com.example.course_schedule_for_chd_v002.domain.model.ExamReminderSettings
import com.example.course_schedule_for_chd_v002.service.alarm.MorningAlarmScheduler
import com.example.course_schedule_for_chd_v002.util.AppLogger
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * [v210] 单条考前本地提醒排程条目（纯数据，便于 JVM 单测）。
 */
data class ExamReminderPlan(
    val exam: Exam,
    val leadMinutes: Int,
    val triggerAt: ZonedDateTime,
    val requestCode: Int
)

/**
 * [v210] 考前本地提醒调度器 + 24 小时内临考时钟闹钟构建器。
 */
object ExamReminderScheduler {

    private const val TAG = "ExamReminderScheduler"
    private const val PREFS_NAME = "exam_reminder_meta"
    private const val KEY_REQUEST_CODES = "scheduled_request_codes"
    const val CHANNEL_ID = "exam_reminder_channel"
    const val CHANNEL_NAME = "考前提醒"

    const val EXTRA_EXAM_ID = "exam_id"
    const val EXTRA_COURSE_NAME = "exam_course_name"
    const val EXTRA_TIME_TEXT = "exam_time_text"
    const val EXTRA_LOCATION = "exam_location"
    const val EXTRA_LEAD_MINUTES = "exam_lead_minutes"
    const val EXTRA_NOTIFICATION_ID = "exam_notification_id"

    private val DATE_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 HH:mm")

    /**
     * 纯函数：计算未来所有尚未触发的考前提醒计划。
     */
    fun buildReminderPlans(
        exams: List<Exam>,
        settings: ExamReminderSettings,
        now: ZonedDateTime = ZonedDateTime.now(),
        zoneId: ZoneId = now.zone
    ): List<ExamReminderPlan> {
        if (!settings.localNotifyEnabled || settings.leadMinutes.isEmpty() || exams.isEmpty()) {
            return emptyList()
        }
        val leads = settings.leadMinutes.sortedDescending()
        val plans = mutableListOf<ExamReminderPlan>()
        for (exam in exams) {
            val startZdt = exam.startDateTime.atZone(zoneId)
            for (lead in leads) {
                val triggerAt = startZdt.minusMinutes(lead.toLong())
                if (triggerAt.isAfter(now)) {
                    plans.add(
                        ExamReminderPlan(
                            exam = exam,
                            leadMinutes = lead,
                            triggerAt = triggerAt,
                            requestCode = requestCodeFor(exam.id, lead)
                        )
                    )
                }
            }
        }
        return plans.sortedBy { it.triggerAt }
    }

    /** 稳定且不易冲突的 PendingIntent requestCode（高位固定避开早课闹钟 204xx） */
    fun requestCodeFor(examId: String, leadMinutes: Int): Int {
        val raw = (examId.hashCode() * 31) xor leadMinutes
        return 30000 + (raw and 0x0FFF_FFFF) % 500000
    }

    /** 确保考前提醒通知渠道已注册 */
    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "考试开始前的倒计时提醒通知"
            enableVibration(true)
        }
        nm.createNotificationChannel(channel)
    }

    /** 重新排程全部考前提醒，并清理已删除或已修改考试的旧提醒 */
    fun rescheduleAll(
        context: Context,
        exams: List<Exam>,
        settings: ExamReminderSettings,
        now: ZonedDateTime = ZonedDateTime.now()
    ): Int {
        ensureChannel(context)
        cancelAll(context)
        val plans = buildReminderPlans(exams, settings, now)
        if (plans.isEmpty()) return 0

        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return 0
        val canExact = MorningAlarmScheduler.canScheduleExactAlarms(context)
        val savedCodes = mutableSetOf<String>()
        var scheduledCount = 0

        for (plan in plans) {
            val triggerMillis = plan.triggerAt.toInstant().toEpochMilli()
            val intent = Intent(context, ExamReminderReceiver::class.java).apply {
                action = ExamReminderReceiver.ACTION_EXAM_REMINDER
                putExtra(EXTRA_EXAM_ID, plan.exam.id)
                putExtra(EXTRA_COURSE_NAME, plan.exam.courseName)
                putExtra(EXTRA_TIME_TEXT, "${plan.exam.startDateTime.format(DATE_TIME_FMT)}–${plan.exam.endTime.toString().take(5)}")
                putExtra(EXTRA_LOCATION, plan.exam.shortLocationText())
                putExtra(EXTRA_LEAD_MINUTES, plan.leadMinutes)
                putExtra(EXTRA_NOTIFICATION_ID, plan.requestCode)
            }
            val pi = PendingIntent.getBroadcast(
                context,
                plan.requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val ok = runCatching {
                if (canExact && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pi)
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pi)
                }
                true
            }.getOrElse {
                AppLogger.w(TAG, "考前提醒排程失败（${it.javaClass.simpleName}）")
                false
            }
            if (ok) {
                savedCodes.add(plan.requestCode.toString())
                scheduledCount++
            }
        }

        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_REQUEST_CODES, savedCodes)
            .apply()
        AppLogger.i(TAG, "已重排考前本地提醒：$scheduledCount 条（精确=$canExact）")
        return scheduledCount
    }

    /** 取消先前排过的全部考前提醒 */
    fun cancelAll(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val codes = prefs.getStringSet(KEY_REQUEST_CODES, emptySet()).orEmpty()
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        if (am != null) {
            codes.mapNotNull { it.toIntOrNull() }.forEach { code ->
                val intent = Intent(context, ExamReminderReceiver::class.java).apply {
                    action = ExamReminderReceiver.ACTION_EXAM_REMINDER
                }
                val pi = PendingIntent.getBroadcast(
                    context,
                    code,
                    intent,
                    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
                ) ?: return@forEach
                am.cancel(pi)
                pi.cancel()
            }
        }
        prefs.edit().remove(KEY_REQUEST_CODES).apply()
    }

    /** 格式化提前时间文本 */
    fun formatLeadText(leadMinutes: Int): String = when {
        leadMinutes >= 1440 && leadMinutes % 1440 == 0 -> "${leadMinutes / 1440} 天后"
        leadMinutes >= 60 && leadMinutes % 60 == 0 -> "${leadMinutes / 60} 小时后"
        else -> "${leadMinutes} 分钟后"
    }

    /**
     * 构造 24 小时内临考的一次性手机自带时钟闹钟 Intent（不传 EXTRA_DAYS，防止错误日期提前响铃）。
     * 若闹钟时刻已过或距离现在超过 24 小时，返回 null。
     */
    fun buildOneTimeClockIntent(
        exam: Exam,
        advanceMinutes: Int,
        now: ZonedDateTime = ZonedDateTime.now(),
        zoneId: ZoneId = now.zone
    ): Intent? {
        val alarmAt = exam.startDateTime.atZone(zoneId).minusMinutes(advanceMinutes.coerceIn(15, 180).toLong())
        if (!alarmAt.isAfter(now) || alarmAt.isAfter(now.plusHours(24))) return null
        val shortName = exam.courseName.trim().take(16)
        return Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, alarmAt.hour)
            putExtra(AlarmClock.EXTRA_MINUTES, alarmAt.minute)
            putExtra(AlarmClock.EXTRA_MESSAGE, "考试 $shortName (${exam.startTime.toString().take(5)})")
            putExtra(AlarmClock.EXTRA_VIBRATE, true)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
