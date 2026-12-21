package com.example.course_schedule_for_chd_v002.service.checkin

import android.content.Context
import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.util.AppLogger
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException

private const val TAG = "TronClassExpiry"

/**
 * [v178] 畅课登录态失效的提醒（构建层 S3b；契约层 §2.3「统一的失效提醒」第 4 条）。
 *
 * 「同一次失效只提醒一次」：偏好里记一个标记，发过就不再发。
 * 连接页连接成功、自动重连成功时重置，下一次失效才能再提醒。
 *
 * 课前预热与轮询主路径两条路都从这里发。两条路同时到时只发一次。
 * 提醒本身见 [CheckInGuidance.postSessionExpired]。
 *
 * @param post 发提醒的那一步，单测换成不碰系统通知的替身
 */
class TronClassExpiryAlerter(
    private val prefs: UserPreferences,
    private val post: (Context) -> Unit = { CheckInGuidance.postSessionExpired(it) },
    private val logger: (String) -> Unit = { AppLogger.i(TAG, it) },
) {

    private val mutex = Mutex()

    /**
     * 发失效提醒。这次失效已经提醒过就不发。
     * @return 这次有没有发
     */
    suspend fun notify(context: Context): Boolean = mutex.withLock {
        if (prefs.getTronClassExpiryNotifiedOnce()) {
            logger("这次失效已经提醒过，不重复")
            return false
        }
        try {
            post(context)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 没发出去就不置位：下次还有机会
            logger("失效提醒没发出去（${e.javaClass.simpleName}）")
            return false
        }
        prefs.saveTronClassExpiryNotified(true)
        logger("已发畅课登录失效提醒")
        true
    }

    /** 重置：连接成功或自动重连成功之后调 */
    suspend fun reset() {
        prefs.saveTronClassExpiryNotified(false)
    }
}
