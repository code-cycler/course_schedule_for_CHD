package com.example.course_schedule_for_chd_v002.service.checkin.auto

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.example.course_schedule_for_chd_v002.MainActivity
import com.example.course_schedule_for_chd_v002.R
import com.example.course_schedule_for_chd_v002.service.checkin.CheckInGuidance
import com.example.course_schedule_for_chd_v002.util.AppLogger

/**
 * [v151] F3 数字码链通知族（ADR-0013 决策 3）：RemoteInput 直输引导 + 代提交结果。
 *
 * 渠道沿用 [CheckInGuidance] 的 checkin_assist_alert_channel（[v114] 老渠道，IMPORTANCE_HIGH
 * 已存活）——**不开新 HIGH 渠道**：荣耀 MagicOS 会把新建渠道 importance 4 降 3（荣耀坑速查 2，
 * RemoteInput 直输键盘随之不弹，feature_list F020 step 1 前科注记）。
 *
 * 通知 id 绑 rollcallId 稳定哈希（与 [CheckInGuidance.notificationIdFor] 同规则）：同一签到的
 * 引导 / 重输 / 结果通知天然覆盖不叠加。
 */
object NumberCodeNotifications {

    private const val TAG = "NumberCodeNotif"
    private const val CHANNEL_ID = "checkin_assist_alert_channel"

    /** RemoteInput 结果键（[NumberCodeActionReceiver] 提取用） */
    const val KEY_NUMBER_CODE = "number_code_input"

    /**
     * 带 RemoteInput 直输 action 的引导/重输通知（F019 引导通知的 F020 升级形态）。
     * F019 首发引导与 WrongCode 重输共用：title/text 由调用方给（重输时带额度提示文案）。
     */
    fun postGuidanceWithRemoteInput(
        context: Context,
        rollcallId: String,
        courseHint: String?,
        title: String,
        text: String
    ) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "签到辅助提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "签到辅助：检测到签到但需用户操作时的提醒"
            }
        )
        val replyIntent = Intent(context, NumberCodeActionReceiver::class.java).apply {
            action = NumberCodeActionReceiver.ACTION_SUBMIT
            putExtra(NumberCodeActionReceiver.EXTRA_ROLLCALL_ID, rollcallId)
            putExtra(NumberCodeActionReceiver.EXTRA_COURSE_HINT, courseHint)
        }
        // FLAG_MUTABLE 必需（Android 12+ RemoteInput 回执要写回 results bundle）
        val replyPendingIntent = PendingIntent.getBroadcast(
            context,
            rollcallId.hashCode(),
            replyIntent,
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val remoteInput = androidx.core.app.RemoteInput.Builder(KEY_NUMBER_CODE)
            .setLabel("输入 4 位数字码")
            .build()
        val action = androidx.core.app.NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_edit, "输入数字码", replyPendingIntent
        )
            .addRemoteInput(remoteInput)
            .build()
        val contentIntent = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = androidx.core.app.NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(contentIntent)
            .addAction(action)
            .setAutoCancel(true)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching { nm.notify(CheckInGuidance.notificationIdFor(rollcallId), notification) }
            .onFailure { AppLogger.w(TAG, "[v151] 直输通知发送失败: ${it.message}") }
    }

    /** 代提交终态结果通知（Submitted/AlreadyClosed/Rejected/Network/SessionExpired 族；WrongCode 走重输通知） */
    fun postResult(
        context: Context,
        rollcallId: String,
        result: NumberCodeSubmitter.Result
    ) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "签到辅助提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "签到辅助：检测到签到但需用户操作时的提醒"
            }
        )
        val notification = androidx.core.app.NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(result.notificationTitle())
            .setContentText(result.notificationText())
            .setAutoCancel(true)
            .setStyle(
                androidx.core.app.NotificationCompat.BigTextStyle().bigText(result.notificationText())
            )
            .build()
        runCatching { nm.notify(CheckInGuidance.notificationIdFor(rollcallId), notification) }
            .onFailure { AppLogger.w(TAG, "[v151] 结果通知发送失败: ${it.message}") }
    }
}
