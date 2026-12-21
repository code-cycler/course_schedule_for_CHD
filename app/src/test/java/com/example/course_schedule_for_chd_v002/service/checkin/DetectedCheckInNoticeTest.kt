package com.example.course_schedule_for_chd_v002.service.checkin

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [v160] 检出数字码或二维码后发的通用强提醒的文案（契约层 §2.5「检出两类签到」）。
 * 在两种构建类型下都跑。
 * [v181] 按构建类型分流的断言随手动提交代码删除（F051）：两种包检出后都只发通用强提醒。
 */
class DetectedCheckInNoticeTest {

    @Test
    fun `unsupported text is the sentence fixed by the contract`() {
        assertEquals("本版本不支持此类签到的自动提交，请打开畅课手动签到", DetectedCheckInNotice.UNSUPPORTED_TEXT)
    }

    @Test
    fun `unsupported title carries the course hint`() {
        assertEquals(
            "检测到数字签到：课程甲",
            DetectedCheckInNotice.unsupportedTitle(DetectedCheckInNotice.NUMBER_KIND_LABEL, "课程甲"),
        )
        assertEquals(
            "检测到二维码签到：课程乙",
            DetectedCheckInNotice.unsupportedTitle(DetectedCheckInNotice.QR_KIND_LABEL, "课程乙"),
        )
    }

    @Test
    fun `unsupported title falls back when there is no course hint`() {
        assertEquals(
            "检测到数字签到：当前课程",
            DetectedCheckInNotice.unsupportedTitle(DetectedCheckInNotice.NUMBER_KIND_LABEL, null),
        )
        assertEquals(
            "检测到二维码签到：当前课程",
            DetectedCheckInNotice.unsupportedTitle(DetectedCheckInNotice.QR_KIND_LABEL, null),
        )
    }
}
