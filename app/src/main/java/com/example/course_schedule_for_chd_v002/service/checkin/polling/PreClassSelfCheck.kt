package com.example.course_schedule_for_chd_v002.service.checkin.polling

import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore
import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore.PrecheckResult
import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore.Reason
import com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TronClassReconnector
import com.example.course_schedule_for_chd_v002.util.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "PreClassSelfCheck"

/**
 * [v178] 课前预热先自检（构建层 S3b「课前预热先自检」；契约层 §2.3「触发二：课前预热」）。
 *
 * 保活任务在原本要拉起轮询的分支里（窗内，或课前 10 分钟内）调一次 [run]，按返回的决定办：
 *
 * | 情况 | [Decision] | 留痕（来源 precheck） |
 * |---|---|---|
 * | 正常，或发现了签到 | 拉起轮询 | ok |
 * | 没网（含域名解析失败），或自检超时 | 拉起轮询，只留痕不提醒 | offline + network |
 * | 响应结构不认识 | 拉起轮询（轮询每拍会再试） | other_error + unknown |
 * | 失效，自动重连成功 | 拉起轮询 | expired |
 * | 失效，自动重连失败 | 不拉起，发失效提醒 | expired |
 * | 畅课域名没配置，也查不到 | 不拉起，发失效提醒，让用户手输 | other_error + not_configured |
 *
 * 网络类错误一律算没网，不算失效。没存凭据的情况由调用方先跳过，这里不处理。
 *
 * 日志只记分类，不记凭据与响应。
 *
 * @param pollOnce 发一次自检请求。平时复用单次轮询
 * @param lookupBaseUrl 自动查学校域名，查不到返回空
 */
class PreClassSelfCheck(
    private val prefs: UserPreferences,
    private val pollOnce: suspend () -> TronClassPollResult,
    private val lookupBaseUrl: suspend () -> String?,
    private val reconnector: TronClassReconnector,
    private val traceStore: SyncTraceStore,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val logger: (String) -> Unit = { AppLogger.i(TAG, it) },
) {

    /** 自检之后怎么办 */
    sealed interface Decision {
        /** 照旧拉起轮询 */
        data object StartPolling : Decision

        /** 不拉起轮询，发失效提醒 */
        data object Remind : Decision
    }

    /** 跑一次自检，返回决定 */
    suspend fun run(): Decision {
        val startedAt = System.nanoTime()
        suspend fun trace(outcome: PrecheckResult, reason: Reason) {
            val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
            withContext(ioDispatcher) { traceStore.record(SyncTraceStore.Entry.Precheck(outcome, reason, elapsedMs)) }
        }

        // 1. 畅课域名：没配置就自动查学校域名。查不到不算没网，要提醒用户手输
        if (prefs.tronClassBaseUrl.first().isNullOrBlank()) {
            val lookedUp = withContext(ioDispatcher) {
                try {
                    lookupBaseUrl()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger("课前自检：查畅课域名没成功（${e.javaClass.simpleName}）")
                    null
                }
            }?.trim()?.trimEnd('/')
            if (lookedUp.isNullOrBlank()) {
                logger("课前自检：畅课域名没配置，也查不到，提醒重新连接")
                trace(PrecheckResult.OTHER_ERROR, Reason.NOT_CONFIGURED)
                return Decision.Remind
            }
            prefs.saveTronClassBaseUrl(lookedUp)
            logger("课前自检：查到畅课域名，已存下")
        }

        // 2. 自检：复用单次轮询，预算 [SELF_CHECK_BUDGET_MS]。超时算没网
        val result = withTimeoutOrNull(SELF_CHECK_BUDGET_MS) {
            withContext(ioDispatcher) {
                try {
                    pollOnce()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    TronClassPollResult.NetworkError(e.javaClass.simpleName)
                }
            }
        }
        return when (result) {
            null -> {
                logger("课前自检：超时，按没网算")
                trace(PrecheckResult.OFFLINE, Reason.NETWORK)
                Decision.StartPolling
            }
            is TronClassPollResult.NoActiveCheckIn, is TronClassPollResult.FoundCheckIn -> {
                logger("课前自检：正常")
                trace(PrecheckResult.OK, Reason.NONE)
                Decision.StartPolling
            }
            is TronClassPollResult.NetworkError -> {
                logger("课前自检：没网")
                trace(PrecheckResult.OFFLINE, Reason.NETWORK)
                Decision.StartPolling
            }
            is TronClassPollResult.ParseError -> {
                logger("课前自检：响应结构不认识")
                trace(PrecheckResult.OTHER_ERROR, Reason.UNKNOWN)
                Decision.StartPolling
            }
            is TronClassPollResult.SessionExpired -> {
                trace(PrecheckResult.EXPIRED, Reason.NONE)
                when (val reconnected = reconnector.reconnect()) {
                    TronClassReconnector.Outcome.Success -> {
                        logger("课前自检：失效，自动重连成功，照旧拉起轮询")
                        Decision.StartPolling
                    }
                    is TronClassReconnector.Outcome.Failed -> {
                        logger("课前自检：失效，自动重连没成功（${reconnected.reason.wire}），不拉起轮询，提醒")
                        Decision.Remind
                    }
                }
            }
        }
    }

    companion object {
        /** 自检预算（构建层：15 秒）。发不出去或等太久都按没网算，轮询照旧拉起 */
        const val SELF_CHECK_BUDGET_MS = 15_000L
    }
}
