package com.example.course_schedule_for_chd_v002.service.checkin.auto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [v148] v4 D1 通知文案语义单测（L1 §2.6 纪律，R1 #3，F014 step 7）：
 * Skipped 族标题 =「未能自动签到」（不得含「失败」）；Failed 族 =「自动签到提交失败」
 * ——两族不混用「失败」，消灭「有多个候选位置」被读成「签到失败」的误解。
 */
class AutoCheckInResultWordingTest {

    private val skippedCases: List<Pair<String, AutoCheckInResult.Skipped>> = listOf(
        "SwitchOff" to AutoCheckInResult.Skipped.SwitchOff,
        "BeaconNotSupported" to AutoCheckInResult.Skipped.BeaconNotSupported,
        "NoLocation" to AutoCheckInResult.Skipped.NoLocation,
        "DebouncedBySession" to AutoCheckInResult.Skipped.DebouncedBySession,
        "AmbiguousLocation" to AutoCheckInResult.Skipped.AmbiguousLocation(3)
    )

    private val failedCases: List<Pair<String, AutoCheckInResult.Failed>> = listOf(
        "OutOfScope" to AutoCheckInResult.Failed.OutOfScope,
        "Rejected" to AutoCheckInResult.Failed.Rejected("rollcall_device_already_in_use"),
        "Network" to AutoCheckInResult.Failed.Network("timeout"),
        "SessionExpired" to AutoCheckInResult.Failed.SessionExpired
    )

    @Test
    fun `skipped family title is 未能自动签到 and never says 失败`() {
        skippedCases.forEach { (name, case) ->
            val title = case.notificationTitle()
            assertEquals("[$name]", "未能自动签到", title)
            assertFalse("[$name] Skipped 标题不得含「失败」：$title", title.contains("失败"))
        }
    }

    @Test
    fun `failed family title is 自动签到提交失败`() {
        failedCases.forEach { (name, case) ->
            assertEquals("[$name]", "自动签到提交失败", case.notificationTitle())
        }
    }

    @Test
    fun `reasons are non-blank and user readable`() {
        (skippedCases.map { it.second } + failedCases.map { it.second }).forEach { case ->
            val reason = case.notificationReason()
            assertTrue("原因不得为空：${case.code()}", reason.isNotBlank())
            assertFalse("原因不得暴露内部短码：$reason", Regex("SKIP_|FAIL_").containsMatchIn(reason))
        }
    }

    @Test
    fun `ambiguous location reason states candidate count and asks user to choose`() {
        // R1 #3：「有多个候选位置（需手动选择）」被误读为「签到失败」——文案须明确候选数与选择引导
        val reason = AutoCheckInResult.Skipped.AmbiguousLocation(3).notificationReason()
        assertTrue(reason.contains("3"))
        assertTrue(reason.contains("选择"))
    }

    @Test
    fun `rejected reason carries server code for traceability`() {
        val reason = AutoCheckInResult.Failed.Rejected("rollcall_device_already_in_use").notificationReason()
        assertTrue(reason.contains("rollcall_device_already_in_use"))
    }

    // ================ [v151] F2 引导族（ADR-0013 决策 3）================

    @Test
    fun `number detected title is guidance family - detected not failed`() {
        // 第三族：检测到了、该用户上手——既非自责族「未能自动签到」也非「失败」
        // （11-03 痛点：number 检出被报成「自动签到提交失败」全屏横幅）
        val title = AutoCheckInResult.Skipped.NumberDetected.notificationTitle()
        assertEquals("检测到数字签到", title)
        assertFalse(title.contains("失败"))
        assertFalse(title.contains("未能"))
    }

    @Test
    fun `number detected reason tells user to enter code in tronclass`() {
        val reason = AutoCheckInResult.Skipped.NumberDetected.notificationReason()
        assertTrue("原因应引导输码：$reason", reason.contains("数字码"))
        assertTrue("原因不得暴露内部短码：$reason", !Regex("SKIP_|FAIL_").containsMatchIn(reason))
    }

    // ================ [v152] E2 QR 引导族（NumberDetected 同构，ADR-0014 决策 1）================

    @Test
    fun `qr detected title is guidance family - detected not failed`() {
        // 同第三族纪律：检测到了、该用户上手——既非「未能自动签到」也非「失败」
        val title = AutoCheckInResult.Skipped.QrDetected.notificationTitle()
        assertEquals("检测到二维码签到", title)
        assertFalse(title.contains("失败"))
        assertFalse(title.contains("未能"))
    }

    @Test
    fun `qr detected reason guides scan or paste`() {
        val reason = AutoCheckInResult.Skipped.QrDetected.notificationReason()
        assertTrue("原因应引导拍码/粘贴：$reason", reason.contains("拍码") || reason.contains("粘贴"))
        assertTrue("原因不得暴露内部短码：$reason", !Regex("SKIP_|FAIL_").containsMatchIn(reason))
    }

    @Test
    fun `qr detected code is short and traceable`() {
        assertEquals("SKIP_QR_DETECTED", AutoCheckInResult.Skipped.QrDetected.code())
    }
}
