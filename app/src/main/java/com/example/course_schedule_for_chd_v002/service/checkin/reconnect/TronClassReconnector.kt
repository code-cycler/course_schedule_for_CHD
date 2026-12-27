package com.example.course_schedule_for_chd_v002.service.checkin.reconnect

import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore
import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore.Reason
import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore.ReconnectResult
import com.example.course_schedule_for_chd_v002.data.repository.ReloginOutcome
import com.example.course_schedule_for_chd_v002.data.repository.SuspendReason
import com.example.course_schedule_for_chd_v002.service.checkin.TronClassExpiryAlerter
import com.example.course_schedule_for_chd_v002.service.checkin.polling.TronClassPollResult
import com.example.course_schedule_for_chd_v002.util.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "TronClassReconnect"

/**
 * [v178] 自动重连的入口，S3b 的两处调用点（课前自检、轮询主路径）按成功与失败分流。
 * [v180] 换成真实现（构建层 S3c「执行器」「接线」；契约层 §2.7）。
 *
 * 应用级的单例：自带协程范围、一把锁做单飞、总超时 [TOTAL_TIMEOUT_MS]。与轮询服务的循环逻辑分开。
 *
 * 一次重连做的事：
 * 1. 先判有网。没网不发请求，直接返回「没网」。
 * 2. 畅课域名没配置就后台自动查一次学校域名，查不到判失败。
 * 3. 握着重登那把锁走一趟换票链。链路在跑时不另起重登。
 * 4. 停在统一认证的登录页，说明教务登录态也过期了：先放锁，调静默重登；成功就再握锁重走一趟。
 *    静默重登处于挂起、冷却，或没存密码，判「教务登录态不可恢复」。
 * 5. 拿到凭据先存下，再用单次轮询自检。「正常」或「发现签到」才算成功。
 * 6. 记一条留痕。成功时重置「失效已提醒」、通知调用方弹吐司。失败就结束，不自动重排。
 *
 * 两个发起方同时来时只跑一次：后到的等前一个的结果。
 *
 * 日志只记结果分类与耗时。凭据、地址、响应都不记。
 *
 * @param client 换一次票。平时是换票客户端，单测换成假的
 * @param relogin 对静默重登的两个用法：握锁、重登
 * @param lookupBaseUrl 自动查学校域名，查不到返回空
 * @param pollOnce 单次轮询，自检用
 * @param network 有没有网
 * @param onReconnected 重连成功之后调，用来弹吐司。可能不在主线程，吐司请自己切主线程
 * @param scope 跑重连的协程范围。单测换成测试范围
 */
class TronClassReconnector(
    private val client: TicketExchange,
    private val relogin: ReloginGate,
    private val prefs: UserPreferences,
    private val lookupBaseUrl: suspend () -> String?,
    private val pollOnce: suspend () -> TronClassPollResult,
    private val traceStore: SyncTraceStore,
    private val alerter: TronClassExpiryAlerter,
    private val network: NetworkGate,
    private val onReconnected: () -> Unit = {},
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val logger: (String) -> Unit = { AppLogger.i(TAG, it) },
) {

    /** 一次重连的结果。[reason] 是没成功的分类，与留痕的结果同一套词 */
    sealed interface Outcome {
        data object Success : Outcome
        data class Failed(val reason: ReconnectResult) : Outcome
    }

    /** 进行中的那一次。单飞：后来的调用方直接等它 */
    private var inFlight: Deferred<Outcome>? = null
    private val mutex = Mutex()

    /**
     * 试着重连一次，跑到结束才返回。
     * 已有一次在进行中，就等那一次的结果，不另起
     */
    suspend fun reconnect(): Outcome {
        val attempt = mutex.withLock {
            inFlight ?: scope.async {
                try {
                    run()
                } finally {
                    mutex.withLock { inFlight = null }
                }
            }.also { inFlight = it }
        }
        return attempt.await()
    }

    /** 总超时包住全程。超时也算一次结果，照常留痕 */
    private suspend fun run(): Outcome {
        val startedAt = System.nanoTime()
        return withTimeoutOrNull(TOTAL_TIMEOUT_MS) { attempt(startedAt) }
            ?: finish(ReconnectResult.CHAIN_TIMEOUT, Reason.UNKNOWN, startedAt)
    }

    private suspend fun attempt(startedAt: Long): Outcome {
        if (!network.isOnline()) {
            logger("没网，不发请求")
            return finish(ReconnectResult.OFFLINE, Reason.NETWORK, startedAt)
        }

        // 域名兜底：已存的畅课域名为空，后台先自动查一次学校域名。查不到判失败，走提醒，由用户手输
        if (prefs.tronClassBaseUrl.first().isNullOrBlank()) {
            val lookedUp = withContext(ioDispatcher) {
                try {
                    lookupBaseUrl()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger("查畅课域名没成功（${e.javaClass.simpleName}）")
                    null
                }
            }?.trim()?.trimEnd('/')
            if (lookedUp.isNullOrBlank()) {
                logger("畅课域名没配置，也查不到")
                return finish(ReconnectResult.CHAIN_FAILED, Reason.NOT_CONFIGURED, startedAt)
            }
            prefs.saveTronClassBaseUrl(lookedUp)
        }

        var result = exchange()
        if (result.outcome == TronClassTicketClient.Outcome.CasLoginPage) {
            // 停在统一认证的登录页：教务登录态也过期了。串联静默重登。
            // 重登那把锁不可重入：上一趟链路已经放锁了，这里才调得到；调用方取消时不会卡在锁上
            logger("走到统一认证登录页，先静默重登再重走一遍")
            when (val relogged = relogin.ensureLoggedIn()) {
                is ReloginOutcome.Success -> result = exchange()
                ReloginOutcome.Network ->
                    return finish(ReconnectResult.OFFLINE, Reason.NETWORK, startedAt)
                ReloginOutcome.NotConfigured ->
                    return finish(ReconnectResult.CAS_UNRECOVERABLE, Reason.NOT_CONFIGURED, startedAt)
                is ReloginOutcome.Cooling ->
                    return finish(ReconnectResult.CAS_UNRECOVERABLE, Reason.COOLING, startedAt)
                is ReloginOutcome.Suspended ->
                    return finish(ReconnectResult.CAS_UNRECOVERABLE, relogged.reason.toReason(), startedAt)
                ReloginOutcome.Unknown ->
                    return finish(ReconnectResult.CAS_UNRECOVERABLE, Reason.UNKNOWN, startedAt)
            }
        }

        return when (result.outcome) {
            TronClassTicketClient.Outcome.Success -> selfCheck(result.tronCookies, startedAt)
            // 重登成功之后还停在登录页：新登录态统一认证也不认
            TronClassTicketClient.Outcome.CasLoginPage ->
                finish(ReconnectResult.CAS_UNRECOVERABLE, Reason.UNKNOWN, startedAt)
            TronClassTicketClient.Outcome.Offline ->
                finish(ReconnectResult.OFFLINE, Reason.NETWORK, startedAt)
            TronClassTicketClient.Outcome.ChainFailed, TronClassTicketClient.Outcome.NotConfigured ->
                finish(ReconnectResult.CHAIN_FAILED, Reason.UNKNOWN, startedAt)
        }
    }

    /** 一趟链路，握着重登那把锁：链路在跑时不另起重登；重登在跑时这里等它 */
    private suspend fun exchange(): TronClassTicketClient.Result = relogin.exclusive { client.exchange() }

    /**
     * 成功的判定：把凭据存下，用单次轮询验一次。「正常」或「发现签到」才算成功
     * 存下的格式与连接页相同：畅课域的登录态拼成 Cookie 请求头。轮询器每拍重新读凭据，不用另外通知
     */
    private suspend fun selfCheck(cookies: String?, startedAt: Long): Outcome {
        if (cookies.isNullOrBlank()) return finish(ReconnectResult.SELF_CHECK_FAILED, Reason.UNKNOWN, startedAt)
        try {
            prefs.saveTronClassConnection(cookies, prefs.tronClassBaseUrl.first().orEmpty())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger("畅课登录态未能安全保存（${e.javaClass.simpleName}）")
            return finish(ReconnectResult.SELF_CHECK_FAILED, Reason.UNKNOWN, startedAt)
        }
        val check = try {
            pollOnce()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            TronClassPollResult.NetworkError(e.javaClass.simpleName)
        }
        val passed = check is TronClassPollResult.NoActiveCheckIn || check is TronClassPollResult.FoundCheckIn
        return if (passed) {
            finish(ReconnectResult.OK, Reason.NONE, startedAt)
        } else {
            logger("自检没过（${check.category()}）")
            finish(ReconnectResult.SELF_CHECK_FAILED, Reason.UNKNOWN, startedAt)
        }
    }

    /** 收尾：留痕、日志；成功时重置「失效已提醒」并通知调用方 */
    private suspend fun finish(result: ReconnectResult, reason: Reason, startedAt: Long): Outcome {
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
        withContext(ioDispatcher) { traceStore.record(SyncTraceStore.Entry.Reconnect(result, reason, elapsedMs)) }
        logger("自动重连结束：结果=${result.wire}，耗时${elapsedMs}毫秒")
        if (result == ReconnectResult.OK) {
            alerter.reset()
            onReconnected()
            return Outcome.Success
        }
        return Outcome.Failed(result)
    }

    /** 自检结果的分类名。只取类别，不带报错文字：报错文字里可能有地址 */
    private fun TronClassPollResult.category(): String = when (this) {
        is TronClassPollResult.NoActiveCheckIn -> "NO_ACTIVE"
        is TronClassPollResult.FoundCheckIn -> "FOUND"
        is TronClassPollResult.SessionExpired -> "SESSION_EXPIRED"
        is TronClassPollResult.NetworkError -> "NET_ERR"
        is TronClassPollResult.ParseError -> "PARSE_ERR"
    }

    private fun SuspendReason?.toReason(): Reason = when (this) {
        SuspendReason.CAPTCHA_REQUIRED -> Reason.CAPTCHA_REQUIRED
        SuspendReason.WRONG_PASSWORD -> Reason.WRONG_PASSWORD
        SuspendReason.PAGE_CHANGED -> Reason.PAGE_CHANGED
        null -> Reason.SUSPENDED
    }

    companion object {
        /** 整条链路的总超时上限（契约层 §2.7：不超过 60 秒） */
        const val TOTAL_TIMEOUT_MS = 60_000L

        /** 重连成功时吐司的文案 */
        const val TOAST_TEXT = "畅课已自动连接"
    }
}
