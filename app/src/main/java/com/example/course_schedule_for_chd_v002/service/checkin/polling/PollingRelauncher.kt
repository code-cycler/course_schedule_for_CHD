package com.example.course_schedule_for_chd_v002.service.checkin.polling

import android.content.Context
import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.service.checkin.TronClassExpiryAlerter
import com.example.course_schedule_for_chd_v002.util.AppLogger
import kotlinx.coroutines.flow.first

private const val TAG = "PollingRelaunch"

/**
 * [v178] 重连闭环（构建层 S3b「重连闭环」；契约层 §2.3「重连闭环」）。
 *
 * 连接页连接成功后调 [onReconnected]：自检通过且轮询开关开着，就立即拉起轮询服务、
 * 确认保活任务在排、重置「失效已提醒」。
 * 现状是重连后不恢复，要等最长 15 分钟的兜底任务。
 *
 * 两步都幂等：轮询服务已在运行时再拉起一次不会起第二个循环；保活任务的排程是覆盖式的。
 *
 * @param startService 拉起轮询服务的那一步，单测换成替身
 * @param scheduleKeepAlive 排保活任务的那一步，单测换成替身
 */
class PollingRelauncher(
    private val appContext: Context,
    private val prefs: UserPreferences,
    private val alerter: TronClassExpiryAlerter,
    private val startService: (Context) -> Unit = { PollingService.start(it) },
    private val scheduleKeepAlive: (Context) -> Unit = { PollingKeepAlive.schedule(it) },
    private val logger: (String) -> Unit = { AppLogger.i(TAG, it) },
) {

    /**
     * 连接页连接成功后调。
     * 自检没通过，或轮询开关没开，什么都不做
     */
    suspend fun onReconnected(selfTestPassed: Boolean) {
        if (!selfTestPassed) {
            logger("重连闭环：连接后的自检没通过，不拉起轮询")
            return
        }
        if (!prefs.pollingEnabled.first()) {
            logger("重连闭环：轮询开关没开，不拉起")
            return
        }
        startService(appContext)
        scheduleKeepAlive(appContext)
        alerter.reset()
        logger("重连闭环：已拉起轮询、确认保活任务在排、失效已提醒已重置")
    }
}
