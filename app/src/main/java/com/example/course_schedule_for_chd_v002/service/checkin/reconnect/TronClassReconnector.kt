package com.example.course_schedule_for_chd_v002.service.checkin.reconnect

import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore.ReconnectResult
import com.example.course_schedule_for_chd_v002.util.AppLogger

private const val TAG = "TronClassReconnect"

/**
 * [v178] 自动重连的入口。调用点在构建层 S3b 接上：课前自检与轮询主路径判定失效时先调它，按结果分流。
 *
 * **现在是占位**：不联网，直接返回失败。效果等同「失效后直接提醒」。
 * 构建层 S3c 把这里换成真实现（换票链、串联静默重登、总超时等见契约层 §2.7），调用点不用再改。
 */
class TronClassReconnector(
    private val logger: (String) -> Unit = { AppLogger.i(TAG, it) },
) {

    /** 一次重连的结果。[reason] 是没成功的分类，与留痕的原因档同一套词 */
    sealed interface Outcome {
        data object Success : Outcome
        data class Failed(val reason: ReconnectResult) : Outcome
    }

    /**
     * 试着重连一次，跑到结束才返回。
     * 占位：记一行日志，按失败算
     */
    suspend fun reconnect(): Outcome {
        logger("自动重连还是占位（构建层 S3c 接上），按失败算")
        return Outcome.Failed(ReconnectResult.CHAIN_FAILED)
    }
}
