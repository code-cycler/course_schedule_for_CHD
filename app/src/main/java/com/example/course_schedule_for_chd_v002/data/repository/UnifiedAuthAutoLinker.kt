package com.example.course_schedule_for_chd_v002.data.repository

import com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TronClassReconnector
import com.example.course_schedule_for_chd_v002.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/**
 * [v202] 保存统一认证账密后的后台联动器。
 *
 * 使用应用级协程范围发起任务，避免登录页保存后立刻返回导致协程被取消。
 * 畅课与教务共用同一套学校统一认证账号：账密校验通过后顺手自动连接畅课；
 * 连接失败只记分类日志，不影响已保存的账号和课表，也不弹报错打断用户。
 */
class UnifiedAuthAutoLinker(
    private val reconnectTronClass: suspend () -> TronClassReconnector.Outcome,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val logger: (String) -> Unit = { AppLogger.i(TAG, it) }
) {

    /**
     * 在保存统一认证账密成功后调用。
     * @param onScheduleRefreshNeeded 可选的课表刷新回调（如从设置页开启时立即触发一次课表检查）
     */
    fun onCredentialsSaved(onScheduleRefreshNeeded: (() -> Unit)? = null) {
        onScheduleRefreshNeeded?.invoke()
        scope.launch {
            try {
                when (val outcome = reconnectTronClass()) {
                    TronClassReconnector.Outcome.Success ->
                        logger("统一认证账密保存后已自动连接畅课")
                    is TronClassReconnector.Outcome.Failed ->
                        logger("统一认证账密保存后自动连接畅课未完成：${outcome.reason.wire}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger("统一认证账密保存后自动连接畅课出错（${e.javaClass.simpleName}）")
            }
        }
    }

    companion object {
        private const val TAG = "UnifiedAuthAutoLinker"
    }
}
