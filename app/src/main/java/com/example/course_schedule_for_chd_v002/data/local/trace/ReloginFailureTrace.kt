package com.example.course_schedule_for_chd_v002.data.local.trace

import com.example.course_schedule_for_chd_v002.domain.repository.ReloginFailure

/**
 * [v173] 没重登成功的原因，映射成留痕的原因档（构建层 S3a「其它」第 1 条）。
 * 两边名字一一对应。分开写而不用按名字取，是为了让映射处一眼看得见
 */
fun ReloginFailure.toTraceReason(): SyncTraceStore.Reason = when (this) {
    ReloginFailure.NOT_CONFIGURED -> SyncTraceStore.Reason.NOT_CONFIGURED
    ReloginFailure.CAPTCHA_REQUIRED -> SyncTraceStore.Reason.CAPTCHA_REQUIRED
    ReloginFailure.WRONG_PASSWORD -> SyncTraceStore.Reason.WRONG_PASSWORD
    ReloginFailure.PAGE_CHANGED -> SyncTraceStore.Reason.PAGE_CHANGED
    ReloginFailure.SUSPENDED -> SyncTraceStore.Reason.SUSPENDED
    ReloginFailure.COOLING -> SyncTraceStore.Reason.COOLING
    ReloginFailure.NETWORK -> SyncTraceStore.Reason.NETWORK
    ReloginFailure.UNKNOWN -> SyncTraceStore.Reason.UNKNOWN
}
