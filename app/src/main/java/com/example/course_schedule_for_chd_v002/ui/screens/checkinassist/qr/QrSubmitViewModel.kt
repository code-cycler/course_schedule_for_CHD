package com.example.course_schedule_for_chd_v002.ui.screens.checkinassist.qr

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.repository.CheckInChannel
import com.example.course_schedule_for_chd_v002.data.repository.CheckInHistoryEvent
import com.example.course_schedule_for_chd_v002.data.repository.CheckInHistoryRepository
import com.example.course_schedule_for_chd_v002.service.checkin.CheckInDeduper
import com.example.course_schedule_for_chd_v002.service.checkin.CheckInTriggerEvent
import com.example.course_schedule_for_chd_v002.service.checkin.CheckInTriggerSource.Manual
import com.example.course_schedule_for_chd_v002.service.checkin.historyOutcome
import com.example.course_schedule_for_chd_v002.service.checkin.polling.RollcallKind
import com.example.course_schedule_for_chd_v002.service.checkin.qr.QrCodeSubmitter
import com.example.course_schedule_for_chd_v002.service.checkin.qr.QrPayloadParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * [v152] E3 二维码代提交屏状态（L1 §4 / §3 契约）。
 *
 * 解析态单源（三入口共用）：parsed 非空即可提交；parseInvalidReason 非空即报
 * 「不是畅课二维码内容（reason）」。一致性警示（L1 §3）：deepLinkRollcallId 非空且
 * ≠ 解析值 → idMismatch，允许提交（用户自行判断）；手动入口无深链 id，以解析值为准。
 *
 * 首次确认（L1 §3 grill Q1）：确认动作 = 提交动作——未确认时按提交按钮先弹屏内
 * AlertDialog，「确认并提交」直接连带已解析 data 发出（无二次点击）；确认态
 * DataStore checkin_qr_submit_confirmed 一次性，此后按提交按钮直接提交。
 */
data class QrSubmitUiState(
    /** 深链带来的 rollcallId（null = 手动入口，无一致性警示基准） */
    val deepLinkRollcallId: String? = null,
    /** 深链/入口透传的课程提示 */
    val courseHint: String? = null,
    /** 解析成功结果（三入口共用单源） */
    val parsed: QrPayloadParser.ParseResult.ParsedQrPayload? = null,
    /** 解析失败原因（即时报「不是畅课二维码内容」用） */
    val parseInvalidReason: String? = null,
    /** 识别来源（拍码/相册/粘贴，展示用） */
    val rawSource: String? = null,
    /** 深链 rollcallId 与解析值不一致（警示但不拦截） */
    val idMismatch: Boolean = false,
    /** DataStore 确认态（true = 此后按提交按钮直接提交，不再弹对话框） */
    val confirmedOnce: Boolean = false,
    /** 首次确认对话框是否可见 */
    val showConfirmDialog: Boolean = false,
    /** 提交进行中（防连点 + 按钮禁用） */
    val submitting: Boolean = false,
    /** 最近一次提交终态（null = 未提交过；成功后禁再提交同码） */
    val result: QrCodeSubmitter.Result? = null
)

/**
 * [v152] E3 二维码代提交 ViewModel：解析（QrPayloadParser）→ 预览 → 确认/提交
 * （QrCodeSubmitter）→ 结果态；成功后 markSession（source=Manual 同 key）+ 历史
 * record（channel=Manual，L1 §5.2 写入点③）。
 */
class QrSubmitViewModel(
    private val submitter: QrCodeSubmitter,
    private val userPreferences: UserPreferences,
    private val historyRepository: CheckInHistoryRepository,
    deepLinkRollcallIdArg: String?,
    courseHintArg: String?
) : ViewModel() {

    // 深链参数归一：空串/null → null（手动入口无深链 id；防空串误触一致性警示）
    private val deepLinkRollcallId: String? = deepLinkRollcallIdArg?.takeIf { it.isNotBlank() }
    private val courseHint: String? = courseHintArg?.takeIf { it.isNotBlank() }


    private val _uiState = MutableStateFlow(
        QrSubmitUiState(deepLinkRollcallId = deepLinkRollcallId, courseHint = courseHint)
    )
    val uiState: StateFlow<QrSubmitUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            userPreferences.qrSubmitConfirmed.collect { confirmed ->
                _uiState.update { it.copy(confirmedOnce = confirmed) }
            }
        }
    }

    /**
     * 三入口识别原文统一入口：parse → 预览/报错；新识别清上一轮提交结果
     * （重拍重贴换新码的代际语义）。
     */
    fun onRawRecognized(raw: String?, source: String) {
        _uiState.update { s ->
            when (val parsed = QrPayloadParser.parse(raw)) {
                is QrPayloadParser.ParseResult.ParsedQrPayload -> s.copy(
                    parsed = parsed,
                    parseInvalidReason = null,
                    rawSource = source,
                    idMismatch = deepLinkRollcallId != null && deepLinkRollcallId != parsed.rollcallId,
                    result = null
                )
                is QrPayloadParser.ParseResult.Invalid -> s.copy(
                    parsed = null,
                    parseInvalidReason = parsed.reason,
                    rawSource = source,
                    idMismatch = false,
                    result = null
                )
            }
        }
    }

    /** 粘贴入口：每次输入即时解析反馈（空串 = 清空解析态） */
    fun onPasteTextChanged(text: String) {
        if (text.isBlank()) {
            _uiState.update {
                it.copy(parsed = null, parseInvalidReason = null, rawSource = null, idMismatch = false)
            }
        } else {
            onRawRecognized(text, SOURCE_PASTE)
        }
    }

    /**
     * 提交按钮按下：已确认 → 直接提交；未确认 → 弹首次确认对话框（确认动作即提交）。
     * 无有效解析 / 提交中 / 已提交成功 → 忽略（防连点防重复）。
     */
    fun onSubmitClicked() {
        val s = _uiState.value
        if (s.parsed == null || s.submitting || s.result is QrCodeSubmitter.Result.Submitted) return
        if (s.confirmedOnce) submit()
        else _uiState.update { it.copy(showConfirmDialog = true) }
    }

    /** 首次确认对话框「确认并提交」：写一次性确认态并**直接提交**（确认动作 = 提交动作） */
    fun onConfirmAndSubmit() {
        _uiState.update { it.copy(showConfirmDialog = false) }
        viewModelScope.launch { userPreferences.saveQrSubmitConfirmed() }
        submit()
    }

    fun onConfirmDialogDismissed() {
        _uiState.update { it.copy(showConfirmDialog = false) }
    }

    /** 重发同码（Network 失败后的显式重试入口；QrExpired 走 [onRescanRequested]） */
    fun onRetrySamePayload() {
        onSubmitClicked()
    }

    /**
     * 重新识别（QrExpired 引导重拍重贴，L1 §3 不自动重试）：清结果与解析态，
     * 由屏侧重启相机扫描（scan 代际 +1）。
     */
    fun onRescanRequested() {
        _uiState.update {
            it.copy(result = null, parsed = null, parseInvalidReason = null, rawSource = null, idMismatch = false)
        }
    }

    private fun submit() {
        val parsed = _uiState.value.parsed ?: return
        if (_uiState.value.submitting) return
        _uiState.update { it.copy(submitting = true) }
        viewModelScope.launch {
            val result = submitter.submit(parsed.rollcallId, parsed.data)
            if (result is QrCodeSubmitter.Result.Submitted) {
                // L1 §3：成功 markSession（source=Manual 同 key——与自动链/数字链共用去重键，
                // 同签到已响应过，防后续拍再引导）；checkInId 必有，键=id:{rollcallId}
                CheckInDeduper.markSession(
                    CheckInTriggerEvent(
                        source = Manual,
                        courseHint = _uiState.value.courseHint,
                        checkInId = parsed.rollcallId
                    )
                )
            }
            // L1 §5.2 写入点③：提交终态全记（channel=Manual；kind=QR 闭集；sourceRaw
            // = "qr"——data 来自畅课二维码，判型证据形态与轮询 source 原文同值域）
            runCatching {
                historyRepository.record(
                    CheckInHistoryEvent(
                        rollcallId = parsed.rollcallId,
                        kind = RollcallKind.QR,
                        outcome = result.historyOutcome(),
                        channel = CheckInChannel.MANUAL,
                        sourceRaw = "qr",
                        courseHint = _uiState.value.courseHint,
                        errorCode = (result as? QrCodeSubmitter.Result.Rejected)?.code
                    )
                )
            }
            _uiState.update { it.copy(submitting = false, result = result) }
        }
    }

    companion object {
        const val SOURCE_SCAN = "拍码"
        const val SOURCE_GALLERY = "相册"
        const val SOURCE_PASTE = "粘贴"
    }
}
