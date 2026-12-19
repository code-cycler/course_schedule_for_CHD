package com.example.course_schedule_for_chd_v002.service.checkin

import com.example.course_schedule_for_chd_v002.util.BuildFlags

/**
 * [v160] 检出数字码或二维码签到之后发哪种通知（契约层 §2.5「正式包检出两类签到」）。
 *
 * - 调试包：数字码走直输引导，二维码走拍码引导。行为与接缝之前完全一样。
 * - 正式包：两类都走通用强提醒。文案写明本版本不支持此类签到的自动提交，并带上课程提示。
 *   「检出即跳过」的结果类型仍留在主代码，它们是雷达链的行为凭证。
 *
 * 分流规则是纯函数，单测在两种构建类型下各自断言。
 */
internal object DetectedCheckInNotice {

    /** 检出后发哪种通知 */
    enum class Channel {
        /** 调试包：数字码直输引导通知 */
        NUMBER_REMOTE_INPUT,

        /** 调试包：二维码拍码引导通知 */
        QR_GUIDE,

        /** 正式包：通用强提醒 */
        UNSUPPORTED,
    }

    /** 正式包通用强提醒的正文（契约层固定文案） */
    const val UNSUPPORTED_TEXT = "本版本不支持此类签到的自动提交，请打开畅课手动签到"

    const val NUMBER_KIND_LABEL = "数字签到"
    const val QR_KIND_LABEL = "二维码签到"

    /** 检出数字码后的分流 */
    fun forNumber(): Channel =
        if (BuildFlags.NUMBER_UI) Channel.NUMBER_REMOTE_INPUT else Channel.UNSUPPORTED

    /** 检出二维码后的分流 */
    fun forQr(): Channel =
        if (BuildFlags.QR_UI) Channel.QR_GUIDE else Channel.UNSUPPORTED

    /** 通用强提醒的标题：带上课程提示。没有课程提示时写「当前课程」 */
    fun unsupportedTitle(kindLabel: String, courseHint: String?): String =
        "检测到$kindLabel：${courseHint ?: "当前课程"}"
}
