package com.example.course_schedule_for_chd_v002.service.checkin

import com.example.course_schedule_for_chd_v002.service.checkin.DetectedCheckInNotice.Channel
import com.example.course_schedule_for_chd_v002.util.BuildFlags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * [v160] 检出数字码或二维码后的通知分流（契约层 §2.5「正式包检出两类签到」）。
 * 在两种构建类型下都跑，各自按本包的常量断言：调试包走各自的引导通知，正式包走通用强提醒。
 */
class DetectedCheckInNoticeTest {

    @Test
    fun `number detection follows the number switch`() {
        val expected = if (BuildFlags.NUMBER_UI) Channel.NUMBER_REMOTE_INPUT else Channel.UNSUPPORTED
        assertEquals(expected, DetectedCheckInNotice.forNumber())
    }

    @Test
    fun `qr detection follows the qr switch`() {
        val expected = if (BuildFlags.QR_UI) Channel.QR_GUIDE else Channel.UNSUPPORTED
        assertEquals(expected, DetectedCheckInNotice.forQr())
    }

    @Test
    fun `a switched off build never gets a guidance channel`() {
        // 不管跑的是哪种构建：开关是假就绝不能发引导通知（引导指向的页面在那种包里并不存在）
        if (!BuildFlags.NUMBER_UI) assertNotEquals(Channel.NUMBER_REMOTE_INPUT, DetectedCheckInNotice.forNumber())
        if (!BuildFlags.QR_UI) assertNotEquals(Channel.QR_GUIDE, DetectedCheckInNotice.forQr())
        // 数字码的分流永远不会给出二维码引导，反之亦然
        assertNotEquals(Channel.QR_GUIDE, DetectedCheckInNotice.forNumber())
        assertNotEquals(Channel.NUMBER_REMOTE_INPUT, DetectedCheckInNotice.forQr())
    }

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
