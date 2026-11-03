package com.example.course_schedule_for_chd_v002.service.checkin.auto

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.course_schedule_for_chd_v002.R
import com.example.course_schedule_for_chd_v002.service.checkin.CheckInDeduper
import com.example.course_schedule_for_chd_v002.service.checkin.CheckInGuidance
import com.example.course_schedule_for_chd_v002.service.checkin.CheckInTriggerEvent
import com.example.course_schedule_for_chd_v002.service.checkin.CheckInTriggerSource
import com.example.course_schedule_for_chd_v002.service.checkin.historyOutcome
import com.example.course_schedule_for_chd_v002.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

/**
 * [v151] F3 RemoteInput 收码链（ADR-0013 决策 3）：通知直输 4 位码 → 校验 → 首次确认闸 →
 * 代提交 → 结果/重输通知。
 *
 * 额度保护（决策 4 硬约束）：[NumberCodeSubmitter] 单发不重试；WrongCode → 重输通知仍带
 * RemoteInput（重试永远是**用户显式再输**，引擎侧零自动重试）。
 *
 * 首次使用一次性风险确认（决策 5 = ADR-0010 决策 3 沿用）：未确认时发 full-screen intent
 * 通知拉起 [NumberConfirmActivity] 续传已输码（确认即提交，不多一步输码）；确认态落
 * DataStore 一次性生效。
 *
 * 提交经 [goAsync]（receiver 的 ~10s ANR 窗口内，submitter 单请求 8s 超时已留余量）。
 */
class NumberCodeActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_SUBMIT) return
        val rollcallId = intent.getStringExtra(EXTRA_ROLLCALL_ID)?.takeIf { it.isNotBlank() } ?: return
        val courseHint = intent.getStringExtra(EXTRA_COURSE_HINT)

        val raw = androidx.core.app.RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(NumberCodeNotifications.KEY_NUMBER_CODE)?.toString()
        val code = NumberCodeSubmitter.normalizeInput(raw)
        if (code == null) {
            // 格式不过（非 4 位数字）——不发请求不消耗额度，重输通知提示格式
            AppLogger.w(TAG, "[v151] 直输格式非法（${raw?.take(12) ?: "空"}）→ 重输提示，零请求")
            NumberCodeNotifications.postGuidanceWithRemoteInput(
                context, rollcallId, courseHint,
                "数字码格式需为 4 位数字",
                "刚收到的输入不是 4 位数字码，请重新输入（本次未提交，不消耗额度）"
            )
            return
        }

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val koin = GlobalContext.get()
                val prefs = koin.get<com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences>()
                if (!prefs.numberSubmitConfirmed.first()) {
                    // 首次使用：全屏确认通知（续传已输码，确认即提交——窗口 5 分钟不多一步输码）
                    AppLogger.i(TAG, "[v151] 首次代提交 → 风险确认闸（码已暂存，确认后自动提交）")
                    postConfirmRequest(context, rollcallId, code, courseHint)
                    return@launch
                }
                performSubmitAndNotify(context, rollcallId, code, courseHint)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val TAG = "NumberSubmit"
        const val ACTION_SUBMIT = "com.example.course_schedule_for_chd_v002.NUMBER_SUBMIT"
        const val EXTRA_ROLLCALL_ID = "number_submit_rollcall_id"
        const val EXTRA_COURSE_HINT = "number_submit_course_hint"
        const val EXTRA_NUMBER_CODE = "number_submit_code"

        /**
         * 执行代提交并分发结果通知（Receiver 已确认 / [NumberConfirmActivity] 确认后共用）。
         * 成功写会话去重（与自动链同 key——同签到已响应，防后续拍重引导）；全程留痕 TAG NumberSubmit。
         */
        suspend fun performSubmitAndNotify(
            context: Context,
            rollcallId: String,
            numberCode: String,
            courseHint: String?
        ) {
            val submitter = GlobalContext.get().get<NumberCodeSubmitter>()
            val result = submitter.submit(rollcallId, numberCode)
            AppLogger.i(TAG, "[v151] ManualSubmit rollcall=$rollcallId code=$numberCode ${result.logCode()}")
            // [v152] E3 白名单接线（L1 §5.2 写入点②；本文件唯一改动 = 此段纯增量 record，
            // 数字链行为零改动）：提交终态记 channel=RemoteInput，runCatching 隔离不阻断通知分发
            runCatching {
                GlobalContext.get().get<com.example.course_schedule_for_chd_v002.data.repository.CheckInHistoryRepository>()
                    .record(
                        com.example.course_schedule_for_chd_v002.data.repository.CheckInHistoryEvent(
                            rollcallId = rollcallId,
                            kind = com.example.course_schedule_for_chd_v002.service.checkin.polling.RollcallKind.NUMBER,
                            outcome = result.historyOutcome(),
                            channel = com.example.course_schedule_for_chd_v002.data.repository.CheckInChannel.REMOTE_INPUT,
                            sourceRaw = "number",
                            courseHint = courseHint,
                            errorCode = (result as? NumberCodeSubmitter.Result.Rejected)?.code
                        )
                    )
            }.onFailure {
                AppLogger.w(TAG, "[v152] 历史写入失败（纯留痕）: ${it.message}")
            }
            when (result) {
                is NumberCodeSubmitter.Result.Submitted ->
                    CheckInDeduper.markSession(
                        CheckInTriggerEvent(
                            source = CheckInTriggerSource.Manual,
                            courseHint = courseHint,
                            checkInId = rollcallId
                        )
                    )
                // 额度保护：重输通知（仍带 RemoteInput）+ 额度提示——绝不自动重试（ADR-0013 决策 4）
                is NumberCodeSubmitter.Result.WrongCode ->
                    NumberCodeNotifications.postGuidanceWithRemoteInput(
                        context, rollcallId, courseHint,
                        "数字码不正确，请重输",
                        result.notificationText()
                    )
                else -> Unit
            }
            if (result !is NumberCodeSubmitter.Result.WrongCode) {
                NumberCodeNotifications.postResult(context, rollcallId, result)
            }
        }

        /** 首次使用风险确认通知：full-screen intent 拉起 [NumberConfirmActivity]（contentIntent 同兜底） */
        private fun postConfirmRequest(
            context: Context,
            rollcallId: String,
            numberCode: String,
            courseHint: String?
        ) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(
                    CheckInGuidance.FULLSCREEN_CHANNEL_ID,
                    "签到强提醒（全屏）",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply { description = "检测到签到且无法自动完成时的全屏强提醒" }
            )
            val confirmIntent = NumberConfirmActivity.intent(context, rollcallId, numberCode, courseHint)
            val fullScreenIntent = PendingIntent.getActivity(
                context, rollcallId.hashCode(), confirmIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val notification = androidx.core.app.NotificationCompat.Builder(
                context, CheckInGuidance.FULLSCREEN_CHANNEL_ID
            )
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("首次数字码代提交，请确认")
                .setContentText("点开确认风险后自动提交刚才输入的数字码")
                .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
                .setCategory(androidx.core.app.NotificationCompat.CATEGORY_ALARM)
                .setFullScreenIntent(fullScreenIntent, true)
                .setContentIntent(fullScreenIntent)
                .setAutoCancel(true)
                .build()
            runCatching { nm.notify(CheckInGuidance.notificationIdFor(rollcallId), notification) }
        }
    }
}

/** [v151] 结果短码（日志留痕用，文案族见 notificationTitle/notificationText） */
fun NumberCodeSubmitter.Result.logCode(): String = when (this) {
    is NumberCodeSubmitter.Result.Submitted -> "SUBMITTED"
    is NumberCodeSubmitter.Result.WrongCode -> "WRONG_NUMBER_CODE（额度-1，等用户重输）"
    is NumberCodeSubmitter.Result.AlreadyClosed -> "ALREADY_CLOSED"
    is NumberCodeSubmitter.Result.Rejected -> "REJECTED($code)"
    is NumberCodeSubmitter.Result.Network -> "NET(${message.take(40)})"
    is NumberCodeSubmitter.Result.SessionExpired -> "SESSION_EXPIRED"
}
