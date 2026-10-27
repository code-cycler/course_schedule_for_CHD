package com.example.course_schedule_for_chd_v002.service.checkin

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.example.course_schedule_for_chd_v002.MainActivity
import com.example.course_schedule_for_chd_v002.R
import com.example.course_schedule_for_chd_v002.util.AppLogger

/**
 * [v135] 签到辅助引导通知（NLS 与轮询通道共用）
 *
 * 触发管线在后台命中签到（AppInBackground）或需要用户操作时，不能拉起 location
 * 型前台服务，只能发普通通知把用户引回 App。渠道与通知 id 沿用 v114 起通知监听
 * 服务使用的 checkin_assist_alert_channel / 0x1142，升级后不会重复建渠道。
 */
object CheckInGuidance {

    private const val TAG = "CheckInGuidance"
    private const val CHANNEL_ID = "checkin_assist_alert_channel"
    private const val NOTIFICATION_ID = 0x1142

    /** 发一条引导用户打开 App 的提醒通知（无通知权限时静默失败，不抛出） */
    fun post(context: Context, title: String, text: String) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "签到辅助提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "签到辅助：检测到签到但需用户操作时的提醒"
            }
        )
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
            .setAutoCancel(true)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching { nm.notify(NOTIFICATION_ID, notification) }
            .onFailure { AppLogger.w(TAG, "[v135] 引导通知发送失败: ${it.message}") }
    }
}
