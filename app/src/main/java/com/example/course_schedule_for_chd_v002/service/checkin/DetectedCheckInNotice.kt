package com.example.course_schedule_for_chd_v002.service.checkin

/**
 * [v160] 检出数字码或二维码签到之后发的通用强提醒的文案（契约层 §2.5「检出两类签到」）。
 *
 * 正文写明本版本不支持此类签到的自动提交，让用户去畅课自行签到；标题带上课程提示。
 * 「检出即跳过」的结果类型留在主代码，它们是雷达链的行为凭证。
 *
 * [v181] 按构建类型分流的枚举与两个分流函数已删（F051）：数字码与二维码的手动提交两种包都不再带，
 * 检出后统一发通用强提醒。
 */
internal object DetectedCheckInNotice {

    /** 通用强提醒的正文（契约层固定文案） */
    const val UNSUPPORTED_TEXT = "本版本不支持此类签到的自动提交，请打开畅课手动签到"

    const val NUMBER_KIND_LABEL = "数字签到"
    const val QR_KIND_LABEL = "二维码签到"

    /** 通用强提醒的标题：带上课程提示。没有课程提示时写「当前课程」 */
    fun unsupportedTitle(kindLabel: String, courseHint: String?): String =
        "检测到$kindLabel：${courseHint ?: "当前课程"}"
}
