package com.example.course_schedule_for_chd_v002.service.alarm

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.Settings
import com.example.course_schedule_for_chd_v002.MainActivity
import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.domain.model.Campus
import com.example.course_schedule_for_chd_v002.domain.repository.ICourseRepository
import com.example.course_schedule_for_chd_v002.util.AppLogger
import kotlinx.coroutines.flow.first
import java.time.ZonedDateTime

/**
 * [v204] 早课起床闹钟系统调度器（使用 [AlarmManager.setAlarmClock]）。
 *
 * 兼容性要点：
 * - `setAlarmClock` 在 Android 官方机制里豁免省电休眠（Doze），系统状态栏会显示闹钟图标。
 * - Android 12（API 31）及以上需先检查 `canScheduleExactAlarms()`；未授权时返回明确状态，由界面引导开启。
 * - 同一时刻只挂 1 个主闹钟（外加可能的 1 个再响闹钟），触发或关闭后自动排下一次，轻便不刷屏。
 * - 另提供 [buildSystemClockIntent] 作为激进后台管制机型的「交给手机自带时钟」兜底入口。
 */
object MorningAlarmScheduler {

    private const val TAG = "MorningAlarmScheduler"
    private const val REQUEST_CODE_MAIN = 20401
    private const val REQUEST_CODE_SNOOZE = 20402
    private const val REQUEST_CODE_TEST = 20403
    private const val REQUEST_CODE_SHOW = 20404

    const val EXTRA_COURSE_NAME = "alarm_course_name"
    const val EXTRA_LOCATION = "alarm_location"
    const val EXTRA_CLASS_TIME = "alarm_class_time"
    const val EXTRA_ROUND = "alarm_round"
    const val EXTRA_TOTAL_ROUNDS = "alarm_total_rounds"
    const val EXTRA_RING_SECONDS = "alarm_ring_seconds"
    const val EXTRA_IS_TEST = "alarm_is_test"

    sealed interface ScheduleOutcome {
        data class Scheduled(val plan: MorningAlarmPlan) : ScheduleOutcome
        data object Disabled : ScheduleOutcome
        data object NoMorningClass : ScheduleOutcome
        data object ExactAlarmPermissionDenied : ScheduleOutcome
        data class Failed(val message: String) : ScheduleOutcome
    }

    /** Android 12+ 检查精确闹钟权限；旧版本默认允许 */
    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        return am.canScheduleExactAlarms()
    }

    /** 检测闹钟通知渠道是否被厂商系统（如荣耀 MagicOS）降级为普通通知 */
    fun isAlarmChannelDegraded(context: Context): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        val channel = nm.getNotificationChannel(MorningAlarmService.CHANNEL_ID) ?: return false
        return channel.importance < NotificationManager.IMPORTANCE_HIGH
    }

    /** 跳转精确闹钟权限设置页；失败则退回应用详情页 */
    fun openExactAlarmSettings(context: Context) {
        val target = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        runCatching { context.startActivity(target) }.onFailure {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.parse("package:${context.packageName}")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }
        }
    }

    /** 跳转闹钟通知渠道设置页（荣耀/小米等降级后可一键改回紧急/高优先） */
    fun openAlarmChannelSettings(context: Context) {
        MorningAlarmService.ensureChannel(context)
        val intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            putExtra(Settings.EXTRA_CHANNEL_ID, MorningAlarmService.CHANNEL_ID)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.onFailure {
            AppLogger.w(TAG, "无法打开闹钟通知渠道设置：${it.javaClass.simpleName}")
        }
    }

    /** 从本地合并视图课表重新计算并排程下一次早课起床闹钟 */
    suspend fun rescheduleFromLocal(
        context: Context,
        repository: ICourseRepository,
        prefs: UserPreferences,
        now: ZonedDateTime = ZonedDateTime.now()
    ): ScheduleOutcome {
        val settings = prefs.getReminderSettingsOnce()
        // [v205] 若用户选择「手机自带时钟」模式或总开关已关，一律取消本应用自建闹钟防止重复响铃
        if (!settings.morningAlarmEnabled || settings.morningAlarmMode != com.example.course_schedule_for_chd_v002.domain.model.ReminderSettings.MODE_APP_ALARM) {
            cancelAll(context)
            return ScheduleOutcome.Disabled
        }
        if (!canScheduleExactAlarms(context)) {
            cancelAll(context)
            return ScheduleOutcome.ExactAlarmPermissionDenied
        }
        val semester = repository.getCurrentSemester().orEmpty()
        val semesterStart = prefs.semesterStartDate.first().orEmpty()
        val campus = runCatching { Campus.valueOf(prefs.getCampusOnce()) }.getOrDefault(Campus.WEISHUI)
        if (semester.isBlank() || semesterStart.isBlank()) {
            cancelMain(context)
            return ScheduleOutcome.NoMorningClass
        }
        val courses = repository.getLocalSchedule(semester)
        val plan = MorningAlarmCalculator.findNextMorningAlarm(
            courses = courses,
            semesterStartDate = semesterStart,
            campus = campus,
            settings = settings,
            now = now
        ) ?: run {
            cancelMain(context)
            return ScheduleOutcome.NoMorningClass
        }
        return schedulePlan(context, plan, REQUEST_CODE_MAIN)
    }

    /** 安排下一轮「再睡 5 分钟」闹钟 */
    fun scheduleSnooze(context: Context, plan: MorningAlarmPlan): ScheduleOutcome {
        if (!canScheduleExactAlarms(context)) {
            return ScheduleOutcome.ExactAlarmPermissionDenied
        }
        return schedulePlan(context, plan, REQUEST_CODE_SNOOZE)
    }

    /** 立即排一个 10 秒试响闹钟，方便用户检查静音模式、锁屏亮屏与震动 */
    fun scheduleTestAlarm(context: Context, ringSeconds: Int = 10): ScheduleOutcome {
        if (!canScheduleExactAlarms(context)) {
            return ScheduleOutcome.ExactAlarmPermissionDenied
        }
        val now = ZonedDateTime.now()
        val testPlan = MorningAlarmPlan(
            courseName = "早课闹钟测试",
            location = "试响 10 秒自动停止",
            classDate = now.toLocalDate(),
            classStartTime = now.toLocalTime(),
            alarmDateTime = now.plusSeconds(2),
            round = 1,
            totalRounds = 1,
            ringSeconds = ringSeconds.coerceIn(5, 30),
            isTest = true
        )
        return schedulePlan(context, testPlan, REQUEST_CODE_TEST)
    }

    private fun schedulePlan(
        context: Context,
        plan: MorningAlarmPlan,
        requestCode: Int
    ): ScheduleOutcome {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            ?: return ScheduleOutcome.Failed("系统闹钟服务不可用")
        val triggerAt = plan.alarmDateTime.toInstant().toEpochMilli()
        val receiverIntent = Intent(context, MorningAlarmReceiver::class.java).apply {
            action = MorningAlarmReceiver.ACTION_TRIGGER_ALARM
            putExtra(EXTRA_COURSE_NAME, plan.courseName)
            putExtra(EXTRA_LOCATION, plan.location)
            putExtra(EXTRA_CLASS_TIME, plan.classStartTime.toString().take(5))
            putExtra(EXTRA_ROUND, plan.round)
            putExtra(EXTRA_TOTAL_ROUNDS, plan.totalRounds)
            putExtra(EXTRA_RING_SECONDS, plan.ringSeconds)
            putExtra(EXTRA_IS_TEST, plan.isTest)
        }
        val alarmPendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            receiverIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val showIntent = PendingIntent.getActivity(
            context,
            REQUEST_CODE_SHOW,
            MainActivity.targetIntent(context, null),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return try {
            am.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAt, showIntent), alarmPendingIntent)
            AppLogger.i(TAG, "已安排早课闹钟：${plan.courseName} @ ${plan.alarmDateTime}（第 ${plan.round}/${plan.totalRounds} 轮）")
            ScheduleOutcome.Scheduled(plan)
        } catch (e: SecurityException) {
            AppLogger.w(TAG, "无精确闹钟权限（${e.javaClass.simpleName}）")
            ScheduleOutcome.ExactAlarmPermissionDenied
        } catch (e: Exception) {
            AppLogger.e(TAG, "设置早课闹钟失败（${e.javaClass.simpleName}）")
            ScheduleOutcome.Failed(e.message ?: "设置失败")
        }
    }

    /** 取消主闹钟 */
    fun cancelMain(context: Context) {
        cancelByCode(context, REQUEST_CODE_MAIN)
    }

    /** 取消「再睡 5 分钟」闹钟 */
    fun cancelSnooze(context: Context) {
        cancelByCode(context, REQUEST_CODE_SNOOZE)
    }

    /** 取消所有早课闹钟（含再响与试响） */
    fun cancelAll(context: Context) {
        cancelByCode(context, REQUEST_CODE_MAIN)
        cancelByCode(context, REQUEST_CODE_SNOOZE)
        cancelByCode(context, REQUEST_CODE_TEST)
    }

    private fun cancelByCode(context: Context, requestCode: Int) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, MorningAlarmReceiver::class.java).apply {
            action = MorningAlarmReceiver.ACTION_TRIGGER_ALARM
        }
        val pi = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        ) ?: return
        am.cancel(pi)
        pi.cancel()
    }

    /** [v205] 手机自带时钟批量添加结果 */
    data class SystemClockAddResult(
        val attempted: Int,
        val succeeded: Int,
        val error: String? = null
    )

    /**
     * [v205/v206] 向手机自带时钟批量发送添加闹钟指令（需 Manifest 声明 `SET_ALARM` 与 `<queries>`）。
     * 相邻两条之间留出 450 毫秒间隔，防止荣耀等机型在上一条 HandleSetAlarm 尚未退出时吞掉下一条。
     */
    suspend fun addAlarmsToSystemClock(
        context: Context,
        items: List<SystemClockAlarmItem>,
        skipUi: Boolean = true,
        delayBetweenMs: Long = 450L
    ): SystemClockAddResult {
        if (items.isEmpty()) return SystemClockAddResult(0, 0, "没有可添加的早课")
        val pm = context.packageManager
        val probe = buildSystemClockIntent(items.first(), skipUi = skipUi)
        if (probe.resolveActivity(pm) == null) {
            return SystemClockAddResult(items.size, 0, "未找到可用的手机时钟应用")
        }
        var succeeded = 0
        var lastError: String? = null
        items.forEachIndexed { index, item ->
            val intent = buildSystemClockIntent(item, skipUi = skipUi)
            try {
                context.startActivity(intent)
                succeeded++
            } catch (e: SecurityException) {
                lastError = "没有向手机时钟添加闹钟的权限"
                AppLogger.w(TAG, "SET_ALARM 权限被拒（${e.javaClass.simpleName}）")
            } catch (e: Exception) {
                lastError = e.message ?: "未能打开手机时钟"
                AppLogger.w(TAG, "添加手机时钟闹钟失败（${e.javaClass.simpleName}）")
            }
            if (index < items.lastIndex && delayBetweenMs > 0L) {
                kotlinx.coroutines.delay(delayBetweenMs)
            }
        }
        return SystemClockAddResult(items.size, succeeded, if (succeeded == 0) lastError else null)
    }

    /** [v205] 打开手机自带时钟的闹钟列表页 */
    fun openSystemClockAlarms(context: Context): Boolean {
        val intent = Intent(AlarmClock.ACTION_SHOW_ALARMS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrElse {
            AppLogger.w(TAG, "无法打开手机时钟（${it.javaClass.simpleName}）")
            false
        }
    }

    /** 构造单条手机时钟添加闹钟 Intent；有星期几时按周重复，为空时不传 EXTRA_DAYS（只响一次） */
    fun buildSystemClockIntent(item: SystemClockAlarmItem, skipUi: Boolean = true): Intent {
        return Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, item.alarmTime.hour)
            putExtra(AlarmClock.EXTRA_MINUTES, item.alarmTime.minute)
            putExtra(AlarmClock.EXTRA_MESSAGE, item.label)
            if (item.calendarDays.isNotEmpty()) {
                putExtra(AlarmClock.EXTRA_DAYS, item.calendarDays)
            }
            putExtra(AlarmClock.EXTRA_VIBRATE, true)
            putExtra(AlarmClock.EXTRA_SKIP_UI, skipUi)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /** 兜底方案：跳转到手机自带时钟 App 创建单条闹钟（本应用精确闹钟模式兜底用） */
    fun buildSystemClockIntent(plan: MorningAlarmPlan): Intent {
        return Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, plan.alarmDateTime.hour)
            putExtra(AlarmClock.EXTRA_MINUTES, plan.alarmDateTime.minute)
            putExtra(AlarmClock.EXTRA_MESSAGE, "早课：${plan.courseName}")
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
