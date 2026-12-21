package com.example.course_schedule_for_chd_v002.service.checkin

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.course_schedule_for_chd_v002.MainActivity
import com.example.course_schedule_for_chd_v002.R
import com.example.course_schedule_for_chd_v002.util.AppLogger

/**
 * [v135] 签到辅助引导通知（NLS 与轮询通道共用）
 *
 * 触发管线在后台命中签到（AppInBackground）或需要用户操作时，不能拉起 location
 * 型前台服务，只能发普通通知把用户引回 App。渠道与通知 id 沿用 v114 起通知监听
 * 服务使用的 checkin_assist_alert_channel / 0x1142，升级后不会重复建渠道。
 *
 * [v140] C5 全屏强通知（L1 §2.8）：
 * - [postFullScreen]：full-screen intent 全屏强通知（畅课通知走荣耀 LOW 渠道息屏无声，
 *   全屏升级是触达保底）；渠道授权被拒/被系统降级时**自动回退 [post] 横幅（不静默）**；
 * - 通知 id 绑 rollcallId（grill Q8：同一 rollcall 的全屏/结果通知天然覆盖不叠加，
 *   防迟到畅课通知在 2 分钟去重窗过后重复弹全屏误导）。
 *
 * [v178] 目标页参数（构建层 S3b；契约层 §2.3「统一的失效提醒」）：横幅与全屏两个函数各带一个可选的目标页，
 * 做法照搬二维码通知——主界面的意图里带参数，第一帧跳过去。不带就是原样打开主界面。
 * 畅课登录失效提醒走 [postSessionExpired]。
 */
object CheckInGuidance {

    private const val TAG = "CheckInGuidance"
    private const val CHANNEL_ID = "checkin_assist_alert_channel"
    private const val NOTIFICATION_ID = 0x1142

    // [v140] C5 全屏渠道（IMPORTANCE_HIGH + fullScreenIntent）
    const val FULLSCREEN_CHANNEL_ID = "checkin_assist_fullscreen_channel"
    private const val FULLSCREEN_NOTIFICATION_BASE = 0x1200

    /**
     * 发一条引导用户打开 App 的提醒通知（无通知权限时静默失败，不抛出）
     * @param targetScreen [v178] 点开后要去的页（[MainActivity.TARGET_TRONCLASS_CONNECT] 等）；空就是只打开主界面
     */
    fun post(
        context: Context,
        title: String,
        text: String,
        notificationId: Int = NOTIFICATION_ID,
        targetScreen: String? = null
    ) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "签到辅助提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "签到辅助：检测到签到但需用户操作时的提醒"
            }
        )
        val contentIntent = PendingIntent.getActivity(
            context,
            // [v178] 带目标页的用目标页做请求码：同码的意图对象会被共用，附件会被后发的覆盖
            targetScreen?.hashCode() ?: 0,
            MainActivity.targetIntent(context, targetScreen),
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
        runCatching { nm.notify(notificationId, notification) }
            .onFailure { AppLogger.w(TAG, "[v135] 引导通知发送失败: ${it.message}") }
    }

    /**
     * [v140] C5 全屏强通知（L1 §2.8）。rollcallId 非空时通知 id 绑其稳定哈希（同签到覆盖）。
     *
     * 降级检测（假设 G，A5' 三步验证的页内前置）：
     * ① Android 14+ 用户撤销渠道授权（canUseFullScreenIntent=false）；
     * ② channel importance 被系统/用户降级到 HIGH 以下（fullScreenIntent 不再全屏展示）。
     * 任一命中 → 回退 [post] 横幅并留痕（不静默）；真机确认降级路径后 UI 引导进警示条。
     *
     * [v178] 加两个可选参数：[targetScreen] 点开后要去的页；[notificationId] 不按签到号算、用调用方给的
     * （默认仍按签到号算，老调用方不用改）。
     */
    fun postFullScreen(
        context: Context,
        title: String,
        text: String,
        rollcallId: String? = null,
        notificationId: Int = notificationIdFor(rollcallId),
        targetScreen: String? = null
    ) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(
                FULLSCREEN_CHANNEL_ID,
                "签到强提醒（全屏）",
                NotificationManager.IMPORTANCE_HIGH
            ).apply { description = "检测到签到且无法自动完成时的全屏强提醒" }
        )

        // 降级检测①：Android 14+ 渠道授权被撤销
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            !nm.canUseFullScreenIntent()
        ) {
            AppLogger.w(TAG, "[v140] 全屏降级(渠道授权被拒)→回退横幅 rollcall=$rollcallId")
            post(context, title, text, notificationId, targetScreen)
            return
        }
        // 降级检测②：channel importance 被降（创建后用户/系统改过；重查拿到的即当前生效值）
        val effective = nm.getNotificationChannel(FULLSCREEN_CHANNEL_ID)
        if (effective != null && effective.importance < NotificationManager.IMPORTANCE_HIGH) {
            AppLogger.w(TAG, "[v140] 全屏降级(importance=${effective.importance})→回退横幅 rollcall=$rollcallId")
            post(context, title, text, notificationId, targetScreen)
            return
        }

        val fullScreenIntent = PendingIntent.getActivity(
            context,
            // [v178] 请求码：带签到号用签到号，带目标页用目标页，都不带沿用 1（与原来相同）
            when {
                rollcallId != null -> rollcallId.hashCode()
                targetScreen != null -> targetScreen.hashCode()
                else -> 1
            },
            FullScreenAlertActivity.intent(context, title, text, targetScreen),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val contentIntent = PendingIntent.getActivity(
            context,
            targetScreen?.hashCode() ?: 0,
            MainActivity.targetIntent(context, targetScreen),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = androidx.core.app.NotificationCompat.Builder(context, FULLSCREEN_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
            .setCategory(androidx.core.app.NotificationCompat.CATEGORY_ALARM)
            .setFullScreenIntent(fullScreenIntent, true)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(notificationId, notification) }
            .onFailure {
                AppLogger.w(TAG, "[v140] 全屏通知发送失败→回退横幅: ${it.message}")
                post(context, title, text, notificationId, targetScreen)
            }
    }

    // ================ [v178] 畅课登录失效提醒（构建层 S3b；契约层 §2.3） ================

    /** 失效提醒的文案。契约层给的整句拆成标题与正文 */
    const val SESSION_EXPIRED_TITLE = "畅课登录已失效"
    const val SESSION_EXPIRED_TEXT = "自动签到已暂停，点此重新连接"

    /** 失效提醒专用的通知号：不与签到的引导、全屏提醒互相覆盖。重复提醒之间互相覆盖 */
    private const val SESSION_EXPIRED_NOTIFICATION_ID = 0x1143

    /**
     * 畅课登录失效提醒：走现有的全屏强提醒，渠道被降级时自动回横幅。
     * 点通知正文，或全屏页的「进 App 手动处理」，都直达畅课连接页。
     * 「同一次失效只提醒一次」不在这里管，见 TronClassExpiryAlerter
     */
    fun postSessionExpired(context: Context, targetScreen: String = MainActivity.TARGET_TRONCLASS_CONNECT) {
        postFullScreen(
            context,
            SESSION_EXPIRED_TITLE,
            SESSION_EXPIRED_TEXT,
            notificationId = SESSION_EXPIRED_NOTIFICATION_ID,
            targetScreen = targetScreen
        )
    }

    /** [v140] 通知 id 绑 rollcallId（同签到覆盖不叠加）；null 用基线 id。Submitted 结果通知共用 */
    fun notificationIdFor(rollcallId: String?): Int =
        rollcallId?.let { FULLSCREEN_NOTIFICATION_BASE + (it.hashCode() and 0xFFFF) }
            ?: FULLSCREEN_NOTIFICATION_BASE
}
