package com.example.course_schedule_for_chd_v002.service.checkin

import com.example.course_schedule_for_chd_v002.data.repository.CheckInHistoryEvent
import com.example.course_schedule_for_chd_v002.data.repository.CheckInHistoryRepository
import com.example.course_schedule_for_chd_v002.service.checkin.auto.AutoCheckInResult
import com.example.course_schedule_for_chd_v002.service.checkin.auto.NumberCodeSubmitter
import com.example.course_schedule_for_chd_v002.service.checkin.qr.QrCodeSubmitter

/**
 * [v152] E3 历史写入接线件（L1 §5.2 四处写入点的终态短码映射单源）。
 *
 * outcome = 终态短码闭集（L1 §5.1：SUBMITTED / SKIP_NUMBER_DETECTED / SKIP_QR_DETECTED /
 * QR_EXPIRED / …）——不带参数后缀（区别于日志留痕用的 code()/logCode()，那些带
 * 「(loc=… basis=…)」等括号内容，进历史列会破坏闭集检索语义）。
 *
 * 通道语义（CheckInChannel 闭集）：
 * - Auto = 自动链终态（Submitted/Failed/非引导 Skipped）；
 * - Guidance = 引导检出（NumberDetected / QrDetected——检测到了、待用户上手）；
 * - Manual = QrSubmitScreen 代提交终态；
 * - RemoteInput = 数字通知直输链提交终态（NumberCodeActionReceiver）。
 *
 * 三链检出族（QrDetected/NumberDetected）只记 Guidance 一行（不双写 Auto）：检出与引导
 * 通知是同一物理事件，outcome 短码本身已携带链路终态信息，双行会在历史卡片重复计数。
 */

/** 自动链终态 → 历史短码（PollingService 分发处接线用） */
fun AutoCheckInResult.historyOutcome(): String = when (this) {
    is AutoCheckInResult.Submitted -> "SUBMITTED"
    is AutoCheckInResult.Skipped.SwitchOff -> "SKIP_SWITCH_OFF"
    is AutoCheckInResult.Skipped.BeaconNotSupported -> "SKIP_BEACON"
    is AutoCheckInResult.Skipped.NoLocation -> "SKIP_NO_LOCATION"
    is AutoCheckInResult.Skipped.DebouncedBySession -> "SKIP_DEBOUNCED"
    is AutoCheckInResult.Skipped.AmbiguousLocation -> "SKIP_AMBIGUOUS"
    is AutoCheckInResult.Skipped.NumberDetected -> "SKIP_NUMBER_DETECTED"
    is AutoCheckInResult.Skipped.QrDetected -> "SKIP_QR_DETECTED"
    is AutoCheckInResult.Failed.OutOfScope -> "FAIL_OUT_OF_SCOPE"
    is AutoCheckInResult.Failed.Rejected -> "FAIL_REJECTED"
    is AutoCheckInResult.Failed.Network -> "FAIL_NETWORK"
    is AutoCheckInResult.Failed.SessionExpired -> "FAIL_SESSION_EXPIRED"
}

/** 二维码代提交终态 → 历史短码（QrSubmitScreen 提交后接线用） */
fun QrCodeSubmitter.Result.historyOutcome(): String = when (this) {
    is QrCodeSubmitter.Result.Submitted -> "SUBMITTED"
    is QrCodeSubmitter.Result.QrExpired -> "QR_EXPIRED"
    is QrCodeSubmitter.Result.AlreadyClosed -> "ALREADY_CLOSED"
    is QrCodeSubmitter.Result.Rejected -> "REJECTED"
    is QrCodeSubmitter.Result.Network -> "NETWORK"
    is QrCodeSubmitter.Result.SessionExpired -> "SESSION_EXPIRED"
}

/** 数字码代提交终态 → 历史短码（NumberCodeActionReceiver 提交后接线用） */
fun NumberCodeSubmitter.Result.historyOutcome(): String = when (this) {
    is NumberCodeSubmitter.Result.Submitted -> "SUBMITTED"
    is NumberCodeSubmitter.Result.WrongCode -> "WRONG_NUMBER_CODE"
    is NumberCodeSubmitter.Result.AlreadyClosed -> "ALREADY_CLOSED"
    is NumberCodeSubmitter.Result.Rejected -> "REJECTED"
    is NumberCodeSubmitter.Result.Network -> "NETWORK"
    is NumberCodeSubmitter.Result.SessionExpired -> "SESSION_EXPIRED"
}

/**
 * 会话级一次性记录器：同一 (rollcallId, outcome) 组合进程内只写一行。
 *
 * 动机：轮询 15s 一拍，开关关闭 / 网络失败等**不 markSession** 的终态会在同一 rollcall
 * 活跃窗口内逐拍重复——历史卡片会被同一失败刷屏。记录器在写入侧去重（不改引擎行为）：
 * 同 rollcall 同终态只记首次，换终态（如 FAIL_NETWORK → SUBMITTED）照记。
 */
class RollcallHistoryRecorder(private val repository: CheckInHistoryRepository) {

    private val recorded = java.util.Collections.synchronizedSet(HashSet<String>())

    /** 同 (rollcallId, outcome) 首次写库返回 true 并落库；重复静默跳过返回 false */
    suspend fun recordOnce(event: CheckInHistoryEvent): Boolean {
        val key = "${event.rollcallId}:${event.outcome}"
        if (!recorded.add(key)) return false
        repository.record(event)
        return true
    }
}
