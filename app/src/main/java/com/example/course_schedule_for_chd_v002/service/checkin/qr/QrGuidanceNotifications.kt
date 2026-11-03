package com.example.course_schedule_for_chd_v002.service.checkin.qr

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
 * [v152] E3 二维码引导通知（L1 §4）：PollingService 收到 Skipped.QrDetected 后发。
 *
 * 纪律（与 [com.example.course_schedule_for_chd_v002.service.checkin.auto.NumberCodeNotifications]
 * 同构）：
 * - 渠道沿用老渠道 checkin_assist_alert_channel（IMPORTANCE_HIGH 已存活）——**不开新 HIGH
 *   渠道**（荣耀坑速查 2：MagicOS 把新建 HIGH 渠道 importance 4 降 3，静默失效）；
 * - 通知 id = [CheckInGuidance.notificationIdFor]（同签到覆盖不叠加，与全屏/结果通知共键）；
 * - contentIntent 深链 QrSubmitScreen（extras 模式拉起 MainActivity，onCreate 一次性读
 *   extras 后首帧导航 qr_submit 路由——对齐现有「Intent(context, MainActivity)」拉起范式，
 *   不引入 URI deep link 新机制）。
 */
object QrGuidanceNotifications {

    private const val TAG = "QrGuidanceNotif"
    private const val CHANNEL_ID = "checkin_assist_alert_channel"

    /** 引导通知标题（纯函数可测）：「检测到二维码签到」+ courseHint（L1 §4 文案契约） */
    fun guidanceTitle(courseHint: String?): String =
        "检测到二维码签到" + (courseHint?.takeIf { it.isNotBlank() }?.let { "：$it" } ?: "")

    /** 引导通知正文（L1 §4 文案契约原句） */
    const val GUIDANCE_TEXT = "点开拍码/粘贴二维码内容，App 代提交"

    /**
     * 深链 Intent（extras 模式）：PendingIntent.getActivity 拉起 MainActivity，
     * onCreate 读 [MainActivity.EXTRA_QR_ROLLCALL_ID]/[MainActivity.EXTRA_QR_COURSE_HINT]
     * 后导航 qr_submit 路由。
     */
    fun deepLinkIntent(context: Context, rollcallId: String, courseHint: String?): Intent =
        Intent(context, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_QR_ROLLCALL_ID, rollcallId)
            putExtra(MainActivity.EXTRA_QR_COURSE_HINT, courseHint)
        }

    /** 发一条拍码引导通知（无通知权限时静默失败，同 CheckInGuidance 纪律） */
    fun postGuidance(context: Context, rollcallId: String, courseHint: String?) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "签到辅助提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "签到辅助：检测到签到但需用户操作时的提醒"
            }
        )
        val contentIntent = PendingIntent.getActivity(
            context,
            rollcallId.hashCode(),
            deepLinkIntent(context, rollcallId, courseHint),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = androidx.core.app.NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(guidanceTitle(courseHint))
            .setContentText(GUIDANCE_TEXT)
            .setStyle(
                androidx.core.app.NotificationCompat.BigTextStyle().bigText(GUIDANCE_TEXT)
            )
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching { nm.notify(CheckInGuidance.notificationIdFor(rollcallId), notification) }
            .onFailure { AppLogger.w(TAG, "[v152] 二维码引导通知发送失败: ${it.message}") }
    }
}
