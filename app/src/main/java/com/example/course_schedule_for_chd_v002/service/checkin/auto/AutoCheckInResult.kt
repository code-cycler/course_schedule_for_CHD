package com.example.course_schedule_for_chd_v002.service.checkin.auto

/**
 * [v139] C4 自动签到结果（L1 §2.2 契约 + 实现期细化）。
 *
 * 下游动作约定（PollingService 接线）：
 * - [Submitted]：只发结果通知，不进旧触发管线；
 * - [Skipped]：回落旧管线（SwitchOff / DebouncedBySession 静默回落，其余随旧管线强通知+Mock）；
 * - [Failed]：回落旧管线 + 强通知；[Failed.SessionExpired] 另停轮询待重连。
 */
sealed interface AutoCheckInResult {

    /**
     * 提交成功。附「位置名 + GCJ-02 提交坐标 + 位置匹配依据」（grill Q4：错配可追溯——
     * 签错位置比漏签更显眼，事后可查证）。
     */
    data class Submitted(
        val submittedAt: Long,
        val courseHint: String?,
        val locationName: String?,
        /** 提交用的 GCJ-02 坐标（库存 WGS-84 经转换后的值） */
        val latitude: Double?,
        val longitude: Double?,
        /** 匹配依据摘要，如「唯一位置」「课程关联:高等数学」「教室tag:WM2301」 */
        val matchBasis: String
    ) : AutoCheckInResult

    /** 未尝试提交（闸口拦截），回落旧管线 */
    sealed interface Skipped : AutoCheckInResult {
        /** 自动提交总开关关闭 */
        data object SwitchOff : Skipped

        /** 蓝牙雷达（beacon）不可自动化（B5 §6.2：无 beacon nonce 纯软件不可行；lite 无 useBeacon 键时同判，保守侧） */
        data object BeaconNotSupported : Skipped

        /** 无可用签到位置 */
        data object NoLocation : Skipped

        /** 会话去重命中：同一签到近期已响应过 */
        data object DebouncedBySession : Skipped

        /**
         * 多候选位置无法唯一确定（实现期修订，L1 §2.2 未列——LocationSelection.NeedManual
         * 的既有系统行为需要表示；下游与其它非静默 Skipped 同：回落旧管线交用户手选/引导）
         */
        data class AmbiguousLocation(val candidates: Int) : Skipped
    }

    /** 提交失败（或预检阶段即失败），回落旧管线 + 强通知 */
    sealed interface Failed : AutoCheckInResult {
        /** 坐标超出签到范围（radar_out_of_rollcall_scope）——契约明确不换坐标重试，宁可降级不可乱试 */
        data object OutOfScope : Failed

        /** 服务端拒绝，附错误码（如 rollcall_device_already_in_use） */
        data class Rejected(val code: String) : Failed

        /** 网络异常 / 超时（单请求 10s、全链 30s 上限，超时同判 Network 不重试提交） */
        data class Network(val message: String) : Failed

        /** 登录态失效（302/401/403，[v137] 语义）——调用方停轮询待重连 */
        data object SessionExpired : Failed
    }

    /** [v136] 风格的结构化结果码（留痕行用短码不刷屏） */
    fun code(): String = when (this) {
        is Submitted -> "SUBMITTED(loc=$locationName basis=$matchBasis)"
        is Skipped.SwitchOff -> "SKIP_SWITCH_OFF"
        is Skipped.BeaconNotSupported -> "SKIP_BEACON"
        is Skipped.NoLocation -> "SKIP_NO_LOCATION"
        is Skipped.DebouncedBySession -> "SKIP_DEBOUNCED"
        is Skipped.AmbiguousLocation -> "SKIP_AMBIGUOUS(n=$candidates)"
        is Failed.OutOfScope -> "FAIL_OUT_OF_SCOPE"
        is Failed.Rejected -> "FAIL_REJECTED($code)"
        is Failed.Network -> "FAIL_NET(${message.take(60)})"
        is Failed.SessionExpired -> "FAIL_SESSION_EXPIRED"
    }
}
