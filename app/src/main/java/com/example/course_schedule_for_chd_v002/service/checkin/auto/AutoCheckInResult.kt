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

        /**
         * [v151] F2 分型分发（ADR-0013 决策 3）：数字签到检出——number 类型无雷达 answer
         * 端点（11-03 669759 误打 404 实录），不打 answer、不消耗 10 次提交额度，改发
         * 「检测到」引导通知（F020 RemoteInput 直输 action 预留位）。属**引导族**文案，
         * 非「未能自动签到」自责族（v148 两族纪律之外的第三族——检测到了、该用户上手）。
         */
        data object NumberDetected : Skipped

        /**
         * [v152] E2（ADR-0014 决策 1 / L1 §1）：二维码签到检出——QR 的 data 是服务器生成
         * 的秒级时效 token，学生端任何 API 不回传（THU 逆向全败强否证），纯软件无法自动
         * 获取——不打 answer、零请求，改发拍码/粘贴引导通知（E3 接线：引擎分流在
         * markSession 后发此终态；本批仅终态与文案就位）。属**引导族**文案（NumberDetected
         * 同构位置：通知标题分支须在 `is Skipped` 自责族之前）。
         */
        data object QrDetected : Skipped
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
        is Skipped.NumberDetected -> "SKIP_NUMBER_DETECTED"
        is Skipped.QrDetected -> "SKIP_QR_DETECTED"
        is Failed.OutOfScope -> "FAIL_OUT_OF_SCOPE"
        is Failed.Rejected -> "FAIL_REJECTED($code)"
        is Failed.Network -> "FAIL_NET(${message.take(60)})"
        is Failed.SessionExpired -> "FAIL_SESSION_EXPIRED"
    }
}

/**
 * [v148] v4 D1 通知文案语义（L1 §2.6 纪律，R1 #3）：Skipped（闸口拦截**未尝试提交**）与
 * Failed（**提交了但失败**）两族标题不得混用「失败」——用户把「有多个候选位置」全屏提示
 * 误解为「签到失败」的教训不再重演：
 * - `Skipped.*` 系标题 = 「未能自动签到」；
 * - `Failed.*` 系标题 = 「自动签到提交失败」。
 */
fun AutoCheckInResult.notificationTitle(): String = when (this) {
    is AutoCheckInResult.Submitted -> "已自动签到"
    // [v151] F2 引导族（须在 is Skipped 分支之前——sealed 子类先匹配）
    is AutoCheckInResult.Skipped.NumberDetected -> "检测到数字签到"
    // [v152] E2 QR 引导族（NumberDetected 同构位置）
    is AutoCheckInResult.Skipped.QrDetected -> "检测到二维码签到"
    is AutoCheckInResult.Skipped -> "未能自动签到"
    is AutoCheckInResult.Failed -> "自动签到提交失败"
}

/** [v148] 用户可读原因（通知正文用；日志留痕仍用 code() 短码） */
fun AutoCheckInResult.notificationReason(): String = when (this) {
    is AutoCheckInResult.Submitted -> "已代提交成功"
    is AutoCheckInResult.Skipped.SwitchOff -> "自动签到开关未开启"
    is AutoCheckInResult.Skipped.BeaconNotSupported -> "签到类型为蓝牙雷达，纯软件无法自动完成"
    is AutoCheckInResult.Skipped.NoLocation -> "没有可用的签到位置"
    is AutoCheckInResult.Skipped.DebouncedBySession -> "同一签到近期已响应过"
    is AutoCheckInResult.Skipped.AmbiguousLocation ->
        "有 $candidates 个候选位置，无法确定使用哪个，请打开 App 选择"
    is AutoCheckInResult.Skipped.NumberDetected ->
        "数字签到需输入老师现场公布的数字码，请打开畅课输入完成签到"
    is AutoCheckInResult.Skipped.QrDetected ->
        "二维码签到需拍摄现场二维码获取动态口令，请打开 App 拍码/粘贴二维码内容代提交"
    is AutoCheckInResult.Failed.OutOfScope -> "提交的坐标不在签到范围内"
    is AutoCheckInResult.Failed.Rejected -> "服务端拒绝（$code）"
    is AutoCheckInResult.Failed.Network -> "网络异常或超时：${message.take(40)}"
    is AutoCheckInResult.Failed.SessionExpired -> "畅课登录已失效，请重新连接"
}
